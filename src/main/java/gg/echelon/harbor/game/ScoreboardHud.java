package gg.echelon.harbor.game;

import gg.echelon.harbor.network.ScoreboardPayload;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.network.ServerPlayerEntity;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * SCOREBOARD HUD custom (PAS le scoreboard vanilla) — agrège l'état LIVE de
 * chaque joueur et le pousse au client via {@link ScoreboardPayload}.
 *
 * <p>100 % serveur, tick-gaté à 1×/s, et émis UNIQUEMENT sur changement
 * (déduplication par empreinte, cf. {@link #LAST}). Zéro calcul lourd côté
 * client : il ne fait que rendre le panneau. Les données proviennent des
 * vrais systèmes : {@link CoinZ}, {@link Research}, {@link Voyages},
 * {@link Reputation}, {@link SeaRegions} + le nombre de joueurs connectés.</p>
 */
public final class ScoreboardHud {

    /** dernière charge utile envoyée par joueur (déduplication). */
    private static final Map<UUID, ScoreboardPayload> LAST = new HashMap<>();

    private ScoreboardHud() {}

    public static void init() {
        PayloadTypeRegistry.playS2C().register(ScoreboardPayload.ID, ScoreboardPayload.CODEC);

        ServerPlayConnectionEvents.DISCONNECT.register((handler, srv) ->
                LAST.remove(handler.player.getUuid()));

        ServerTickEvents.END_SERVER_TICK.register(srv -> {
            if (srv.getTicks() % 20 != 0) return;   // 1×/s
            int online = srv.getPlayerManager().getPlayerList().size();
            for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
                ScoreboardPayload p = build(pl, online);
                if (!p.equals(LAST.get(pl.getUuid()))) {
                    LAST.put(pl.getUuid(), p);
                    ServerPlayNetworking.send(pl, p);
                }
            }
        });
    }

    private static ScoreboardPayload build(ServerPlayerEntity pl, int online) {
        UUID id = pl.getUuid();

        long coinz = CoinZ.balance(id);
        int pr = Research.pr(id);
        int branch = bestBranch(id);

        int[] voy = Voyages.hudActive(id);
        int voyType = voy == null ? -1 : voy[0];
        int voyProg = voy == null ? 0 : voy[1];
        int voyTarget = voy == null ? 0 : voy[2];
        int voyRegion = voy == null ? -1 : voy[3];

        int repFaction = -1, repTier = 0;
        for (Reputation.Faction f : Reputation.Faction.values()) {
            int t = Reputation.tier(id, f);
            int pts = Reputation.points(id, f);
            if (pts > 0 && (repFaction < 0 || t > repTier)) { repFaction = f.ordinal(); repTier = t; }
        }

        int region = SeaRegions.regionId(pl.getX(), pl.getZ());

        return new ScoreboardPayload(coinz, pr, branch,
                voyType, voyProg, voyTarget, voyRegion,
                repFaction, repTier, online, region);
    }

    /** branche-métier la mieux avancée (plus grand nombre de nœuds débloqués), -1 = aucune. */
    private static int bestBranch(UUID id) {
        int best = -1, bestN = 0;
        for (int b = 0; b < Research.BRANCH_COUNT; b++) {
            int n = Research.unlockedCount(id, b);
            if (n > bestN) { bestN = n; best = b; }
        }
        return best;
    }
}
