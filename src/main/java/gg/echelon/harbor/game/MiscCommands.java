package gg.echelon.harbor.game;

import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.screen.AnvilScreenHandler;
import net.minecraft.screen.CraftingScreenHandler;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.GrindstoneScreenHandler;
import net.minecraft.screen.ScreenHandlerContext;
import net.minecraft.screen.ScreenHandlerType;
import net.minecraft.screen.SimpleNamedScreenHandlerFactory;
import net.minecraft.screen.StonecutterScreenHandler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.Heightmap;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;

/**
 * PETITES COMMANDES utiles d'Essentials, accessibles à tous : /suicide, /ping,
 * /top, /jump, /ext (s'éteindre), et l'ouverture à distance d'interfaces
 * utilitaires — /workbench (/wb), /enderchest (/ec), /anvil, /grindstone,
 * /stonecutter. Feedback en chat propre DA Harbor.
 */
public final class MiscCommands {

    private static MinecraftServer server;

    private MiscCommands() {}

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> server = s);

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> {
            dispatcher.register(literal("suicide").executes(ctx -> suicide(ctx.getSource().getPlayer())));
            dispatcher.register(literal("ping")
                    .executes(ctx -> ping(ctx.getSource().getPlayer(), null))
                    .then(argument("joueur", StringArgumentType.word()).suggests(Suggest.PLAYERS)
                            .executes(ctx -> ping(ctx.getSource().getPlayer(),
                                    StringArgumentType.getString(ctx, "joueur")))));
            dispatcher.register(literal("top").executes(ctx -> top(ctx.getSource().getPlayer())));
            dispatcher.register(literal("jump").executes(ctx -> jump(ctx.getSource().getPlayer())));
            for (String a : new String[]{"ext", "extinguish"}) {
                dispatcher.register(literal(a).executes(ctx -> ext(ctx.getSource().getPlayer())));
            }
            for (String a : new String[]{"workbench", "wb", "craft"}) {
                dispatcher.register(literal(a).executes(ctx -> workbench(ctx.getSource().getPlayer())));
            }
            for (String a : new String[]{"enderchest", "ec"}) {
                dispatcher.register(literal(a).executes(ctx -> enderchest(ctx.getSource().getPlayer())));
            }
            dispatcher.register(literal("anvil").executes(ctx -> anvil(ctx.getSource().getPlayer())));
            dispatcher.register(literal("grindstone").executes(ctx -> grindstone(ctx.getSource().getPlayer())));
            dispatcher.register(literal("stonecutter").executes(ctx -> stonecutter(ctx.getSource().getPlayer())));
        });
    }

    private static int suicide(ServerPlayerEntity pl) {
        if (pl == null) return 0;
        pl.setHealth(0f);
        return 1;
    }

    private static int ping(ServerPlayerEntity asker, String name) {
        if (asker == null) return 0;
        ServerPlayerEntity t = name == null ? asker : server.getPlayerManager().getPlayer(name);
        if (t == null) {
            asker.sendMessage(Text.literal("§cJoueur hors ligne : " + name), false);
            return 0;
        }
        String who = t == asker ? "Ton ping" : t.getGameProfile().getName();
        asker.sendMessage(Text.literal("📶 ").setStyle(Chat.style(0x5AE68C))
                .append(Text.literal(who + " : " + t.networkHandler.getLatency() + " ms").setStyle(Chat.style(0xE8F5EC))), false);
        return 1;
    }

    private static int top(ServerPlayerEntity pl) {
        if (pl == null) return 0;
        // confort : réservé aux membres gradés (grade >= 1) ou staff
        if (!gg.echelon.harbor.game.perms.Perms.comfortGate(pl)) return 0;
        int x = pl.getBlockX(), z = pl.getBlockZ();
        int y = pl.getServerWorld().getTopY(Heightmap.Type.MOTION_BLOCKING, x, z);
        Teleports.recordBack(pl);
        pl.teleport(pl.getServerWorld(), x + 0.5, y, z + 0.5, pl.getYaw(), pl.getPitch());
        pl.sendMessage(feedback("⤒", "Hissé au sommet."), false);
        Notices.toast(pl, "⤒", "toast.harbor.misc.top", Notices.TEAL);
        return 1;
    }

    private static int jump(ServerPlayerEntity pl) {
        if (pl == null) return 0;
        HitResult hit = pl.raycast(300, 1.0f, false);
        if (hit.getType() == HitResult.Type.MISS) {
            pl.sendMessage(Text.literal("§7Rien en vue — vise un bloc."), false);
            return 0;
        }
        Vec3d p = hit.getPos();
        Teleports.recordBack(pl);
        pl.teleport(pl.getServerWorld(), p.x, p.y, p.z, pl.getYaw(), pl.getPitch());
        pl.sendMessage(feedback("➹", "Téléporté là où tu regardais."), false);
        Notices.toast(pl, "➹", "toast.harbor.misc.jump", Notices.TEAL);
        return 1;
    }

    private static int ext(ServerPlayerEntity pl) {
        if (pl == null) return 0;
        pl.setFireTicks(0);
        pl.extinguish();
        pl.sendMessage(feedback("💧", "Flammes éteintes."), false);
        Notices.toast(pl, "💧", "toast.harbor.misc.ext", Notices.TEAL);
        return 1;
    }

    private static ScreenHandlerContext ctx(ServerPlayerEntity pl) {
        return ScreenHandlerContext.create(pl.getServerWorld(), pl.getBlockPos());
    }

    private static int workbench(ServerPlayerEntity pl) {
        if (pl == null) return 0;
        pl.openHandledScreen(new SimpleNamedScreenHandlerFactory(
                (syncId, inv, p) -> new CraftingScreenHandler(syncId, inv, ctx(pl)),
                Text.literal("§9⚓ Établi")));
        return 1;
    }

    private static int enderchest(ServerPlayerEntity pl) {
        if (pl == null) return 0;
        pl.openHandledScreen(new SimpleNamedScreenHandlerFactory(
                (syncId, inv, p) -> GenericContainerScreenHandler.createGeneric9x3(syncId, inv, pl.getEnderChestInventory()),
                Text.literal("§9⚓ Coffre de l'Ender")));
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.BLOCK_ENDER_CHEST_OPEN, SoundCategory.PLAYERS, 0.5f, 1.1f);
        return 1;
    }

    private static int anvil(ServerPlayerEntity pl) {
        if (pl == null) return 0;
        pl.openHandledScreen(new SimpleNamedScreenHandlerFactory(
                (syncId, inv, p) -> new AnvilScreenHandler(syncId, inv, ctx(pl)),
                Text.literal("§9⚓ Enclume")));
        return 1;
    }

    private static int grindstone(ServerPlayerEntity pl) {
        if (pl == null) return 0;
        pl.openHandledScreen(new SimpleNamedScreenHandlerFactory(
                (syncId, inv, p) -> new GrindstoneScreenHandler(syncId, inv, ctx(pl)),
                Text.literal("§9⚓ Meule")));
        return 1;
    }

    private static int stonecutter(ServerPlayerEntity pl) {
        if (pl == null) return 0;
        pl.openHandledScreen(new SimpleNamedScreenHandlerFactory(
                (syncId, inv, p) -> new StonecutterScreenHandler(syncId, inv, ctx(pl)),
                Text.literal("§9⚓ Tailleur de pierre")));
        return 1;
    }

    private static Text feedback(String icon, String msg) {
        return Text.literal(icon + " ").setStyle(Chat.style(0x54C8E6))
                .append(Text.literal(msg).setStyle(Chat.style(0xE8F5EC)));
    }
}
