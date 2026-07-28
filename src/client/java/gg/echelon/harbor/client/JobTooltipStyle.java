package gg.echelon.harbor.client;

import gg.echelon.harbor.game.Jobs;
import gg.echelon.harbor.item.JobGatedItem;
import gg.echelon.harbor.network.JobsDataPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.item.ItemStack;
import net.minecraft.util.Identifier;

/**
 * IDENTITÉ VISUELLE DE MÉTIER DANS LE TOOLTIP.
 *
 * <p>{@link JobsUi} porte déjà les accents des écrans SOMBRES (couleurs
 * pâles). Le tooltip, lui, est une carte CRÈME (#F2E3C8) : ces pâles y sont
 * illisibles. On garde donc ici une seconde palette, assombrie, dont chaque
 * teinte tient un contraste ≥ 5:1 sur le crème — plus une icône 16×16 par
 * métier (pioche / hache / arc / hameçon / faucille).</p>
 *
 * <p>Le NIVEAU du joueur n'est pas répliqué en continu : on se contente de
 * mémoriser ce que les paquets existants disent déjà — {@code JobsDataPayload}
 * (ouverture de /metiers) et {@code JobXpPayload} (chaque gain d'XP). Tant que
 * rien n'est arrivé, le niveau vaut -1 et le tooltip affiche le prérequis sans
 * comparatif : jamais d'information fausse. Aucun paquet neuf.</p>
 */
public final class JobTooltipStyle {

    /** accents assombris pour encre sur crème (contraste vérifié ≥ 5:1). */
    public static final int[] ARGB = {
            0xFF445466,   // mineur      — gris-acier          6,1:1
            0xFF2A5F2E,   // bûcheron    — vert forêt          6,0:1
            0xFF8E3323,   // chasseur    — rouge sang          6,3:1
            0xFF1F4E79,   // pêcheur     — bleu marine         6,8:1
            0xFF6F5310};  // agriculteur — or-blé foncé        5,7:1

    public static final String[] NAME = {
            "Mineur", "Bûcheron", "Chasseur", "Pêcheur", "Agriculteur" };

    private static final Identifier[] ICON = {
            tex("job_mineur"), tex("job_bucheron"), tex("job_chasseur"),
            tex("job_pecheur"), tex("job_agriculteur") };

    private static Identifier tex(String n) {
        return Identifier.of("harbor", "textures/gui/jobs/" + n + ".png");
    }

    /** niveaux connus du joueur local, -1 = inconnu. */
    private static final int[] LEVELS = { -1, -1, -1, -1, -1 };

    static {
        // les niveaux mémorisés appartiennent à UNE session : on les jette à la
        // déconnexion, sinon on afficherait « débloqué » sur un autre serveur.
        ClientPlayConnectionEvents.DISCONNECT.register((h, c) -> reset());
    }

    private JobTooltipStyle() {}

    private static void reset() {
        java.util.Arrays.fill(LEVELS, -1);
    }

    /** appelé à la réception du payload de /metiers (5 niveaux d'un coup). */
    public static void apply(JobsDataPayload p) {
        if (p == null || p.level() == null) return;
        for (int i = 0; i < LEVELS.length && i < p.level().length; i++) LEVELS[i] = p.level()[i];
    }

    /** appelé à chaque gain d'XP (le payload porte déjà le niveau atteint). */
    public static void note(int job, int level) {
        if (job >= 0 && job < LEVELS.length) LEVELS[job] = level;
    }

    /** niveau connu du joueur pour ce métier, ou -1 si on ne sait pas encore. */
    public static int playerLevel(int job) {
        return job >= 0 && job < LEVELS.length ? LEVELS[job] : -1;
    }

    // ── lecture de l'item ─────────────────────────────────────────────

    /** ordinal du métier qui gate cet item, ou -1 si l'item n'est pas gaté. */
    public static int jobOf(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return -1;
        if (!(stack.getItem() instanceof JobGatedItem g)) return -1;
        Jobs.Job j = g.job();
        return j == null ? -1 : j.ordinal();
    }

    /** niveau requis par cet item (0 si non gaté). */
    public static int reqLevel(ItemStack stack) {
        return stack != null && stack.getItem() instanceof JobGatedItem g ? g.reqLevel() : 0;
    }

    public static int color(int job) { return ARGB[Math.floorMod(job, ARGB.length)]; }

    public static String name(int job) { return NAME[Math.floorMod(job, NAME.length)]; }

    public static Identifier icon(int job) { return ICON[Math.floorMod(job, ICON.length)]; }
}
