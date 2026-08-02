package gg.echelon.harbor.client;

import gg.echelon.harbor.game.Achievements;
import gg.echelon.harbor.network.AchievementsDataPayload;

/**
 * Cache client de l'état des succès (128 bits).
 *
 * <p>Le catalogue {@link Achievements#ACH} est statique et présent des deux
 * côtés : le réseau ne transporte que le bitset. On le mémorise ici pour que
 * l'onglet SUCCÈS de {@link QuestTreeScreen} puisse s'afficher sans dépendre
 * de l'écran {@link AchievementScreen}, qui a sa propre DA métal.</p>
 */
public final class ClientAchievements {

    private static long bits0, bits1;
    private static boolean received;

    private ClientAchievements() {}

    public static void set(AchievementsDataPayload p) {
        bits0 = p.bits0();
        bits1 = p.bits1();
        received = true;
    }

    /** true tant qu'aucun payload n'est arrivé : l'onglet affiche « … ». */
    public static boolean ready() { return received; }

    public static boolean has(int id) {
        if (id < 0 || id >= Achievements.TOTAL) return false;
        return id < 64 ? (bits0 & (1L << id)) != 0 : (bits1 & (1L << (id - 64))) != 0;
    }

    public static int done() {
        return Long.bitCount(bits0) + Long.bitCount(bits1);
    }

    public static int done(int branch) {
        int n = 0;
        for (int i = 0; i < Achievements.TOTAL; i++) {
            if (Achievements.ACH[i].branch() == branch && has(i)) n++;
        }
        return n;
    }

    public static int total(int branch) {
        int n = 0;
        for (int i = 0; i < Achievements.TOTAL; i++) {
            if (Achievements.ACH[i].branch() == branch) n++;
        }
        return n;
    }

    /** demande un rafraîchissement au serveur (scan + renvoi du bitset). */
    public static void request() {
        var mc = net.minecraft.client.MinecraftClient.getInstance();
        if (mc.player != null && mc.player.networkHandler != null) {
            mc.player.networkHandler.sendChatCommand("succes");
        }
    }
}
