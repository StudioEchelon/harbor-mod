package gg.echelon.harbor.game.perms;

import java.util.List;

/**
 * CATALOGUE des nœuds de permission Harbor, groupés par CATÉGORIE pour l'UI
 * (cases à cocher). Source de vérité partagée serveur ↔ client : l'écran
 * /perms lit ces catégories, le serveur y mappe les grades par défaut. Ajouter
 * une commande gatée = ajouter une ligne ici.
 */
public final class PermNodes {

    public record Node(String id, String label) {}
    public record Category(String title, List<Node> nodes) {}

    private PermNodes() {}

    // ── nœuds « modération » (anciennement op niveau 2) ────────────────
    public static final String HEAL = "harbor.command.heal";
    public static final String FEED = "harbor.command.feed";
    public static final String GOD = "harbor.command.god";
    public static final String FLY = "harbor.command.fly";
    public static final String GAMEMODE = "harbor.command.gamemode";
    public static final String INVSEE = "harbor.command.invsee";
    public static final String ANNONCE = "harbor.command.annonce";
    public static final String GEL = "harbor.command.gel";
    public static final String DISCRET = "harbor.command.discret";

    // ── SANCTIONS (grand système de modération : /staff) ───────────────
    public static final String MOD_MUTE = "harbor.mod.mute";
    public static final String MOD_KICK = "harbor.mod.kick";
    public static final String MOD_BAN = "harbor.mod.ban";
    public static final String MOD_FREEZE = "harbor.mod.freeze";
    public static final String MOD_CLEARCHAT = "harbor.mod.clearchat";
    public static final String MOD_WARN = "harbor.mod.warn";
    public static final String MOD_STAFF = "harbor.mod.staff";        // ouvre le panneau /staff + reçoit les alertes
    public static final String MOD_REPORTS = "harbor.mod.reports";    // consulte la file des signalements
    public static final String TP = "harbor.command.tp";
    public static final String SPEED = "harbor.command.speed";

    // items
    public static final String GIVE = "harbor.command.give";
    public static final String MORE = "harbor.command.more";
    public static final String REPAIR = "harbor.command.repair";
    public static final String ENCHANT = "harbor.command.enchant";

    // monde & météo
    public static final String WORLD = "harbor.command.world";     // day/night/time/sun/weather
    public static final String METEO = "harbor.command.meteo";     // événement météo

    // événements
    public static final String OCEANEVENT = "harbor.command.oceanevent";
    public static final String SEAEVENT = "harbor.command.seaevent";
    public static final String WORLDEVENT = "harbor.command.worldevent";   // événements de monde (Phase 4)
    public static final String CLANEVENT = "harbor.command.clanevent";
    public static final String NIGHT = "harbor.command.night";
    public static final String VOTEADMIN = "harbor.command.voteadmin";

    // structure / admin
    public static final String WARP_MANAGE = "harbor.warp.manage";
    public static final String PORTAL = "harbor.command.portal";
    public static final String KIT_BYPASS = "harbor.kit.bypass";
    public static final String KIT_MANAGE = "harbor.kit.manage";
    public static final String PERMS_MANAGE = "harbor.perms.manage";
    public static final String COINZ_ADMIN = "harbor.coinz.admin";
    public static final String GOLD_ADMIN = "harbor.gold.admin";

    // ── LUCKY BLOCK NITRO ──────────────────────────────────────────────
    /** octroie des lucky blocks Nitro : {@code /nitro give <joueur> [n]}.
     *  C'est le nœud que porte le compte console/RCON du bot Discord. */
    public static final String NITRO_ADMIN = "harbor.nitro.admin";
    /** porté par le grade « booster » : donne droit à l'octroi périodique
     *  automatique (cf. {@code HarborNitro.BOOSTER_PERIOD_TICKS}). */
    public static final String NITRO_BOOSTER = "harbor.nitro.booster";

    // confort : contourne le gating par grade des commandes de confort (/back, /near, /top, /hat)
    public static final String COMFORT_BYPASS = "harbor.command.comfort";

    // outil de build (WorldEdit staff)
    public static final String BUILD_USE = "harbor.build.use";
    public static final String BUILD_ADMIN = "harbor.build.admin";

    // animation d'ambiance : faux joueurs (bots)
    public static final String BOTS_ADMIN = "harbor.bots.admin";

    // wildcard emblématique du staff suprême
    public static final String ALL = "harbor.*";

    public static final List<Category> CATEGORIES = List.of(
            new Category("Modération", List.of(
                    new Node(HEAL, "Soigner /heal"),
                    new Node(FEED, "Nourrir /feed"),
                    new Node(GOD, "Invincibilité /god"),
                    new Node(FLY, "Vol /fly"),
                    new Node(GAMEMODE, "Mode de jeu /gmc /gms…"),
                    new Node(INVSEE, "Voir l'inventaire /invsee"),
                    new Node(ANNONCE, "Annonce /annonce"),
                    new Node(GEL, "Geler /gel"),
                    new Node(DISCRET, "Vanish /discret"),
                    new Node(TP, "Téléporter /tp /tphere"),
                    new Node(SPEED, "Vitesse /speed"))),
            new Category("Sanctions", List.of(
                    new Node(MOD_STAFF, "Panneau staff /staff"),
                    new Node(MOD_MUTE, "Réduire au silence /mute /unmute"),
                    new Node(MOD_KICK, "Expulser /kick"),
                    new Node(MOD_BAN, "Bannir /ban /unban"),
                    new Node(MOD_FREEZE, "Geler /freeze /unfreeze"),
                    new Node(MOD_WARN, "Avertir /warn"),
                    new Node(MOD_CLEARCHAT, "Vider le chat /clearchat"),
                    new Node(MOD_REPORTS, "Voir les signalements"))),
            new Category("Items", List.of(
                    new Node(GIVE, "Donner /give /i"),
                    new Node(MORE, "Empiler /more"),
                    new Node(REPAIR, "Réparer /repair"),
                    new Node(ENCHANT, "Enchanter /enchant"))),
            new Category("Monde & Météo", List.of(
                    new Node(WORLD, "Heure & météo /time /weather /day…"),
                    new Node(METEO, "Événement météo /meteo"))),
            new Category("Événements", List.of(
                    new Node(OCEANEVENT, "Événement océan /ocean"),
                    new Node(SEAEVENT, "Événement de mer /mer"),
                    new Node(WORLDEVENT, "Événement de monde /worldevent"),
                    new Node(CLANEVENT, "Événement de clan /clanevent"),
                    new Node(NIGHT, "Nuit spéciale /nuit"),
                    new Node(VOTEADMIN, "Votes : /votetest (simuler) et /votereset (rouvrir les fenêtres)"))),
            new Category("Structure & Admin", List.of(
                    new Node(WARP_MANAGE, "Gérer les warps /setwarp /delwarp"),
                    new Node(PORTAL, "Portails de donjon /portail"),
                    new Node(KIT_BYPASS, "Kits sans cooldown"),
                    new Node(KIT_MANAGE, "Créer / éditer les kits"),
                    new Node(PERMS_MANAGE, "Gérer les permissions /perm /perms"),
                    new Node(COINZ_ADMIN, "Gérer les CoinZ (premium) /coinz give|take|set"),
                    new Node(GOLD_ADMIN, "Gérer l'Or (jeu) /or give|take|set"),
                    new Node(NITRO_ADMIN, "Donner des Lucky Blocks Nitro /nitro give"),
                    new Node(NITRO_BOOSTER, "Booster : lucky block Nitro périodique"),
                    new Node(COMFORT_BYPASS, "Commandes de confort sans grade (/back /near /top /hat)"),
                    new Node(BOTS_ADMIN, "Gérer les faux joueurs /bots"),
                    new Node(ALL, "★ TOUT (wildcard)"))),
            new Category("Build / WorldEdit", List.of(
                    new Node(BUILD_USE, "Outil de build (baguette, //set, pinceaux…)"),
                    new Node(BUILD_ADMIN, "Build avancé (réservé)"))));

    /** libellé lisible d'un nœud, ou le nœud brut s'il est inconnu. */
    public static String label(String node) {
        for (Category c : CATEGORIES) for (Node n : c.nodes()) if (n.id().equals(node)) return n.label();
        return node;
    }
}
