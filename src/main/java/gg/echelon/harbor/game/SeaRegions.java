package gg.echelon.harbor.game;

import net.minecraft.util.math.MathHelper;

/**
 * RÉGIONS MARINES — champ déterministe (même seed fixe client/serveur, zéro
 * sync) : chaque zone de l'océan a sa couleur d'eau, son STYLE de vagues
 * (amplitude/longueur/vitesse) et son style d'îles. Transitions douces
 * (value-noise bilinéaire, cellules de 384 blocs).
 */
public final class SeaRegions {

    private static final long SEED = 0x9E3779B97F4A7C15L;
    private static final double CELL = 384.0;

    public static final String[] NAMES = {"LAGON", "MER DE JADE", "LES ABYSSES", "MER DE BRUME", "MER DES GLACES"};
    public static final int[] COLORS = {0x2FD6C8, 0x3CB878, 0x1E3C8C, 0x5E7482, 0x8CB8D8};
    /** clés i18n des régions (indexées par regionId), pour les écrans/HUD Phase 2. */
    public static final String[] NAME_KEYS = {
            "harbor.region.lagon", "harbor.region.jade", "harbor.region.abysses",
            "harbor.region.brume", "harbor.region.glaces"};

    // ── ids nommés (Phase 2 : zonage des espèces, contrats, cartes de zone) ──
    public static final int ANYWHERE = -1;
    public static final int LAGON = 0, JADE = 1, ABYSSES = 2, BRUME = 3, GLACES = 4;
    public static final int COUNT = 5;

    /**
     * ORDRE DE PROGRESSION des cartes de zone : on part du LAGON (toujours
     * ouvert) vers les eaux de plus en plus hostiles, LES ABYSSES en dernier.
     * Compléter des contrats d'une zone débloque la carte de la suivante.
     */
    public static final int[] UNLOCK_CHAIN = {LAGON, JADE, BRUME, GLACES, ABYSSES};

    private SeaRegions() {}

    public static String nameKey(int region) {
        return region >= 0 && region < NAME_KEYS.length ? NAME_KEYS[region] : NAME_KEYS[0];
    }

    private static float cellRand(int cx, int cz, int salt) {
        long h = SEED ^ (cx * 341873128712L) ^ (cz * 132897987541L) ^ (salt * 0x27D4EB2FL);
        h = (h ^ (h >>> 33)) * 0xFF51AFD7ED558CCDL;
        h = (h ^ (h >>> 33)) * 0xC4CEB9FE1A85EC53L;
        return ((h >>> 33) & 0xFFFFFF) / (float) 0xFFFFFF;
    }

    /** value-noise lissé 0..1. */
    private static float noise(double x, double z, int salt) {
        double fx = x / CELL, fz = z / CELL;
        int x0 = (int) Math.floor(fx), z0 = (int) Math.floor(fz);
        float tx = (float) (fx - x0), tz = (float) (fz - z0);
        tx = tx * tx * (3 - 2 * tx);
        tz = tz * tz * (3 - 2 * tz);
        float a = cellRand(x0, z0, salt), b = cellRand(x0 + 1, z0, salt);
        float c = cellRand(x0, z0 + 1, salt), d = cellRand(x0 + 1, z0 + 1, salt);
        return MathHelper.lerp(tz, MathHelper.lerp(tx, a, b), MathHelper.lerp(tx, c, d));
    }

    /** amplitude des vagues : 0,55× (lagon d'huile) → 1,65× (abysses). */
    public static float ampMult(double x, double z) {
        return 0.55f + 1.10f * noise(x, z, 1);
    }

    /** longueur d'onde : petites vagues courtes ↔ grandes houles longues. */
    public static float freqMult(double x, double z) {
        return 0.70f + 0.80f * noise(x, z, 2);
    }

    /** vitesse de la houle. */
    public static float speedMult(double x, double z) {
        return 0.70f + 0.70f * noise(x, z, 3);
    }

    /** région nommée à cette position (pour la couleur, les îles, le HUD). */
    public static int regionId(double x, double z) {
        float temp = noise(x, z, 4);
        if (temp < 0.22f) return 4;                       // MER DES GLACES
        if (temp > 0.78f) return 0;                       // LAGON tropical
        float power = noise(x, z, 1);
        if (power > 0.68f) return 2;                      // LES ABYSSES (grosses vagues)
        if (noise(x, z, 5) > 0.62f) return 3;             // MER DE BRUME
        return 1;                                          // MER DE JADE
    }

    public static String name(double x, double z) { return NAMES[regionId(x, z)]; }

    public static int waterColor(double x, double z) { return COLORS[regionId(x, z)]; }
}
