package gg.echelon.harbor.game;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.ClickEvent;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;

/**
 * OBJETS & INVENTAIRE façon Essentials. Les commandes qui CRÉENT des objets
 * (/give, /i, /more, /repair, /enchant) sont réservées aux op (niveau 2) et
 * vérifiées côté serveur. /hat et /ci (avec confirmation) restent accessibles à
 * tous car sans triche. Feedback en chat propre DA Harbor.
 */
public final class ItemCommands {

    private static MinecraftServer server;
    /** joueurs ayant demandé /ci et en attente du "/ci confirm". */
    private static final Set<UUID> CI_PENDING = new HashSet<>();

    private ItemCommands() {}

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> server = s);

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> {
            dispatcher.register(literal("give").requires(gg.echelon.harbor.game.perms.Perms.req(gg.echelon.harbor.game.perms.PermNodes.GIVE))
                    .then(argument("joueur", StringArgumentType.word())
                            .suggests(Suggest.PLAYERS)
                            .then(argument("item", StringArgumentType.word())
                                    .suggests(Suggest.ITEMS)
                                    .executes(ctx -> give(ctx.getSource().getPlayer(),
                                            StringArgumentType.getString(ctx, "joueur"),
                                            StringArgumentType.getString(ctx, "item"), 1))
                                    .then(argument("n", IntegerArgumentType.integer(1, 6400))
                                            .executes(ctx -> give(ctx.getSource().getPlayer(),
                                                    StringArgumentType.getString(ctx, "joueur"),
                                                    StringArgumentType.getString(ctx, "item"),
                                                    IntegerArgumentType.getInteger(ctx, "n")))))));
            for (String alias : new String[]{"i", "item"}) {
                dispatcher.register(literal(alias).requires(gg.echelon.harbor.game.perms.Perms.req(gg.echelon.harbor.game.perms.PermNodes.GIVE))
                        .then(argument("item", StringArgumentType.word())
                                .suggests(Suggest.ITEMS)
                                .executes(ctx -> giveSelf(ctx.getSource().getPlayer(),
                                        StringArgumentType.getString(ctx, "item"), 1))
                                .then(argument("n", IntegerArgumentType.integer(1, 6400))
                                        .executes(ctx -> giveSelf(ctx.getSource().getPlayer(),
                                                StringArgumentType.getString(ctx, "item"),
                                                IntegerArgumentType.getInteger(ctx, "n"))))));
            }
            dispatcher.register(literal("more").requires(gg.echelon.harbor.game.perms.Perms.req(gg.echelon.harbor.game.perms.PermNodes.MORE))
                    .executes(ctx -> more(ctx.getSource().getPlayer())));
            dispatcher.register(literal("repair").requires(gg.echelon.harbor.game.perms.Perms.req(gg.echelon.harbor.game.perms.PermNodes.REPAIR))
                    .executes(ctx -> repair(ctx.getSource().getPlayer(), false))
                    .then(literal("all").executes(ctx -> repair(ctx.getSource().getPlayer(), true))));
            dispatcher.register(literal("enchant").requires(gg.echelon.harbor.game.perms.Perms.req(gg.echelon.harbor.game.perms.PermNodes.ENCHANT))
                    .then(argument("ench", StringArgumentType.word())
                            .suggests(Suggest.ENCHANTS)
                            .executes(ctx -> enchant(ctx.getSource().getPlayer(),
                                    StringArgumentType.getString(ctx, "ench"), 1))
                            .then(argument("niv", IntegerArgumentType.integer(1, 255))
                                    .executes(ctx -> enchant(ctx.getSource().getPlayer(),
                                            StringArgumentType.getString(ctx, "ench"),
                                            IntegerArgumentType.getInteger(ctx, "niv"))))));

            // ── sans triche : accessible à tous ──
            dispatcher.register(literal("hat").executes(ctx -> hat(ctx.getSource().getPlayer())));
            for (String alias : new String[]{"clearinventory", "ci"}) {
                dispatcher.register(literal(alias)
                        .executes(ctx -> ci(ctx.getSource().getPlayer(), false))
                        .then(literal("confirm").executes(ctx -> ci(ctx.getSource().getPlayer(), true))));
            }
        });
    }

    private static Item resolve(String id) {
        Identifier ident = id.contains(":") ? Identifier.tryParse(id) : Identifier.of("minecraft", id);
        if (ident == null) return null;
        return net.minecraft.registry.Registries.ITEM.getOrEmpty(ident).orElse(null);
    }

    private static int give(ServerPlayerEntity op, String name, String itemId, int count) {
        if (op == null) return 0;
        ServerPlayerEntity to = server.getPlayerManager().getPlayer(name);
        if (to == null) {
            op.sendMessage(Text.literal("§cJoueur introuvable : " + name), false);
            return 0;
        }
        Item item = resolve(itemId);
        if (item == null) {
            op.sendMessage(Text.literal("§cObjet inconnu : " + itemId), false);
            return 0;
        }
        to.giveItemStack(new ItemStack(item, count));
        op.sendMessage(feedback("📦", "Donné " + count + "× " + itemId + " à " + to.getGameProfile().getName()), false);
        Notices.toast(op, "📦", "toast.harbor.item.give", to.getGameProfile().getName(), Notices.GREEN);
        return 1;
    }

    private static int giveSelf(ServerPlayerEntity pl, String itemId, int count) {
        if (pl == null) return 0;
        Item item = resolve(itemId);
        if (item == null) {
            pl.sendMessage(Text.literal("§cObjet inconnu : " + itemId), false);
            return 0;
        }
        pl.giveItemStack(new ItemStack(item, count));
        pl.sendMessage(feedback("📦", "Reçu " + count + "× " + itemId), false);
        Notices.toast(pl, "📦", "toast.harbor.item.get", count + "× " + itemId, Notices.GREEN);
        return 1;
    }

    private static int more(ServerPlayerEntity pl) {
        if (pl == null) return 0;
        ItemStack s = pl.getMainHandStack();
        if (s.isEmpty()) {
            pl.sendMessage(Text.literal("§cRien en main."), false);
            return 0;
        }
        s.setCount(s.getMaxCount());
        pl.sendMessage(feedback("📦", "Pile remplie."), false);
        Notices.toast(pl, "📦", "toast.harbor.item.more", Notices.GREEN);
        return 1;
    }

    private static int repair(ServerPlayerEntity pl, boolean all) {
        if (pl == null) return 0;
        int fixed = 0;
        if (all) {
            for (int i = 0; i < pl.getInventory().size(); i++) fixed += repairStack(pl.getInventory().getStack(i));
        } else {
            fixed += repairStack(pl.getMainHandStack());
        }
        if (fixed == 0) {
            pl.sendMessage(Text.literal("§7Rien à réparer."), false);
            return 0;
        }
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.BLOCK_ANVIL_USE, SoundCategory.PLAYERS, 0.5f, 1.4f);
        pl.sendMessage(feedback("🔧", fixed + " objet(s) réparé(s)."), false);
        Notices.toast(pl, "🔧", "toast.harbor.item.repair", String.valueOf(fixed), Notices.GREEN);
        return 1;
    }

    private static int repairStack(ItemStack s) {
        if (s.isEmpty() || !s.isDamageable() || s.getDamage() == 0) return 0;
        s.setDamage(0);
        return 1;
    }

    private static int enchant(ServerPlayerEntity pl, String enchId, int level) {
        if (pl == null) return 0;
        ItemStack s = pl.getMainHandStack();
        if (s.isEmpty()) {
            pl.sendMessage(Text.literal("§cRien en main à enchanter."), false);
            return 0;
        }
        Identifier ident = enchId.contains(":") ? Identifier.tryParse(enchId) : Identifier.of("minecraft", enchId);
        RegistryEntry<Enchantment> entry = ident == null ? null : pl.getServerWorld().getRegistryManager()
                .get(RegistryKeys.ENCHANTMENT).getEntry(ident).orElse(null);
        if (entry == null) {
            pl.sendMessage(Text.literal("§cEnchantement inconnu : " + enchId), false);
            return 0;
        }
        s.addEnchantment(entry, level);
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.BLOCK_ENCHANTMENT_TABLE_USE, SoundCategory.PLAYERS, 0.5f, 1.2f);
        pl.sendMessage(feedback("✨", enchId + " " + level + " appliqué."), false);
        Notices.toast(pl, "✨", "toast.harbor.item.enchant", enchId + " " + level, Notices.GREEN);
        return 1;
    }

    private static int hat(ServerPlayerEntity pl) {
        if (pl == null) return 0;
        // confort : réservé aux membres gradés (grade >= 1) ou staff
        if (!gg.echelon.harbor.game.perms.Perms.comfortGate(pl)) return 0;
        ItemStack hand = pl.getMainHandStack();
        ItemStack head = pl.getInventory().getArmorStack(3);   // 3 = casque
        if (hand.isEmpty() && head.isEmpty()) {
            pl.sendMessage(Text.literal("§7Rien à mettre sur la tête."), false);
            return 0;
        }
        pl.getInventory().setStack(39, hand.copy());   // slot casque
        pl.setStackInHand(net.minecraft.util.Hand.MAIN_HAND, head.copy());
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.ITEM_ARMOR_EQUIP_LEATHER.value(), SoundCategory.PLAYERS, 0.6f, 1.2f);
        pl.sendMessage(feedback("🎩", "Chapeau !"), false);
        Notices.toast(pl, "🎩", "toast.harbor.item.hat", Notices.GREEN);
        return 1;
    }

    private static int ci(ServerPlayerEntity pl, boolean confirm) {
        if (pl == null) return 0;
        if (!confirm) {
            CI_PENDING.add(pl.getUuid());
            pl.sendMessage(Text.literal("⚠ ").setStyle(Chat.style(0xE0645A))
                    .append(Text.literal("Vider TOUT ton inventaire ? ").setStyle(Chat.style(0xE8F5EC)))
                    .append(Text.literal("[Confirmer]").setStyle(Chat.style(0xFFD060)
                            .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/ci confirm")))), false);
            return 1;
        }
        if (!CI_PENDING.remove(pl.getUuid())) {
            pl.sendMessage(Text.literal("§7Fais d'abord §f/ci§7 pour confirmer."), false);
            return 0;
        }
        pl.getInventory().clear();
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.ENTITY_ITEM_BREAK, SoundCategory.PLAYERS, 0.5f, 1f);
        pl.sendMessage(feedback("🧹", "Inventaire vidé."), false);
        Notices.toast(pl, "🧹", "toast.harbor.item.clear", Notices.GOLD);
        return 1;
    }

    private static Text feedback(String icon, String msg) {
        return Text.literal(icon + " ").setStyle(Chat.style(0x54C8E6))
                .append(Text.literal(msg).setStyle(Chat.style(0xE8F5EC)));
    }
}
