package gg.echelon.harbor.game;

import gg.echelon.harbor.network.LeaderboardsDataPayload;
import gg.echelon.harbor.network.LeaderboardsDataPayload.Board;
import gg.echelon.harbor.network.LeaderboardsDataPayload.Row;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.network.ServerPlayerEntity;

import java.util.ArrayList;
import java.util.List;

import static net.minecraft.server.command.CommandManager.literal;

/**
 * CLASSEMENTS — l'agrégateur de la PHASE 5. {@code /classements} (et son alias
 * {@code /classement}) réunit les tableaux déjà tenus par le mod, désormais
 * menés par la PROGRESSION ({@link Progression} — score composite « des plus
 * avancés »), puis richesse ({@link CoinZ}→{@link Gold}), prestige
 * ({@link Prestige}), minerai de prestige ({@link Echelonium}), donjons
 * ({@link DungeonStats}) et réputation ({@link Reputation}). Zéro nouvelle
 * donnée ici : on ne fait que lire et présenter (top 3 par tableau).
 *
 * <p>GUI-fication : le classement s'affiche dans un écran DA Harbor en LECTURE
 * SEULE (aucune action). Le serveur formate les valeurs (avec symbole) et pousse
 * un {@link LeaderboardsDataPayload} ; l'ordre des tableaux est fixe et leurs
 * titres sont connus côté client (clés {@code harbor.board.*}). Le tableau
 * progression porte en plus un {@code detail} par ligne (décomposition du
 * score, tooltip client) et le rang « TOI » du joueur pour l'épinglage.</p>
 */
public final class Leaderboards {

    private static final int TOP = 3;

    private Leaderboards() {}

    public static void init() {
        PayloadTypeRegistry.playS2C().register(LeaderboardsDataPayload.ID, LeaderboardsDataPayload.CODEC);

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> {
            dispatcher.register(literal("classements")
                    .executes(ctx -> { open(ctx.getSource().getPlayer()); return 1; }));
            // alias singulier : « le classement » = la progression, en tête d'écran.
            dispatcher.register(literal("classement")
                    .executes(ctx -> { open(ctx.getSource().getPlayer()); return 1; }));
        });
    }

    /** pousse l'état des 6 tableaux à l'écran (ordre fixe = ordre des titres client). */
    private static void open(ServerPlayerEntity pl) {
        if (pl == null) return;
        Progression.refresh(pl);                              // son score est frais à l'ouverture
        List<Board> boards = new ArrayList<>(6);
        boards.add(progressBoard());                          // PROGRESSION (les plus avancés)
        boards.add(coinBoard());                              // richesse (CoinZ)
        boards.add(board(Prestige.topList(TOP), "★"));
        boards.add(board(Echelonium.topList(TOP), "✦"));
        boards.add(board(DungeonStats.topList(TOP), "☠"));
        boards.add(board(Reputation.topList(TOP), "⚑"));
        int myRank = Progression.rank(pl.getUuid());
        String myValue = myRank == 0 ? "" : fmtScore(Progression.score(pl.getUuid()));
        ServerPlayNetworking.send(pl, new LeaderboardsDataPayload(
                boards, myRank, myValue, Progression.detail(pl.getUuid())));
    }

    /** progression : Progression.topList → {uuid, name, score, détail}. */
    private static Board progressBoard() {
        List<Row> rows = new ArrayList<>();
        for (Object[] r : Progression.topList(TOP)) {
            rows.add(new Row(String.valueOf(r[1]),
                    fmtScore(((Number) r[2]).intValue()), String.valueOf(r[3])));
        }
        return new Board(rows);
    }

    /** richesse : Gold.top → {uuid, name, long}. */
    private static Board coinBoard() {
        List<Row> rows = new ArrayList<>();
        for (Object[] r : Gold.top(TOP)) {
            rows.add(new Row(String.valueOf(r[1]), Gold.format(((Number) r[2]).longValue()) + " ⛃", ""));
        }
        return new Board(rows);
    }

    /** tableau générique : topList → {name, value} + suffixe symbole. */
    private static Board board(List<Object[]> src, String suffix) {
        List<Row> rows = new ArrayList<>();
        for (Object[] r : src) rows.add(new Row(String.valueOf(r[0]), r[1] + " " + suffix, ""));
        return new Board(rows);
    }

    private static String fmtScore(int sc) { return Gold.format(sc) + " pts"; }
}
