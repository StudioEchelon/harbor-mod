package gg.echelon.harbor.game;

import gg.echelon.harbor.network.TabListPayload;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.List;

/**
 * SYNC DE LA LISTE DES JOUEURS (touche Tab) — rang + tag de clan + TPS.
 * Ces données n'existent pas côté client : on les pousse via
 * {@link TabListPayload}. Émission par SIGNATURE : le paquet ne part que si
 * la composition (joueurs / rangs / clans) a changé, sinon au plus toutes
 * les 5 s pour rafraîchir le TPS. Coût : ~30 o par joueur, 0,2 paquet/s.
 */
public final class TabList {

    private static long lastSig = Long.MIN_VALUE;
    private static long lastSendTick = Long.MIN_VALUE;

    // moyenne glissante du temps de tick (ms) → TPS
    private static long lastNanos = 0;
    private static double mspt = 50.0;

    private TabList() {}

    public static void init() {
        PayloadTypeRegistry.playS2C().register(TabListPayload.ID, TabListPayload.CODEC);

        // un nouvel arrivant : on force le prochain envoi (et il le reçoit)
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> lastSig = Long.MIN_VALUE);
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> lastSig = Long.MIN_VALUE);

        ServerTickEvents.END_SERVER_TICK.register(TabList::tick);
    }

    private static void tick(MinecraftServer srv) {
        long now = System.nanoTime();
        if (lastNanos != 0) {
            double dt = (now - lastNanos) / 1_000_000.0;
            if (dt < 2000) mspt += (dt - mspt) * 0.05;    // EMA ~20 ticks
        }
        lastNanos = now;

        long time = srv.getOverworld().getTime();
        if (time % 20 != 0) return;                       // au plus 1 évaluation/s

        List<TabListPayload.Entry> entries = build(srv);
        long sig = signature(entries);
        if (sig == lastSig && time - lastSendTick < 100) return;   // rien de neuf, TPS < 5 s
        lastSig = sig;
        lastSendTick = time;

        double tps = Math.min(20.0, 1000.0 / Math.max(0.001, mspt));
        byte tps10 = (byte) MathHelper.clamp((int) Math.round(tps * 10), 0, 200);

        TabListPayload payload = new TabListPayload(tps10, entries);
        for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
            ServerPlayNetworking.send(pl, payload);
        }
    }

    private static List<TabListPayload.Entry> build(MinecraftServer srv) {
        var list = srv.getPlayerManager().getPlayerList();
        List<TabListPayload.Entry> out = new ArrayList<>(list.size());
        for (ServerPlayerEntity pl : list) {
            Clans.Clan c = Clans.of(pl.getUuid());
            out.add(new TabListPayload.Entry(pl.getUuid(),
                    (byte) Ranks.rankIdx(pl.getUuid()),
                    c != null ? c.tag() : ""));
        }
        return out;
    }

    private static long signature(List<TabListPayload.Entry> entries) {
        long h = 1125899906842597L;
        for (TabListPayload.Entry e : entries) {
            h = h * 31 + e.id().hashCode();
            h = h * 31 + e.rank();
            h = h * 31 + e.clan().hashCode();
        }
        return h;
    }
}
