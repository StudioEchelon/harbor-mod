package gg.echelon.harbor.game;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.item.AccessoryItem;
import gg.echelon.harbor.item.HarpoonItem;
import gg.echelon.harbor.network.AccessoriesDataPayload;
import gg.echelon.harbor.network.AccessoryActionPayload;
import gg.echelon.harbor.util.SafeIO;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.attribute.EntityAttribute;
import net.minecraft.entity.attribute.EntityAttributeInstance;
import net.minecraft.entity.attribute.EntityAttributeModifier;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.registry.tag.DamageTypeTags;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.literal;

/**
 * ACCESSOIRES (Baubles / Curios) — 5 emplacements d'équipement SERVEUR qui
 * vivent HORS de l'inventaire vanilla : amulette, gants, anneau, ceinture,
 * cape. Un seul item par emplacement, persistant par joueur.
 *
 * <p><b>Pourquoi hors inventaire :</b> un accessoire n'occupe aucun slot
 * vanilla, donc aucun {@code AttributeModifiersComponent} posé sur le stack ne
 * s'appliquerait ({@link Runes} peut le faire, lui : ses runes sont sur une arme
 * TENUE). Ici l'effet est appliqué au JOUEUR :
 * <ul>
 *   <li><b>attributs</b> — un modificateur par attribut, identité stable
 *       {@code harbor:acc_*}, posé en {@code addTemporaryModifier} (jamais
 *       sérialisé dans le NBT du joueur → aucune duplication possible) et
 *       ré-appliqué 1×/s si manquant (couvre respawn / changement de
 *       dimension) ;</li>
 *   <li><b>statuts</b> — tick serveur 1×/s ({@link Perf#tick}), exactement le
 *       pattern {@link Runes#init()} ;</li>
 *   <li><b>événementiel</b> — {@link ServerLivingEntityEvents#AFTER_DAMAGE}
 *       avec garde ré-entrante (requins), {@code ALLOW_DAMAGE} (chute),
 *       {@link UseEntityCallback} / {@link AttackEntityCallback} (débris).</li>
 * </ul>
 *
 * <p><b>Persistance</b> : {@code harbor_accessoires.json} dans le dossier
 * monde, écriture atomique {@link SafeIO}, flush coalescé 1×/min — pattern
 * {@link Gold}. On ne stocke que l'ID d'effet par emplacement : les accessoires
 * n'ont ni durabilité ni NBT, un {@code new ItemStack(item)} les reconstitue à
 * l'identique.</p>
 */
public final class Accessories {

    private Accessories() {}

    private static final Random RNG = new Random();

    // ══════════════════ EMPLACEMENTS ══════════════════════════════════════

    public enum Slot {
        AMULETTE("Amulette"),
        GANTS("Gants"),
        ANNEAU("Anneau"),
        CEINTURE("Ceinture"),
        CAPE("Cape");

        public final String label;
        Slot(String label) { this.label = label; }
    }

    public static final int SLOTS = Slot.values().length;

    // ══════════════════ LES 17 ACCESSOIRES ════════════════════════════════

    /** {@code lootable} = tiré dans les coffres de donjon (cf. {@link #LOOT_CHANCE}). */
    public enum Effect {
        // ── AMULETTES (10 en loot rare) ───────────────────────────────────
        BRANCHIES("amulette_branchies", "Amulette de Branchies", Slot.AMULETTE, true,
                "Respiration aquatique permanente"),
        PECHEUR("amulette_pecheur", "Amulette du Pêcheur", Slot.AMULETTE, true,
                "+3 Chance (butin de pêche)"),
        SQUALE("amulette_squale", "Amulette Anti-Squale", Slot.AMULETTE, true,
                "-30% de dégâts subis des requins"),
        SIRENE("amulette_sirene", "Amulette de Sirène", Slot.AMULETTE, true,
                "Grâce du dauphin : nage bien plus rapide"),
        AIMANT("amulette_aimant", "Amulette Magnétique", Slot.AMULETTE, true,
                "Attire les items dans un rayon de 4 blocs"),
        BRAISE("amulette_braise", "Amulette de Braise", Slot.AMULETTE, true,
                "Résistance au feu permanente"),
        SAVOIR("amulette_savoir", "Amulette du Savoir", Slot.AMULETTE, true,
                "+15% d'XP de métier"),
        REFLUX("amulette_reflux", "Amulette de Reflux", Slot.AMULETTE, true,
                "Régénération lente après 8 s hors combat"),
        HARPONNEUR("amulette_harponneur", "Amulette du Harponneur", Slot.AMULETTE, true,
                "-25% de temps de recharge du harpon"),
        EPAVISTE("amulette_epaviste", "Amulette de l'Épaviste", Slot.AMULETTE, true,
                "+10% de chance de double butin sur les débris"),

        // ── LUNETTES (craft) ──────────────────────────────────────────────
        LUNETTES("lunettes_plongee", "Lunettes de Plongée", Slot.AMULETTE, false,
                "Vision parfaitement claire sous l'eau (aucun effet à sec)"),

        /** Confort pur : le panneau d'identification en dit plus. Zéro stat de
         *  combat, zéro rendement — donc craftable sans déséquilibrer. */
        LUNETTE_INSPECTION("lunette_inspection", "Lunette d'Inspection", Slot.AMULETTE, false,
                "Le panneau d'identification décrit le bloc visé et porte plus loin"),

        // ── GANTS (craft) ─────────────────────────────────────────────────
        GANTS_BRUTAUX("gants_brutaux", "Gants Brutaux", Slot.GANTS, false,
                "+15% de vitesse d'attaque"),
        GANTS_OUVRIER("gants_ouvrier", "Gants d'Ouvrier", Slot.GANTS, false,
                "+20% de vitesse de récolte"),

        // ── ANNEAUX (craft) ───────────────────────────────────────────────
        ANNEAU_VITALITE("anneau_vitalite", "Anneau de Vitalité", Slot.ANNEAU, false,
                "+2 cœurs de vie maximum"),
        ANNEAU_GARDIEN("anneau_gardien", "Anneau du Gardien", Slot.ANNEAU, false,
                "+1 armure et -10% de recul subi"),

        // ── CEINTURE (craft) ──────────────────────────────────────────────
        CEINTURE_GABIER("ceinture_gabier", "Ceinture du Gabier", Slot.CEINTURE, false,
                "-20% d'usure sur tout l'équipement porté"),

        // ── CAPE (craft) ──────────────────────────────────────────────────
        CAPE_ALBATROS("cape_albatros", "Cape d'Albatros", Slot.CAPE, false,
                "Chute ralentie + immunité aux dégâts de chute");

        public final String id, label, desc;
        public final Slot slot;
        public final boolean lootable;

        Effect(String id, String label, Slot slot, boolean lootable, String desc) {
            this.id = id; this.label = label; this.slot = slot;
            this.lootable = lootable; this.desc = desc;
        }

        public String describe() { return desc; }

        public static Effect byId(String id) {
            for (Effect e : values()) if (e.id.equals(id)) return e;
            return null;
        }
    }

    /** chance d'apparition d'une amulette dans un coffre de donjon vanilla. */
    public static final float LOOT_CHANCE = 0.08f;

    /** rempli par {@link gg.echelon.harbor.HarborAccessories} à l'enregistrement. */
    public static final Map<Effect, Item> ITEMS = new EnumMap<>(Effect.class);

    // ══════════════════ ÉTAT PAR JOUEUR ═══════════════════════════════════

    private static final class State {
        final Effect[] eq = new Effect[SLOTS];

        // ── transient (jamais persisté) ────────────────────────────────
        /** dernier coup encaissé (ms) — amulette de Reflux. */
        long lastHitMs;
        /** total d'XP de métier au dernier relevé — amulette du Savoir. */
        long[] jobSnap;
        float[] jobAcc;
        /** usure observée par slot d'équipement — ceinture du Gabier. */
        Item[] wearItem = new Item[6];
        int[] wearDmg = new int[6];
        float[] wearAcc = new float[6];
        /** le raccourci de recharge du harpon a déjà été appliqué à ce cycle. */
        boolean harpoonTrimmed;

        boolean empty() {
            for (Effect e : eq) if (e != null) return false;
            return true;
        }
    }

    private static final Map<UUID, State> DATA = new HashMap<>();
    private static MinecraftServer server;
    private static volatile boolean dirty;

    private static State state(UUID id) {
        return DATA.computeIfAbsent(id, k -> new State());
    }

    // ══════════════════ API PUBLIQUE ══════════════════════════════════════

    public static Effect get(UUID id, Slot slot) {
        State s = DATA.get(id);
        return s == null ? null : s.eq[slot.ordinal()];
    }

    public static boolean has(UUID id, Effect e) {
        if (id == null) return false;
        State s = DATA.get(id);
        return s != null && s.eq[e.slot.ordinal()] == e;
    }

    /** raccourci clic droit : équipe l'accessoire tenu en main. */
    public static void equipFromHand(ServerPlayerEntity pl, Hand hand) {
        ItemStack stack = pl.getStackInHand(hand);
        if (!(stack.getItem() instanceof AccessoryItem acc)) return;
        if (equip(pl, acc.effect)) stack.decrement(1);
        else feedback(pl, "§cEmplacement déjà occupé — retire d'abord ton " + acc.effect.slot.label.toLowerCase() + ".");
    }

    /**
     * équipe {@code eff} si l'emplacement est libre. Ne CONSOMME rien : c'est
     * l'appelant qui retire l'item de l'inventaire (il sait où il l'a pris).
     */
    public static boolean equip(ServerPlayerEntity pl, Effect eff) {
        State s = state(pl.getUuid());
        if (s.eq[eff.slot.ordinal()] != null) return false;
        s.eq[eff.slot.ordinal()] = eff;
        dirty = true;
        syncAttributes(pl);
        feedback(pl, "§b✦ §f" + eff.label + " §7équipé §8— " + eff.describe());
        return true;
    }

    /** déséquipe l'emplacement et rend l'item (ou le fait tomber). */
    public static boolean unequip(ServerPlayerEntity pl, Slot slot) {
        State s = state(pl.getUuid());
        Effect eff = s.eq[slot.ordinal()];
        if (eff == null) return false;
        s.eq[slot.ordinal()] = null;
        dirty = true;
        syncAttributes(pl);
        Item item = ITEMS.get(eff);
        if (item != null) {
            ItemStack back = new ItemStack(item);
            if (!pl.getInventory().insertStack(back)) pl.dropItem(back, false);
        }
        feedback(pl, "§7✧ §f" + eff.label + " §7retiré.");
        return true;
    }

    // ══════════════════ ATTRIBUTS ═════════════════════════════════════════

    private static final Identifier ID_HEALTH = Identifier.of(Harbor.MOD_ID, "acc_max_health");
    private static final Identifier ID_ARMOR = Identifier.of(Harbor.MOD_ID, "acc_armor");
    private static final Identifier ID_KB = Identifier.of(Harbor.MOD_ID, "acc_knockback");
    private static final Identifier ID_ATKSPD = Identifier.of(Harbor.MOD_ID, "acc_attack_speed");
    private static final Identifier ID_MINE = Identifier.of(Harbor.MOD_ID, "acc_break_speed");
    private static final Identifier ID_LUCK = Identifier.of(Harbor.MOD_ID, "acc_luck");

    /**
     * (ré)aligne les 6 modificateurs d'attribut sur les accessoires portés.
     * Idempotent : appelé à l'équipement, à la connexion, et en filet de
     * sécurité 1×/s (respawn / changement de dimension recréent l'entité et
     * perdent les modificateurs temporaires).
     */
    public static void syncAttributes(ServerPlayerEntity pl) {
        UUID id = pl.getUuid();
        set(pl, EntityAttributes.GENERIC_MAX_HEALTH, ID_HEALTH,
                has(id, Effect.ANNEAU_VITALITE) ? 4.0 : 0.0,
                EntityAttributeModifier.Operation.ADD_VALUE);
        set(pl, EntityAttributes.GENERIC_ARMOR, ID_ARMOR,
                has(id, Effect.ANNEAU_GARDIEN) ? 1.0 : 0.0,
                EntityAttributeModifier.Operation.ADD_VALUE);
        set(pl, EntityAttributes.GENERIC_KNOCKBACK_RESISTANCE, ID_KB,
                has(id, Effect.ANNEAU_GARDIEN) ? 0.10 : 0.0,
                EntityAttributeModifier.Operation.ADD_VALUE);
        set(pl, EntityAttributes.GENERIC_ATTACK_SPEED, ID_ATKSPD,
                has(id, Effect.GANTS_BRUTAUX) ? 0.15 : 0.0,
                EntityAttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
        set(pl, EntityAttributes.PLAYER_BLOCK_BREAK_SPEED, ID_MINE,
                has(id, Effect.GANTS_OUVRIER) ? 0.20 : 0.0,
                EntityAttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
        set(pl, EntityAttributes.GENERIC_LUCK, ID_LUCK,
                has(id, Effect.PECHEUR) ? 3.0 : 0.0,
                EntityAttributeModifier.Operation.ADD_VALUE);
    }

    /** retire TOUS les modificateurs d'accessoire (déconnexion). */
    private static void clearAttributes(ServerPlayerEntity pl) {
        drop(pl, EntityAttributes.GENERIC_MAX_HEALTH, ID_HEALTH);
        drop(pl, EntityAttributes.GENERIC_ARMOR, ID_ARMOR);
        drop(pl, EntityAttributes.GENERIC_KNOCKBACK_RESISTANCE, ID_KB);
        drop(pl, EntityAttributes.GENERIC_ATTACK_SPEED, ID_ATKSPD);
        drop(pl, EntityAttributes.PLAYER_BLOCK_BREAK_SPEED, ID_MINE);
        drop(pl, EntityAttributes.GENERIC_LUCK, ID_LUCK);
    }

    private static void drop(ServerPlayerEntity pl, RegistryEntry<EntityAttribute> attr, Identifier id) {
        EntityAttributeInstance inst = pl.getAttributeInstance(attr);
        if (inst != null) inst.removeModifier(id);
    }

    private static void set(ServerPlayerEntity pl, RegistryEntry<EntityAttribute> attr,
                            Identifier id, double value, EntityAttributeModifier.Operation op) {
        EntityAttributeInstance inst = pl.getAttributeInstance(attr);
        if (inst == null) return;
        EntityAttributeModifier cur = inst.getModifier(id);
        if (value == 0.0) {
            if (cur != null) inst.removeModifier(id);
            return;
        }
        if (cur != null && cur.value() == value && cur.operation() == op) return;
        if (cur != null) inst.removeModifier(id);
        inst.addTemporaryModifier(new EntityAttributeModifier(id, value, op));
    }

    // ══════════════════ INIT ══════════════════════════════════════════════

    /** garde ré-entrante des soins post-hoc (pattern {@link Runes}). */
    private static boolean reentrant = false;

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> { if (dirty) { dirty = false; save(); } });

        PayloadTypeRegistry.playS2C().register(AccessoriesDataPayload.ID, AccessoriesDataPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(AccessoryActionPayload.ID, AccessoryActionPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(AccessoryActionPayload.ID, (payload, ctx) ->
                ctx.player().server.execute(() -> handle(ctx.player(), payload)));

        // le client doit connaître son équipement dès la connexion : les lunettes
        // de plongée dissipent le fog CÔTÉ CLIENT (cf. GogglesFogMixin).
        ServerPlayConnectionEvents.JOIN.register((handler, sender, srv) -> {
            syncAttributes(handler.player);
            sendData(handler.player, false);
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, srv) -> {
            clearAttributes(handler.player);            // effets retirés PROPREMENT
            State s = DATA.get(handler.player.getUuid());
            if (s != null) {                             // état transient purgé
                s.jobSnap = null; s.jobAcc = null;
                s.wearItem = new Item[6];
                s.wearDmg = new int[6];
                s.wearAcc = new float[6];
            }
        });

        registerCombatHooks();
        registerDriftHooks();
        registerLoot();

        Perf.tick("accessoires", srv -> {
            long t = srv.getTicks();
            if (dirty && t % 1200 == 0) { dirty = false; save(); }
            List<ServerPlayerEntity> players = srv.getPlayerManager().getPlayerList();
            for (ServerPlayerEntity pl : players) {
                State s = DATA.get(pl.getUuid());
                if (s == null || s.empty()) continue;
                tickHarpoon(pl, s);                       // chaque tick (fenêtre courte)
                if (t % 5 == 0) tickMagnet(pl, s);
                if (t % 20 == 0) tickSecond(pl, s);
            }
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> {
            dispatcher.register(literal("accessoires").executes(ctx -> {
                ServerPlayerEntity pl = ctx.getSource().getPlayer();
                if (pl != null) open(pl);
                return 1;
            }));
            dispatcher.register(literal("curios").executes(ctx -> {
                ServerPlayerEntity pl = ctx.getSource().getPlayer();
                if (pl != null) open(pl);
                return 1;
            }));
        });
    }

    public static void open(ServerPlayerEntity pl) { sendData(pl, true); }

    // ══════════════════ RÉSEAU ════════════════════════════════════════════

    private static void handle(ServerPlayerEntity pl, AccessoryActionPayload p) {
        switch (p.op()) {
            case AccessoryActionPayload.OP_EQUIP -> {
                int idx = p.index();
                if (idx < 0 || idx >= pl.getInventory().size()) break;
                ItemStack stack = pl.getInventory().getStack(idx);
                if (!(stack.getItem() instanceof AccessoryItem acc)) break;
                if (equip(pl, acc.effect)) stack.decrement(1);
                else feedback(pl, "§cEmplacement « " + acc.effect.slot.label + " » déjà occupé.");
            }
            case AccessoryActionPayload.OP_UNEQUIP -> {
                int idx = p.index();
                if (idx < 0 || idx >= SLOTS) break;
                unequip(pl, Slot.values()[idx]);
            }
            default -> { /* refresh */ }
        }
        sendData(pl, false);
    }

    private static void sendData(ServerPlayerEntity pl, boolean open) {
        State s = DATA.get(pl.getUuid());
        String[] eq = new String[SLOTS];
        for (int i = 0; i < SLOTS; i++) {
            Effect e = s == null ? null : s.eq[i];
            eq[i] = e == null ? "" : e.id;
        }
        List<Integer> slots = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        var inv = pl.getInventory();
        for (int i = 0; i < inv.size(); i++) {
            if (inv.getStack(i).getItem() instanceof AccessoryItem acc) {
                slots.add(i);
                ids.add(acc.effect.id);
            }
        }
        int[] bagSlots = new int[slots.size()];
        String[] bagIds = new String[ids.size()];
        for (int i = 0; i < bagSlots.length; i++) { bagSlots[i] = slots.get(i); bagIds[i] = ids.get(i); }
        ServerPlayNetworking.send(pl, new AccessoriesDataPayload(eq, bagSlots, bagIds, open));
    }

    private static void feedback(ServerPlayerEntity pl, String msg) {
        pl.sendMessage(Text.literal(msg), true);
    }

    // ══════════════════ HOOKS ÉVÉNEMENTIELS ═══════════════════════════════

    private static void registerCombatHooks() {
        // CAPE D'ALBATROS : immunité TOTALE aux dégâts de chute (annulation nette,
        // pas un soin post-hoc — la mort par chute ne doit jamais se déclencher).
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (entity instanceof ServerPlayerEntity pl
                    && source.isIn(DamageTypeTags.IS_FALL)
                    && has(pl.getUuid(), Effect.CAPE_ALBATROS)) return false;
            return true;
        });

        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, baseDamage, taken, blocked) -> {
            if (reentrant || blocked || taken <= 0f) return;
            if (!(entity instanceof ServerPlayerEntity pl)) return;
            State s = DATA.get(pl.getUuid());
            if (s == null) return;
            s.lastHitMs = System.currentTimeMillis();      // reflux : sortie de combat

            // AMULETTE ANTI-SQUALE : -30 % des dégâts d'un requin, rendus en soin
            // (même approche que Runes.DAMAGE_RESIST : ALLOW_DAMAGE ne peut que
            // tout annuler, pas atténuer).
            if (!has(pl.getUuid(), Effect.SQUALE)) return;
            var atk = source.getAttacker();
            boolean shark = atk instanceof gg.echelon.harbor.entity.SharkEntity
                    || atk instanceof gg.echelon.harbor.entity.BullSharkEntity
                    || atk instanceof gg.echelon.harbor.entity.HerbivoreSharkEntity;
            if (!shark) return;
            reentrant = true;
            try { pl.heal(taken * 0.30f); } finally { reentrant = false; }
        });
    }

    /** AMULETTE DE L'ÉPAVISTE : 10 % de rejouer la table de loot d'un débris. */
    private static void registerDriftHooks() {
        UseEntityCallback.EVENT.register((player, world, hand, entity, hit) -> {
            if (hand == Hand.MAIN_HAND) driftBonus(player, entity);
            return ActionResult.PASS;
        });
        AttackEntityCallback.EVENT.register((player, world, hand, entity, hit) -> {
            driftBonus(player, entity);
            return ActionResult.PASS;
        });
    }

    private static void driftBonus(net.minecraft.entity.player.PlayerEntity player,
                                   net.minecraft.entity.Entity entity) {
        if (player.getWorld().isClient) return;
        if (!(player instanceof ServerPlayerEntity pl)) return;
        if (!(entity instanceof gg.echelon.harbor.entity.DriftEntity drift)) return;
        if (drift.variant() == 6) return;                   // tonneau de poudre : pas un butin
        if (!has(pl.getUuid(), Effect.EPAVISTE)) return;
        if (RNG.nextFloat() >= 0.10f) return;
        for (ItemStack st : gg.echelon.harbor.entity.DriftEntity.loot(
                drift.variant(), pl.getServerWorld().getRandom())) {
            if (st == null || st.isEmpty()) continue;
            if (!pl.giveItemStack(st)) pl.dropItem(st, false);
        }
        feedback(pl, "§6✦ §fÉpaviste §7— double butin !");
    }

    /** les 10 amulettes puissantes : loot rare des coffres de donjon vanilla. */
    private static void registerLoot() {
        net.fabricmc.fabric.api.loot.v3.LootTableEvents.MODIFY.register((key, builder, source, lookup) -> {
            if (!source.isBuiltin()) return;
            String path = key.getValue().getPath();
            if (!(path.equals("chests/simple_dungeon") || path.equals("chests/stronghold_corridor")
                    || path.equals("chests/abandoned_mineshaft") || path.equals("chests/buried_treasure")
                    || path.equals("chests/shipwreck_treasure") || path.equals("chests/underwater_ruin_big"))) return;

            var pool = net.minecraft.loot.LootPool.builder()
                    .rolls(net.minecraft.loot.provider.number.ConstantLootNumberProvider.create(1))
                    .conditionally(net.minecraft.loot.condition.RandomChanceLootCondition.builder(LOOT_CHANCE));
            boolean any = false;
            for (Effect e : Effect.values()) {
                if (!e.lootable) continue;
                Item it = ITEMS.get(e);
                if (it == null) continue;
                pool.with(net.minecraft.loot.entry.ItemEntry.builder(it));
                any = true;
            }
            if (any) builder.pool(pool);
        });
    }

    // ══════════════════ TICKS ═════════════════════════════════════════════

    /**
     * AMULETTE DU HARPONNEUR : on ne peut pas raccourcir un cooldown en cours par
     * l'API, mais on peut le COUPER. Dès qu'il ne reste plus que 25 % du temps,
     * on l'efface — soit exactement -25 % de recharge, sans toucher au harpon.
     */
    private static void tickHarpoon(ServerPlayerEntity pl, State s) {
        if (s.eq[Slot.AMULETTE.ordinal()] != Effect.HARPONNEUR) return;
        var cd = pl.getItemCooldownManager();
        for (Hand h : Hand.values()) {
            Item it = pl.getStackInHand(h).getItem();
            if (!(it instanceof HarpoonItem)) continue;
            if (!cd.isCoolingDown(it)) continue;
            if (cd.getCooldownProgress(it, 0f) <= 0.25f) cd.remove(it);
        }
    }

    /** AMULETTE MAGNÉTIQUE : aspire les items libres dans 4 blocs. */
    private static void tickMagnet(ServerPlayerEntity pl, State s) {
        if (s.eq[Slot.AMULETTE.ordinal()] != Effect.AIMANT) return;
        Box box = pl.getBoundingBox().expand(4.0);
        List<ItemEntity> items = pl.getServerWorld().getEntitiesByClass(ItemEntity.class, box,
                e -> e.isAlive() && !e.cannotPickup());
        if (items.isEmpty()) return;
        Vec3d target = pl.getPos().add(0, 0.4, 0);
        for (ItemEntity ie : items) {
            Vec3d d = target.subtract(ie.getPos());
            double dist = d.length();
            if (dist < 0.4) { ie.setPickupDelay(0); continue; }
            ie.setPickupDelay(0);
            ie.setVelocity(d.normalize().multiply(Math.min(0.45, 0.12 + dist * 0.08)));
            ie.velocityModified = true;
        }
    }

    /** statuts + effets lents (1×/s), pattern {@link Runes#init()}. */
    private static void tickSecond(ServerPlayerEntity pl, State s) {
        UUID id = pl.getUuid();
        syncAttributes(pl);                       // filet de sécurité respawn/dimension

        Effect am = s.eq[Slot.AMULETTE.ordinal()];
        if (am == Effect.BRANCHIES)
            pl.addStatusEffect(new StatusEffectInstance(StatusEffects.WATER_BREATHING, 40, 0, true, false, false));
        if (am == Effect.BRAISE)
            pl.addStatusEffect(new StatusEffectInstance(StatusEffects.FIRE_RESISTANCE, 40, 0, true, false, false));
        if (am == Effect.SIRENE && pl.isSubmergedInWater())
            pl.addStatusEffect(new StatusEffectInstance(StatusEffects.DOLPHINS_GRACE, 40, 0, true, false, false));
        if (am == Effect.LUNETTES && pl.isSubmergedInWater())
            pl.addStatusEffect(new StatusEffectInstance(StatusEffects.NIGHT_VISION, 260, 0, true, false, false));
        if (am == Effect.REFLUX && System.currentTimeMillis() - s.lastHitMs > 8000L
                && pl.getHealth() < pl.getMaxHealth())
            pl.addStatusEffect(new StatusEffectInstance(StatusEffects.REGENERATION, 40, 0, true, false, false));

        // CAPE D'ALBATROS : chute ralentie dès que la descente s'emballe.
        if (s.eq[Slot.CAPE.ordinal()] == Effect.CAPE_ALBATROS
                && !pl.isOnGround() && !pl.isTouchingWater() && !pl.isFallFlying()
                && pl.getVelocity().y < -0.4)
            pl.addStatusEffect(new StatusEffectInstance(StatusEffects.SLOW_FALLING, 40, 0, true, false, false));

        if (am == Effect.SAVOIR) tickJobXp(pl, s);
        if (s.eq[Slot.CEINTURE.ordinal()] == Effect.CEINTURE_GABIER) tickBelt(pl, s);
    }

    /**
     * AMULETTE DU SAVOIR : +15 % d'XP de métier. {@link Jobs#addXp} n'expose
     * aucun point d'accroche et {@code Jobs.java} est hors périmètre — on
     * OBSERVE donc les totaux publics ({@link Jobs#total}) et on recrédite la
     * prime. Le relevé est repris APRÈS le versement : la prime ne se prime
     * jamais elle-même.
     */
    private static void tickJobXp(ServerPlayerEntity pl, State s) {
        Jobs.Job[] jobs = Jobs.Job.values();
        if (s.jobSnap == null || s.jobSnap.length != jobs.length) {
            s.jobSnap = new long[jobs.length];
            s.jobAcc = new float[jobs.length];
            for (int i = 0; i < jobs.length; i++) s.jobSnap[i] = Jobs.total(pl.getUuid(), jobs[i]);
            return;
        }
        for (int i = 0; i < jobs.length; i++) {
            long now = Jobs.total(pl.getUuid(), jobs[i]);
            long delta = now - s.jobSnap[i];
            if (delta > 0) {
                s.jobAcc[i] += delta * 0.15f;
                int bonus = (int) s.jobAcc[i];
                if (bonus > 0) {
                    s.jobAcc[i] -= bonus;
                    Jobs.addXp(pl, jobs[i], bonus);
                }
            }
            s.jobSnap[i] = Jobs.total(pl.getUuid(), jobs[i]);   // relevé APRÈS la prime
        }
    }

    /**
     * CEINTURE DU GABIER : -20 % d'usure. On mesure l'usure réellement encaissée
     * par les 6 pièces portées depuis le relevé précédent et on en rembourse le
     * cinquième (reste fractionnaire accumulé, donc même les petites usures
     * finissent par payer).
     */
    private static void tickBelt(ServerPlayerEntity pl, State s) {
        EquipmentSlot[] slots = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS,
                EquipmentSlot.FEET, EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND};
        for (int i = 0; i < slots.length; i++) {
            ItemStack st = pl.getEquippedStack(slots[i]);
            if (st.isEmpty() || !st.isDamageable()) {
                s.wearItem[i] = null; s.wearDmg[i] = 0; s.wearAcc[i] = 0f;
                continue;
            }
            if (s.wearItem[i] != st.getItem()) {          // pièce changée : on repart de zéro
                s.wearItem[i] = st.getItem();
                s.wearDmg[i] = st.getDamage();
                s.wearAcc[i] = 0f;
                continue;
            }
            int delta = st.getDamage() - s.wearDmg[i];
            if (delta > 0) {
                s.wearAcc[i] += delta * 0.20f;
                int refund = (int) s.wearAcc[i];
                if (refund > 0) {
                    s.wearAcc[i] -= refund;
                    st.setDamage(Math.max(0, st.getDamage() - refund));
                }
            }
            s.wearDmg[i] = st.getDamage();
        }
    }

    // ══════════════════ PERSISTANCE ═══════════════════════════════════════

    private static Path file() {
        return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_accessoires.json");
    }

    private static synchronized void save() {
        if (server == null) return;
        JsonObject root = new JsonObject();
        for (var e : DATA.entrySet()) {
            State s = e.getValue();
            if (s.empty()) continue;
            JsonArray arr = new JsonArray();
            for (Effect eff : s.eq) arr.add(eff == null ? "" : eff.id);
            root.add(e.getKey().toString(), arr);
        }
        try {
            SafeIO.writeString(file(), root.toString());
        } catch (Exception ex) {
            Harbor.LOGGER.error("Sauvegarde des accessoires impossible", ex);
        }
    }

    private static void load() {
        DATA.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            for (var e : root.entrySet()) {
                State s = new State();
                JsonArray arr = e.getValue().getAsJsonArray();
                for (int i = 0; i < Math.min(SLOTS, arr.size()); i++) {
                    Effect eff = Effect.byId(arr.get(i).getAsString());
                    if (eff != null && eff.slot.ordinal() == i) s.eq[i] = eff;
                }
                DATA.put(UUID.fromString(e.getKey()), s);
            }
            Harbor.LOGGER.info("Harbor — Accessoires : {} joueur(s) chargé(s).", DATA.size());
        } catch (Exception ex) {
            Harbor.LOGGER.error("Chargement des accessoires impossible", ex);
        }
    }
}
