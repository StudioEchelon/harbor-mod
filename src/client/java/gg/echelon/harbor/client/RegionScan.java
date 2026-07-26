package gg.echelon.harbor.client;

import gg.echelon.harbor.game.SeaRegions;

/**
 * ÉCHANTILLONNAGE CLIENT du champ {@link SeaRegions} (déterministe, client =
 * serveur, zéro sync) : trouve la cellule NOMMÉE la plus proche d'une région
 * autour d'une position. Sert la CARTE de zone et le HUD de cap. Pas de
 * worldgen — on lit le même bruit que le serveur.
 */
public final class RegionScan {

    private RegionScan() {}

    /** octants de cap, alignés sur ceux de la carte au trésor. */
    public static final String[] DIRS = {"N", "NE", "E", "SE", "S", "SO", "O", "NO"};

    /**
     * cellule la plus proche de la région {@code region} autour de (px,pz).
     * Renvoie {@code {dx, dz, dist}} (offsets monde) ou {@code null} si rien
     * trouvé dans le rayon balayé.
     */
    public static double[] nearest(int region, double px, double pz) {
        double bestD = Double.MAX_VALUE;
        double bx = 0, bz = 0;
        boolean found = false;
        // balayage en anneaux (pas de 128 blocs, rayon ~4000) : borné, appelé
        // à l'ouverture de la carte / throttlé au HUD, jamais par frame.
        for (int r = 0; r <= 4096; r += 128) {
            int steps = Math.max(8, (int) (2 * Math.PI * r / 128));
            for (int i = 0; i < steps; i++) {
                double a = i / (double) steps * Math.PI * 2;
                double sx = px + Math.cos(a) * r;
                double sz = pz + Math.sin(a) * r;
                if (SeaRegions.regionId(sx, sz) != region) continue;
                double d = r;
                if (d < bestD) { bestD = d; bx = sx; bz = sz; found = true; }
            }
            if (found) break;   // premier anneau touché = le plus proche
        }
        if (!found) return null;
        return new double[]{bx - px, bz - pz, bestD};
    }

    /** octant de cap depuis un offset (dx,dz), 0 = nord. */
    public static String dir(double dx, double dz) {
        double ang = Math.toDegrees(Math.atan2(dx, -dz));
        int oct = ((int) Math.round(((ang % 360) + 360) % 360 / 45)) % 8;
        return DIRS[oct];
    }
}
