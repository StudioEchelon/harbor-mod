package gg.echelon.harbor.game;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.network.packet.s2c.play.GameStateChangeS2CPacket;
import net.minecraft.network.packet.s2c.play.WorldTimeUpdateS2CPacket;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;

/**
 * TEMPS & MÉTÉO. Commandes op (niveau 2) qui agissent sur le monde du joueur
 * (chaque joueur a son propre monde-radeau, donc c'est bien « par monde ») :
 * /time set, /day, /night, /weather, /sun. Plus /ptime et /pweather : heure et
 * météo PERSONNELLES, purement côté client (paquets renvoyés périodiquement),
 * sans toucher au monde ni aux spawns — accessibles à tous.
 *
 * <p>Note : le système météo dynamique d'Harbor ({@link Weather}) peut reprendre
 * la main sur la météo réelle du monde à sa prochaine transition ; /pweather,
 * lui, reste stable car client-only.</p>
 */
public final class WorldCommands {

    /** heure client verrouillée par joueur (ticks 0..24000), absent = suit le monde. */
    private static final Map<UUID, Long> PTIME = new HashMap<>();
    /** météo client par joueur : 0 = clair, 1 = pluie, absent = suit le monde. */
    private static final Map<UUID, Integer> PWEATHER = new HashMap<>();

    private WorldCommands() {}

    public static void init() {
        // renvoi périodique de l'heure/météo perso — tick gaté (rien si maps vides)
        ServerTickEvents.END_SERVER_TICK.register(srv -> {
            if ((PTIME.isEmpty() && PWEATHER.isEmpty()) || srv.getTicks() % 40 != 0) return;
            for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
                Long t = PTIME.get(pl.getUuid());
                if (t != null) {
                    pl.networkHandler.sendPacket(new WorldTimeUpdateS2CPacket(
                            pl.getServerWorld().getTime(), t, false));
                }
                Integer w = PWEATHER.get(pl.getUuid());
                if (w != null) {
                    pl.networkHandler.sendPacket(new GameStateChangeS2CPacket(
                            w == 1 ? GameStateChangeS2CPacket.RAIN_STARTED : GameStateChangeS2CPacket.RAIN_STOPPED, 0f));
                }
            }
        });

        ServerPlayConnectionEvents.DISCONNECT.register((handler, srv) -> {
            PTIME.remove(handler.player.getUuid());
            PWEATHER.remove(handler.player.getUuid());
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> {
            dispatcher.register(literal("day").requires(gg.echelon.harbor.game.perms.Perms.req(gg.echelon.harbor.game.perms.PermNodes.WORLD))
                    .executes(ctx -> setTime(ctx.getSource().getPlayer(), 1000)));
            dispatcher.register(literal("night").requires(gg.echelon.harbor.game.perms.Perms.req(gg.echelon.harbor.game.perms.PermNodes.WORLD))
                    .executes(ctx -> setTime(ctx.getSource().getPlayer(), 13000)));
            dispatcher.register(literal("time").requires(gg.echelon.harbor.game.perms.Perms.req(gg.echelon.harbor.game.perms.PermNodes.WORLD))
                    .then(literal("set")
                            .then(literal("day").executes(ctx -> setTime(ctx.getSource().getPlayer(), 1000)))
                            .then(literal("night").executes(ctx -> setTime(ctx.getSource().getPlayer(), 13000)))
                            .then(argument("val", IntegerArgumentType.integer(0, 24000))
                                    .executes(ctx -> setTime(ctx.getSource().getPlayer(),
                                            IntegerArgumentType.getInteger(ctx, "val"))))));

            dispatcher.register(literal("sun").requires(gg.echelon.harbor.game.perms.Perms.req(gg.echelon.harbor.game.perms.PermNodes.WORLD))
                    .executes(ctx -> setWeather(ctx.getSource().getPlayer(), 0, 0)));
            dispatcher.register(literal("weather").requires(gg.echelon.harbor.game.perms.Perms.req(gg.echelon.harbor.game.perms.PermNodes.WORLD))
                    .then(literal("clear").executes(ctx -> setWeather(ctx.getSource().getPlayer(), 0, 0)))
                    .then(literal("rain").executes(ctx -> setWeather(ctx.getSource().getPlayer(), 1, 0)))
                    .then(literal("thunder").executes(ctx -> setWeather(ctx.getSource().getPlayer(), 1, 1))));

            // ── perso, client-only, tous joueurs ──
            dispatcher.register(literal("ptime")
                    .then(literal("day").executes(ctx -> pTime(ctx.getSource().getPlayer(), 1000L)))
                    .then(literal("night").executes(ctx -> pTime(ctx.getSource().getPlayer(), 13000L)))
                    .then(literal("reset").executes(ctx -> pTime(ctx.getSource().getPlayer(), null)))
                    .then(argument("val", IntegerArgumentType.integer(0, 24000))
                            .executes(ctx -> pTime(ctx.getSource().getPlayer(),
                                    (long) IntegerArgumentType.getInteger(ctx, "val")))));
            dispatcher.register(literal("pweather")
                    .then(literal("sun").executes(ctx -> pWeather(ctx.getSource().getPlayer(), 0)))
                    .then(literal("clear").executes(ctx -> pWeather(ctx.getSource().getPlayer(), 0)))
                    .then(literal("rain").executes(ctx -> pWeather(ctx.getSource().getPlayer(), 1)))
                    .then(literal("reset").executes(ctx -> pWeather(ctx.getSource().getPlayer(), -1))));
        });
    }

    private static int setTime(ServerPlayerEntity pl, int val) {
        if (pl == null) return 0;
        ServerWorld w = pl.getServerWorld();
        long day = w.getTimeOfDay() - (w.getTimeOfDay() % 24000);
        w.setTimeOfDay(day + val);
        pl.sendMessage(msg("🕗", "Heure du monde réglée sur " + val + "."), false);
        Notices.toast(pl, "🕗", "toast.harbor.world.time", String.valueOf(val), Notices.GOLD);
        return 1;
    }

    private static int setWeather(ServerPlayerEntity pl, int rain, int thunder) {
        if (pl == null) return 0;
        ServerWorld w = pl.getServerWorld();
        if (rain == 0) w.setWeather(6000, 0, false, false);
        else w.setWeather(0, 6000, true, thunder == 1);
        pl.sendMessage(msg("☁", rain == 0 ? "Ciel dégagé." : thunder == 1 ? "Orage invoqué." : "Pluie invoquée."), false);
        if (rain == 0) Notices.toast(pl, "☀", "toast.harbor.world.sun", Notices.TEAL);
        else if (thunder == 1) Notices.toast(pl, "⛈", "toast.harbor.world.thunder", Notices.TEAL);
        else Notices.toast(pl, "☁", "toast.harbor.world.rain", Notices.TEAL);
        return 1;
    }

    private static int pTime(ServerPlayerEntity pl, Long ticks) {
        if (pl == null) return 0;
        if (ticks == null) {
            PTIME.remove(pl.getUuid());
            pl.networkHandler.sendPacket(new WorldTimeUpdateS2CPacket(
                    pl.getServerWorld().getTime(), pl.getServerWorld().getTimeOfDay(), true));
            pl.sendMessage(msg("🕗", "Heure perso réinitialisée (suit le monde)."), false);
            return 1;
        }
        PTIME.put(pl.getUuid(), ticks);
        pl.networkHandler.sendPacket(new WorldTimeUpdateS2CPacket(pl.getServerWorld().getTime(), ticks, false));
        pl.sendMessage(msg("🕗", "Ton ciel affiche désormais " + ticks + " (perso)."), false);
        return 1;
    }

    private static int pWeather(ServerPlayerEntity pl, int mode) {
        if (pl == null) return 0;
        if (mode < 0) {
            PWEATHER.remove(pl.getUuid());
            pl.sendMessage(msg("☁", "Météo perso réinitialisée (suit le monde)."), false);
            return 1;
        }
        PWEATHER.put(pl.getUuid(), mode);
        pl.networkHandler.sendPacket(new GameStateChangeS2CPacket(
                mode == 1 ? GameStateChangeS2CPacket.RAIN_STARTED : GameStateChangeS2CPacket.RAIN_STOPPED, 0f));
        pl.sendMessage(msg("☁", mode == 1 ? "Pluie perso activée." : "Ciel perso dégagé."), false);
        return 1;
    }

    private static Text msg(String icon, String s) {
        return Text.literal(icon + " ").setStyle(Chat.style(0x54C8E6))
                .append(Text.literal(s).setStyle(Chat.style(0xE8F5EC)));
    }
}
