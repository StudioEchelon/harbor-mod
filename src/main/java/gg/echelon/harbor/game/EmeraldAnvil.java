package gg.echelon.harbor.game;

import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.network.EmeraldAnvilActionPayload;
import gg.echelon.harbor.network.EmeraldAnvilDataPayload;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.ItemEnchantmentsComponent;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.enchantment.EnchantmentHelper;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;

/**
 * ENCLUME EN ÉMERAUDE — la station dédiée à la famille des Enchantements
 * Émeraude ({@link EmeraldEnchants}). Elle NE consomme JAMAIS de niveaux d'XP :
 * elle mange des ÉMERAUDES (l'item vanilla), c'est son thème.
 *
 * <p>Quatre fonctions, toutes revalidées ici (autorité 100 % serveur, le client
 * ne fait qu'afficher) :
 * <ul>
 *   <li><b>FORGER</b> — applique un livre-émeraude révélé sur un équipement
 *       compatible ({@code supported_items} du JSON, pas de doublon) ;</li>
 *   <li><b>AMÉLIORER</b> — monte d'un niveau un enchant émeraude déjà posé,
 *       ou combine deux livres identiques en un livre de niveau supérieur ;</li>
 *   <li><b>RETIRER</b> — extrait un enchant émeraude d'un item vers un
 *       livre-émeraude VIERGE (non révélé) : le mod a déjà son « livre vierge »,
 *       l'enchant n'est donc jamais détruit — mais ça coûte cher ;</li>
 *   <li><b>RÉPARER</b> — remet à neuf n'importe quel item réparable contre des
 *       émeraudes (plafonné : c'est le bonus « enclume », pas une pompe à fric).</li>
 * </ul>
 *
 * <p>Les fonctions de coût sont PURES et publiques : l'écran client les appelle
 * pour afficher exactement ce que le serveur débitera (même JVM, zéro dérive).
 */
public final class EmeraldAnvil {

    // ── barème (émeraudes) — partagé client/serveur ───────────────────────
    /** forger : 8 émeraudes par niveau du livre. */
    public static int costApply(int level) { return 8 * level; }
    /** améliorer un équipement : 16 émeraudes × niveau visé. */
    public static int costUpgrade(int newLevel) { return 16 * newLevel; }
    /** combiner deux livres identiques. */
    public static final int COST_COMBINE = 8;
    /** retirer un enchant vers un livre vierge (cher, assumé). */
    public static final int COST_REMOVE = 32;
    /** réparer : 1 émeraude / 50 points de dégâts, borné [1..16]. */
    public static int costRepair(int damage) {
        return MathHelper.clamp((damage + 49) / 50, 1, 16);
    }

    private EmeraldAnvil() {}

    public static void init() {
        PayloadTypeRegistry.playS2C().register(EmeraldAnvilDataPayload.ID, EmeraldAnvilDataPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(EmeraldAnvilActionPayload.ID, EmeraldAnvilActionPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(EmeraldAnvilActionPayload.ID, (payload, ctx) ->
                ctx.server().execute(() ->
                        handle(ctx.player(), payload.op(), payload.a(), payload.b(), payload.enchant())));
    }

    /** clic droit sur le bloc : ouvre l'écran. */
    public static void open(ServerPlayerEntity pl) {
        ServerPlayNetworking.send(pl, new EmeraldAnvilDataPayload(true));
    }

    // ══ FAMILLE ÉMERAUDE ════════════════════════════════════════════════════

    /** un enchant est « émeraude » s'il vit dans le namespace harbor. */
    public static boolean isEmerald(RegistryEntry<Enchantment> e) {
        return e.getKey().map(k -> k.getValue().getNamespace().equals(Harbor.MOD_ID)).orElse(false);
    }

    /** livre-émeraude RÉVÉLÉ (porte un enchant stocké). */
    public static boolean isRevealedBook(ItemStack st) {
        if (st.getItem() != HarborBlocks.EMERALD_BOOK) return false;
        var stored = st.get(DataComponentTypes.STORED_ENCHANTMENTS);
        return stored != null && !stored.isEmpty();
    }

    /** livre-émeraude VIERGE (pas encore révélé) — la cible de RETIRER. */
    public static boolean isBlankBook(ItemStack st) {
        return st.getItem() == HarborBlocks.EMERALD_BOOK && !isRevealedBook(st);
    }

    /** l'unique enchant stocké d'un livre révélé (null sinon). */
    public static RegistryEntry<Enchantment> bookEnchant(ItemStack st) {
        var stored = st.get(DataComponentTypes.STORED_ENCHANTMENTS);
        if (stored == null) return null;
        for (RegistryEntry<Enchantment> e : stored.getEnchantments()) {
            if (isEmerald(e)) return e;
        }
        return null;
    }

    // ══ ACTIONS ══════════════════════════════════════════════════════════════

    private static void handle(ServerPlayerEntity pl, byte op, int a, int b, String enchId) {
        if (pl == null) return;
        ServerWorld world = pl.getServerWorld();
        PlayerInventory inv = pl.getInventory();
        if (a < 0 || a >= inv.size() || b < -1 || b >= inv.size()) return;
        // AUTORITÉ : l'écran ne s'ouvre que par clic droit sur le bloc, mais un
        // client modifié peut envoyer le payload sans jamais avoir posé (ni
        // possédé) d'enclume. On exige le bloc à portée — sinon la station est
        // gratuite pour tout le monde, partout.
        if (!nearAnvil(pl)) return;

        boolean ok = switch (op) {
            case 1 -> apply(pl, world, inv, a, b);
            case 2 -> upgrade(pl, world, inv, a, enchId);
            case 3 -> combine(pl, world, inv, a, b);
            case 4 -> remove(pl, world, inv, a, enchId);
            case 5 -> repair(pl, world, inv, a);
            default -> false;
        };
        if (ok) clang(pl, world);
        // rafraîchit l'écran dans tous les cas (l'inventaire a pu bouger)
        ServerPlayNetworking.send(pl, new EmeraldAnvilDataPayload(false));
    }

    /** op 1 — FORGER : livre (slot a) → équipement (slot b). */
    private static boolean apply(ServerPlayerEntity pl, ServerWorld world, PlayerInventory inv, int a, int b) {
        if (b < 0) return false;
        ItemStack book = inv.getStack(a), target = inv.getStack(b);
        if (!isRevealedBook(book) || target.isEmpty() || target.getItem() == HarborBlocks.EMERALD_BOOK) {
            return deny(pl, "harbor.eanvil.msg.invalid");
        }
        RegistryEntry<Enchantment> e = bookEnchant(book);
        if (e == null) return deny(pl, "harbor.eanvil.msg.invalid");
        if (!e.value().isAcceptableItem(target)) return deny(pl, "harbor.eanvil.msg.incompatible");
        if (EnchantmentHelper.getLevel(e, target) > 0) return deny(pl, "harbor.eanvil.msg.duplicate");

        var stored = book.get(DataComponentTypes.STORED_ENCHANTMENTS);
        int lvl = stored == null ? 1 : stored.getLevel(e);
        if (!take(pl, costApply(lvl))) return false;

        target.addEnchantment(e, lvl);
        book.decrement(1);
        say(pl, "harbor.eanvil.msg.applied", Enchantment.getName(e, lvl));
        return true;
    }

    /** op 2 — AMÉLIORER : +1 niveau sur l'enchant émeraude {@code enchId} du slot a. */
    private static boolean upgrade(ServerPlayerEntity pl, ServerWorld world, PlayerInventory inv, int a, String enchId) {
        ItemStack target = inv.getStack(a);
        RegistryEntry<Enchantment> e = resolve(world, enchId);
        if (target.isEmpty() || e == null || !isEmerald(e)) return deny(pl, "harbor.eanvil.msg.invalid");
        int lvl = EnchantmentHelper.getLevel(e, target);
        if (lvl <= 0) return deny(pl, "harbor.eanvil.msg.invalid");
        if (lvl >= e.value().getMaxLevel()) return deny(pl, "harbor.eanvil.msg.maxed");
        if (!take(pl, costUpgrade(lvl + 1))) return false;

        EnchantmentHelper.apply(target, builder -> builder.set(e, lvl + 1));
        say(pl, "harbor.eanvil.msg.upgraded", Enchantment.getName(e, lvl + 1));
        return true;
    }

    /** op 3 — COMBINER : deux livres identiques (slots a, b) → un livre niveau+1. */
    private static boolean combine(ServerPlayerEntity pl, ServerWorld world, PlayerInventory inv, int a, int b) {
        if (b < 0 || a == b) return false;
        ItemStack s1 = inv.getStack(a), s2 = inv.getStack(b);
        if (!isRevealedBook(s1) || !isRevealedBook(s2)) return deny(pl, "harbor.eanvil.msg.invalid");
        RegistryEntry<Enchantment> e1 = bookEnchant(s1), e2 = bookEnchant(s2);
        if (e1 == null || !e1.equals(e2)) return deny(pl, "harbor.eanvil.msg.invalid");
        int l1 = s1.get(DataComponentTypes.STORED_ENCHANTMENTS).getLevel(e1);
        int l2 = s2.get(DataComponentTypes.STORED_ENCHANTMENTS).getLevel(e2);
        if (l1 != l2) return deny(pl, "harbor.eanvil.msg.invalid");
        if (l1 >= e1.value().getMaxLevel()) return deny(pl, "harbor.eanvil.msg.maxed");
        if (!take(pl, COST_COMBINE)) return false;

        var key = e1.getKey().orElse(null);
        s1.decrement(1);
        s2.decrement(1);
        ItemStack out = gg.echelon.harbor.item.EmeraldBookItem.of(world, key, l1 + 1);
        if (!pl.giveItemStack(out)) pl.dropItem(out, false);
        say(pl, "harbor.eanvil.msg.combined", Enchantment.getName(e1, l1 + 1));
        return true;
    }

    /** op 4 — RETIRER : l'enchant {@code enchId} du slot a → livre vierge consommé. */
    private static boolean remove(ServerPlayerEntity pl, ServerWorld world, PlayerInventory inv, int a, String enchId) {
        ItemStack target = inv.getStack(a);
        RegistryEntry<Enchantment> e = resolve(world, enchId);
        if (target.isEmpty() || e == null || !isEmerald(e)) return deny(pl, "harbor.eanvil.msg.invalid");
        int lvl = EnchantmentHelper.getLevel(e, target);
        if (lvl <= 0) return deny(pl, "harbor.eanvil.msg.invalid");

        // le « livre vierge » = un livre-émeraude non révélé, quelque part dans l'inventaire
        int blank = -1;
        for (int i = 0; i < inv.size(); i++) {
            if (isBlankBook(inv.getStack(i))) { blank = i; break; }
        }
        if (blank < 0) return deny(pl, "harbor.eanvil.msg.need_blank");
        if (!take(pl, COST_REMOVE)) return false;

        EnchantmentHelper.apply(target, builder -> builder.remove(en -> en.equals(e)));
        inv.getStack(blank).decrement(1);
        ItemStack out = gg.echelon.harbor.item.EmeraldBookItem.of(world, e.getKey().orElse(null), lvl);
        if (!pl.giveItemStack(out)) pl.dropItem(out, false);
        say(pl, "harbor.eanvil.msg.removed", Enchantment.getName(e, lvl));
        return true;
    }

    /** op 5 — RÉPARER : remet le slot a à neuf. */
    private static boolean repair(ServerPlayerEntity pl, ServerWorld world, PlayerInventory inv, int a) {
        ItemStack target = inv.getStack(a);
        if (target.isEmpty() || !target.isDamageable() || !target.isDamaged()) {
            return deny(pl, "harbor.eanvil.msg.invalid");
        }
        if (!take(pl, costRepair(target.getDamage()))) return false;
        target.setDamage(0);
        say(pl, "harbor.eanvil.msg.repaired", target.getName());
        return true;
    }

    /** enclume émeraude à ≤5 blocs ? Scan 11³ par ACTION (rare), jamais par tick. */
    private static boolean nearAnvil(ServerPlayerEntity pl) {
        var world = pl.getServerWorld();
        var base = pl.getBlockPos();
        var m = new net.minecraft.util.math.BlockPos.Mutable();
        for (int dx = -5; dx <= 5; dx++)
            for (int dy = -5; dy <= 5; dy++)
                for (int dz = -5; dz <= 5; dz++)
                    if (world.getBlockState(m.set(base.getX() + dx, base.getY() + dy, base.getZ() + dz))
                            .isOf(gg.echelon.harbor.HarborBlocks.EMERALD_ANVIL)) return true;
        return false;
    }

    // ══ ÉMERAUDES / DIVERS ═══════════════════════════════════════════════════

    public static int countEmeralds(PlayerInventory inv) {
        int n = 0;
        for (int i = 0; i < inv.size(); i++) {
            ItemStack st = inv.getStack(i);
            if (st.isOf(Items.EMERALD)) n += st.getCount();
        }
        return n;
    }

    /** débite {@code n} émeraudes, ou refuse (message) sans rien toucher. */
    private static boolean take(ServerPlayerEntity pl, int n) {
        PlayerInventory inv = pl.getInventory();
        if (countEmeralds(inv) < n) { deny(pl, "harbor.eanvil.msg.no_emeralds", n); return false; }
        int left = n;
        for (int i = 0; i < inv.size() && left > 0; i++) {
            ItemStack st = inv.getStack(i);
            if (!st.isOf(Items.EMERALD)) continue;
            int d = Math.min(left, st.getCount());
            st.decrement(d);
            left -= d;
        }
        return true;
    }

    private static RegistryEntry<Enchantment> resolve(ServerWorld world, String id) {
        Identifier ident = Identifier.tryParse(id);
        if (ident == null) return null;
        return world.getRegistryManager().get(RegistryKeys.ENCHANTMENT)
                .getEntry(ident).orElse(null);
    }

    /** le « clang » signature : enclume vanilla + pling émeraude. */
    private static void clang(ServerPlayerEntity pl, ServerWorld world) {
        world.playSound(null, pl.getBlockPos(), SoundEvents.BLOCK_ANVIL_USE,
                SoundCategory.BLOCKS, 0.6f, 1.1f);
        world.playSound(null, pl.getBlockPos(), SoundEvents.BLOCK_NOTE_BLOCK_PLING.value(),
                SoundCategory.BLOCKS, 0.7f, 1.7f);
    }

    private static void say(ServerPlayerEntity pl, String key, Object... args) {
        pl.sendMessage(Text.translatable(key, args).setStyle(Chat.style(0x5AE68C)), true);
    }

    private static boolean deny(ServerPlayerEntity pl, String key, Object... args) {
        pl.sendMessage(Text.translatable(key, args).setStyle(Chat.style(0xE08A7E)), true);
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.BLOCK_ANVIL_LAND, SoundCategory.BLOCKS, 0.3f, 1.6f);
        return false;
    }
}
