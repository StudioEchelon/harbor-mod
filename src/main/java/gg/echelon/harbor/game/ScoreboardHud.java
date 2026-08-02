package gg.echelon.harbor.game;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.network.packet.s2c.play.ScoreboardDisplayS2CPacket;
import net.minecraft.network.packet.s2c.play.ScoreboardObjectiveUpdateS2CPacket;
import net.minecraft.network.packet.s2c.play.ScoreboardScoreResetS2CPacket;
import net.minecraft.network.packet.s2c.play.ScoreboardScoreUpdateS2CPacket;
import net.minecraft.scoreboard.Scoreboard;
import net.minecraft.scoreboard.ScoreboardCriterion;
import net.minecraft.scoreboard.ScoreboardDisplaySlot;
import net.minecraft.scoreboard.ScoreboardObjective;
import net.minecraft.scoreboard.number.BlankNumberFormat;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.text.TextColor;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.MathHelper;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * SCOREBOARD VANILLA (barre latérale native du client, PLUS de panneau SDF
 * custom) — agrège l'état LIVE de chaque joueur et le pousse en paquets bas
 * niveau {@code Scoreboard*S2C} DIRECTEMENT à sa connexion
 * ({@code pl.networkHandler.sendPacket}), jamais via le {@code Scoreboard}
 * partagé du serveur ({@code MinecraftServer.getScoreboard()}) — ce dernier
 * diffuserait le même contenu à tout le monde. Chaque joueur reçoit ainsi un
 * tableau STRICTEMENT personnel.
 *
 * <p>Technique : un unique objectif "fictif" {@link #OBJECTIVE} (jamais
 * enregistré sur un {@link Scoreboard} réel — {@link #HOST} n'est qu'un
 * conteneur muet exigé par le constructeur de {@link ScoreboardObjective}),
 * en {@link ScoreboardDisplaySlot#SIDEBAR}, avec un format de nombre
 * {@link BlankNumberFormat} pour masquer le score numérique : chaque ligne
 * n'affiche que son texte riche via le champ {@code display} du paquet
 * {@link ScoreboardScoreUpdateS2CPacket} (fonctionnalité 1.20.3+, remplace
 * l'ancien {@code ScoreboardPlayerUpdateS2CPacket}). Les "porteurs de score"
 * sont des noms fictifs invisibles ({@link #ROW}, codes couleur seuls) dont
 * le SCORE ne sert qu'à trier l'affichage (plus haut = plus haut score).</p>
 *
 * <p>100 % serveur, tick-gaté à 1×/s, ré-émis uniquement quand l'état calculé
 * change (déduplication par égalité de {@link State}, cf. {@link #LAST}).
 * Compromis assumé : sur un changement, on RÉENVOIE toutes les lignes actives
 * (pas de diff ligne-à-ligne) — le nombre de lignes variant (voyage/réputation
 * optionnels), un diff fin aurait dû suivre le déplacement de contenu d'un
 * "porteur" à l'autre d'une mise à jour à l'autre ; réenvoyer est simple,
 * correct, et reste rare (1×/s au plus, et seulement si quelque chose a
 * changé). Les données proviennent des vrais systèmes : {@link CoinZ},
 * {@link Research}, {@link Voyages}, {@link Reputation}, {@link SeaRegions} +
 * le nombre de joueurs connectés.</p>
 */
public final class ScoreboardHud {

    private static final String OBJECTIVE_NAME = "harbor_board";
    /**
     * Plafond de lignes. 9 max, jamais plus : au-delà le panneau
     * ({@code HarborSidebar}, zone de texte fixe sous le logo) devient illisible
     * et se met à écraser sa propre carte. Toutes les lignes ne sont pas
     * toujours actives (voyage/réputation/métier/étage sont conditionnelles).
     */
    private static final int MAX_LINES = 9;

    /** identités de "porteur de score" fictives — jamais affichées (le champ display du paquet les remplace). */
    private static final String[] ROW = {"§0", "§1", "§2", "§3", "§4", "§5", "§6", "§7", "§8"};

    /** scoreboard hôte JAMAIS attaché au serveur : sert uniquement à construire {@link #OBJECTIVE}. */
    private static final Scoreboard HOST = new Scoreboard();

    /** objectif fictif unique, réutilisé pour tous les joueurs (immuable après création). */
    private static final ScoreboardObjective OBJECTIVE = new ScoreboardObjective(
            HOST, OBJECTIVE_NAME, ScoreboardCriterion.DUMMY,
            Text.literal("⚓").formatted(Formatting.GOLD, Formatting.BOLD),
            ScoreboardCriterion.RenderType.INTEGER, false, BlankNumberFormat.INSTANCE);

    /** MÊME nom d'objectif, autre habillage : le titre « Tour » remplace l'ancre
     *  pendant une run (un UPDATE_MODE sur le même nom ne change QUE le titre —
     *  aucun objectif n'est réalloué, cf. bug de réallocation déjà corrigé). */
    private static final ScoreboardObjective TOWER_OBJECTIVE = new ScoreboardObjective(
            HOST, OBJECTIVE_NAME, ScoreboardCriterion.DUMMY,
            Text.literal("🗼 LA TOUR").formatted(Formatting.GOLD, Formatting.BOLD),
            ScoreboardCriterion.RenderType.INTEGER, false, BlankNumberFormat.INSTANCE);

    /** dernier état calculé par joueur (déduplication : on ne pousse que sur changement). */
    private static final Map<UUID, State> LAST = new HashMap<>();
    /** joueurs ayant déjà reçu l'objectif + son affichage en sidebar (une fois par connexion). */
    private static final Set<UUID> INIT = new HashSet<>();
    /** joueurs dont la sidebar porte ACTUELLEMENT le titre « Tour » (le paquet
     *  de titre n'est renvoyé qu'au basculement, jamais à chaque mise à jour). */
    private static final Set<UUID> TOWER_TITLE = new HashSet<>();

    private ScoreboardHud() {}

    public static void init() {
        ServerPlayConnectionEvents.DISCONNECT.register((handler, srv) -> {
            UUID id = handler.player.getUuid();
            LAST.remove(id);
            INIT.remove(id);
            TOWER_TITLE.remove(id);
            // pas de paquet de nettoyage : la connexion est déjà fermée, et le
            // client jette de toute façon tout son scoreboard local en quittant.
        });

        Perf.tick("scoreboard", srv -> {
            if (srv.getTicks() % 20 != 0) return;   // 1×/s
            int online = srv.getPlayerManager().getPlayerList().size();
            for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
                State s = build(pl, online);
                if (!s.equals(LAST.get(pl.getUuid()))) {
                    LAST.put(pl.getUuid(), s);
                    push(pl, s);
                }
            }
        });
    }

    /** envoie l'objectif (1re fois seulement) + toutes les lignes actives, PAR JOUEUR uniquement. */
    private static void push(ServerPlayerEntity pl, State s) {
        UUID id = pl.getUuid();
        boolean tower = s.towerFloor() > 0;
        if (INIT.add(id)) {
            pl.networkHandler.sendPacket(new ScoreboardObjectiveUpdateS2CPacket(
                    tower ? TOWER_OBJECTIVE : OBJECTIVE, ScoreboardObjectiveUpdateS2CPacket.ADD_MODE));
            pl.networkHandler.sendPacket(new ScoreboardDisplayS2CPacket(ScoreboardDisplaySlot.SIDEBAR, OBJECTIVE));
            if (tower) TOWER_TITLE.add(id);
        } else if (tower != TOWER_TITLE.contains(id)) {
            // basculement entrée/sortie de Tour : seul le TITRE change (UPDATE
            // sur le même nom d'objectif), les porteurs de score survivent.
            if (tower) TOWER_TITLE.add(id); else TOWER_TITLE.remove(id);
            pl.networkHandler.sendPacket(new ScoreboardObjectiveUpdateS2CPacket(
                    tower ? TOWER_OBJECTIVE : OBJECTIVE, ScoreboardObjectiveUpdateS2CPacket.UPDATE_MODE));
        }

        MutableText[] lines = buildLines(s);
        int n = lines.length;
        for (int i = 0; i < n; i++) {
            pl.networkHandler.sendPacket(new ScoreboardScoreUpdateS2CPacket(
                    ROW[i], OBJECTIVE_NAME, n - i, Optional.of(lines[i]), Optional.empty()));
        }
        for (int i = n; i < MAX_LINES; i++) {
            pl.networkHandler.sendPacket(new ScoreboardScoreResetS2CPacket(ROW[i], OBJECTIVE_NAME));
        }
    }

    // ══ CALCUL DE L'ÉTAT (logique inchangée) ═══════════════════════════════

    /** état LIVE agrégé d'un joueur — identique aux données de l'ancien
     *  ScoreboardPayload, plus le mode TOUR ({@code towerFloor > 0} = en run :
     *  la sidebar bascule sur l'habillage Tour). */
    private record State(long gold, long coinz, int pr, int branch,
                         int voyType, int voyProg, int voyTarget,
                         int repFaction, int repTier,
                         int online, int region,
                         int job, int jobLevel, int drifts, int streak,
                         int towerFloor, int towerLeft, int towerWave,
                         int towerPhase, long towerGold, int towerBest) {}

    private static State build(ServerPlayerEntity pl, int online) {
        UUID id = pl.getUuid();

        // MODE TOUR : pendant une run, la sidebar ne parle QUE de la Tour — on
        // fige le reste de l'état à zéro pour que la déduplication ne renvoie
        // pas tout le tableau quand une donnée hors-Tour bouge en arrière-plan.
        int[] tw = CombatTower.hudState(id);
        if (tw != null) {
            return new State(0, 0, 0, -1, -1, 0, 0, -1, 0, online, 0, -1, 0, 0, 0,
                    tw[0], tw[1], tw[2], tw[3], CombatTower.hudGold(id), CombatTower.bestFloor(id));
        }

        long gold = Gold.balance(id);
        long coinz = CoinZ.balance(id);
        int pr = Research.pr(id);
        int branch = bestBranch(id);

        int[] voy = Voyages.hudActive(id);
        int voyType = voy == null ? -1 : voy[0];
        int voyProg = voy == null ? 0 : voy[1];
        int voyTarget = voy == null ? 0 : voy[2];

        int repFaction = -1, repTier = 0;
        for (Reputation.Faction f : Reputation.Faction.values()) {
            int t = Reputation.tier(id, f);
            int pts = Reputation.points(id, f);
            if (pts > 0 && (repFaction < 0 || t > repTier)) { repFaction = f.ordinal(); repTier = t; }
        }

        int region = SeaRegions.regionId(pl.getX(), pl.getZ());

        // MÉTIER PRINCIPAL : le plus haut niveau (à égalité, le premier de l'enum).
        int job = -1, jobLevel = 0;
        for (Jobs.Job j : Jobs.Job.values()) {
            int lv = Jobs.level(id, j);
            if (lv > jobLevel) { jobLevel = lv; job = j.ordinal(); }
        }

        return new State(gold, coinz, pr, branch, voyType, voyProg, voyTarget, repFaction, repTier,
                online, region, job, jobLevel, DriftStats.collected(id), Logbook.streak(id),
                0, 0, 0, 0, 0, 0);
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

    // ══ MISE EN FORME DES LIGNES (texte riche, couleurs vanilla pures) ═════

    private static MutableText[] buildLines(State s) {
        if (s.towerFloor() > 0) return buildTowerLines(s);
        MutableText[] out = new MutableText[MAX_LINES];
        int n = 0;

        // deux monnaies, deux lignes, deux couleurs : Or (jaune) / CoinZ (lilas)
        out[n++] = line("harbor.hud.board.gold",
                Text.literal(fmtAmount(Gold.SYMBOL, s.gold())).formatted(Formatting.YELLOW));
        out[n++] = line("harbor.hud.board.coinz",
                Text.literal(fmtAmount(CoinZ.SYMBOL, s.coinz())).formatted(Formatting.LIGHT_PURPLE));

        MutableText research = Text.literal(String.valueOf(s.pr())).formatted(Formatting.AQUA);
        if (s.branch() >= 0 && s.branch() < Research.BRANCH_META.length) {
            research.append(Text.literal("  ").formatted(Formatting.AQUA))
                    .append(Text.translatable("harbor.research.branch." + Research.BRANCH_META[s.branch()].id())
                            .formatted(Formatting.AQUA));
        }
        out[n++] = line("harbor.hud.board.research", research);

        // ── LIGNES OPTIONNELLES ────────────────────────────────────────────
        // Elles sont toutes gardées par `n < OPT_CAP` : les DEUX dernières
        // lignes (zone + joueurs en ligne) sont inconditionnelles, il faut donc
        // leur réserver leur place, sinon on déborde de `out` et le panneau
        // dépasse la zone de texte de scoreboard.png.
        final int OPT_CAP = MAX_LINES - 2;

        if (n < OPT_CAP && s.voyType() >= 0 && s.voyType() < Voyages.Type.values().length) {
            MutableText voyage = Text.translatable("harbor.voyage.type."
                    + Voyages.Type.values()[s.voyType()].name().toLowerCase()).formatted(Formatting.GOLD);
            if (s.voyTarget() > 1) {
                voyage.append(Text.literal("  " + s.voyProg() + "/" + s.voyTarget()).formatted(Formatting.GOLD));
            }
            out[n++] = line("harbor.hud.board.voyage", voyage);
        }

        if (n < OPT_CAP && s.repFaction() >= 0 && s.repFaction() < Reputation.Faction.values().length) {
            Reputation.Faction f = Reputation.Faction.values()[s.repFaction()];
            MutableText rep = Text.translatable(Reputation.nameKey(f)).formatted(Formatting.LIGHT_PURPLE)
                    .append(Text.literal("  ").formatted(Formatting.LIGHT_PURPLE))
                    .append(Text.translatable(Reputation.tierKey(s.repTier())).formatted(Formatting.LIGHT_PURPLE));
            out[n++] = line("harbor.hud.board.reputation", rep);
        }

        // MÉTIER PRINCIPAL + NIVEAU — masqué tant que le joueur n'a aucun niveau
        // (afficher « Métier: — » sur un débutant ne dit rien à personne).
        if (n < OPT_CAP && s.job() >= 0 && s.job() < Jobs.Job.values().length) {
            out[n++] = line("harbor.hud.board.job",
                    Text.literal(Jobs.displayName(Jobs.Job.values()[s.job()]) + "  " + s.jobLevel())
                            .formatted(Formatting.GOLD));
        }

        // DÉBRIS RAMASSÉS depuis la connexion — la boucle de jeu du mod, chiffrée
        if (n < OPT_CAP && s.drifts() > 0) {
            out[n++] = line("harbor.hud.board.drifts",
                    Text.literal(String.valueOf(s.drifts())).formatted(Formatting.AQUA));
        }

        // SÉRIE DE CONNEXION (Logbook) — n'apparaît qu'à partir de 2 jours
        if (n < OPT_CAP && s.streak() > 1) {
            out[n++] = line("harbor.hud.board.streak",
                    Text.literal("×" + s.streak()).formatted(Formatting.LIGHT_PURPLE));
        }

        int region = MathHelper.clamp(s.region(), 0, SeaRegions.COUNT - 1);
        MutableText zone = Text.translatable(SeaRegions.nameKey(region))
                .styled(st -> st.withColor(TextColor.fromRgb(SeaRegions.COLORS[region] & 0x00FFFFFF)));
        out[n++] = line("harbor.hud.board.zone", zone);

        out[n++] = line("harbor.hud.board.online",
                Text.literal(String.valueOf(s.online())).formatted(Formatting.GREEN));

        return n == MAX_LINES ? out : java.util.Arrays.copyOf(out, n);
    }

    /** HABILLAGE TOUR — la sidebar aux couleurs de la run : étage courant
     *  (gardien signalé), kills/objectif de la vague, butin EN JEU (pas encore
     *  crédité !), record perso. Même mécanique de lignes que le mode normal. */
    private static MutableText[] buildTowerLines(State s) {
        MutableText[] out = new MutableText[5];
        boolean bossFloor = s.towerFloor() % 10 == 0;

        out[0] = line("harbor.hud.board.tower.floor",
                Text.literal(s.towerFloor() + (bossFloor ? " ☠" : ""))
                        .formatted(bossFloor ? Formatting.RED : Formatting.GOLD));

        if (s.towerPhase() == 2) {
            out[1] = line("harbor.hud.board.tower.foes",
                    Text.literal("✔").formatted(Formatting.GREEN));
        } else {
            int killed = Math.max(0, s.towerWave() - s.towerLeft());
            out[1] = line("harbor.hud.board.tower.foes",
                    Text.literal(killed + "/" + s.towerWave()).formatted(Formatting.RED));
        }

        out[2] = line("harbor.hud.board.tower.loot",
                Text.literal(fmtAmount(Gold.SYMBOL, s.towerGold())).formatted(Formatting.YELLOW));
        out[3] = line("harbor.hud.board.tower.best",
                Text.literal(String.valueOf(s.towerBest())).formatted(Formatting.AQUA));
        out[4] = line("harbor.hud.board.online",
                Text.literal(String.valueOf(s.online())).formatted(Formatting.GREEN));
        return out;
    }

    /** "Label: valeur" — label en gris, séparateur discret, valeur déjà colorée. */
    private static MutableText line(String labelKey, Text value) {
        return Text.translatable(labelKey).formatted(Formatting.GRAY)
                .append(Text.literal(": ").formatted(Formatting.DARK_GRAY))
                .append(value);
    }

    /** solde : symbole de la monnaie + nombre groupé par milliers. */
    private static String fmtAmount(String symbol, long n) {
        StringBuilder sb = new StringBuilder(Long.toString(Math.abs(n)));
        for (int i = sb.length() - 3; i > 0; i -= 3) sb.insert(i, ' ');
        return symbol + " " + (n < 0 ? "-" : "") + sb;
    }
}
