package gg.echelon.harbor.client;

import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;

/**
 * Métadonnées CLIENT des 5 métiers (noms affichés, icônes, accents).
 * L'ordre suit {@code gg.echelon.harbor.game.Jobs.Job.ordinal()}.
 * Utilisé par JobToastHud, JobXpHud et JobsScreen — aucune logique de jeu ici.
 */
public final class JobsUi {

    public static final int COUNT = 5;

    public static final String[] NAMES = { "MINEUR", "BÛCHERON", "CHASSEUR", "PÊCHEUR", "AGRICULTEUR" };
    public static final String[] EMOJI = { "⛏", "🪓", "🗡", "🎣", "🌾" };

    /** accent par métier (liseré, jauge, texte fort) — famille DA « timbre ». */
    public static final int[] COLORS = {
            0xFF9AB8D0,   // mineur : gris bleuté pierre
            0xFF7CB35A,   // bûcheron : vert feuillage
            0xFFC96A4A,   // chasseur : terre cuite
            0xFF5AC8E6,   // pêcheur : cyan lagon
            0xFFE6C85A }; // agriculteur : blé doré

    private static ItemStack[] icons;

    /** icônes d'item (lazy : les registres doivent être chargés). */
    public static ItemStack icon(int job) {
        if (icons == null) icons = new ItemStack[] {
                new ItemStack(Items.IRON_PICKAXE), new ItemStack(Items.IRON_AXE),
                new ItemStack(Items.IRON_SWORD), new ItemStack(Items.FISHING_ROD),
                new ItemStack(Items.IRON_HOE) };
        return icons[Math.floorMod(job, COUNT)];
    }

    public static String name(int job) { return NAMES[Math.floorMod(job, COUNT)]; }
    public static int color(int job) { return COLORS[Math.floorMod(job, COUNT)]; }

    private JobsUi() {}
}
