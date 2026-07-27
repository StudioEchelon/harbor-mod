package gg.echelon.harbor.client;

import gg.echelon.harbor.network.AccessoriesDataPayload;

/**
 * Miroir client de l'équipement d'accessoires. Une SEULE information est
 * réellement nécessaire hors de l'écran : le port des LUNETTES DE PLONGÉE, car
 * la dissipation du fog sous-marin est un effet de RENDU, donc strictement
 * client ({@code GogglesFogMixin} le lit à chaque frame).
 *
 * <p>Alimenté par {@link AccessoriesDataPayload}, poussé par le serveur à la
 * connexion et après chaque équipement/retrait.</p>
 */
public final class AccessoriesClientState {

    private AccessoriesClientState() {}

    /** id d'effet des lunettes (miroir de {@code Accessories.Effect.LUNETTES}). */
    private static final String GOGGLES_ID = "lunettes_plongee";

    private static volatile boolean goggles;

    public static void apply(AccessoriesDataPayload p) {
        boolean g = false;
        for (String s : p.equipped()) if (GOGGLES_ID.equals(s)) { g = true; break; }
        goggles = g;
    }

    /** true tant que le joueur porte les lunettes de plongée. */
    public static boolean goggles() { return goggles; }

    /** filet de sécurité : déconnexion / changement de serveur. */
    public static void clear() { goggles = false; }
}
