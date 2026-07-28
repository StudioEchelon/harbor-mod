package gg.echelon.harbor.client.fx;

import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.block.GreenRedstoneBlock;
import net.fabricmc.fabric.api.client.rendering.v1.ColorProviderRegistry;

/**
 * TEINTE DE LA REDSTONE VERTE — le pendant vert du fil rouge vanilla.
 *
 * <h2>Pourquoi aucune texture n'est copiée</h2>
 * Les textures de poussière de redstone de Minecraft sont en <b>niveaux de gris</b> :
 * c'est {@code RedstoneWireBlock.getWireColor(power)} qui les colore à l'exécution,
 * du rouge sombre (éteint) au rouge vif (15). Le modèle du bloc pointe donc vers
 * {@code minecraft:block/redstone_dust_*} et cette classe ne fait que remplacer la
 * rampe rouge par une rampe verte.
 *
 * <p>Conséquence <b>voulue</b> : le fil vert hérite automatiquement du pack de
 * textures du joueur. Celui qui joue en Faithful voit une redstone verte en
 * Faithful, celui qui joue en vanilla la voit en vanilla. Embarquer une copie de
 * PNG aurait figé l'apparence pour tout le monde et juré chez tous ceux qui
 * utilisent un autre pack — sans compter la question de redistribution.
 *
 * <h2>La rampe</h2>
 * Même construction que le vanilla : une base sombre visible quand le fil est
 * éteint, puis une montée en luminosité proportionnelle à la puissance, pour que
 * l'état allumé/éteint se lise d'un coup d'œil sans avoir à compter.
 */
public final class GreenRedstoneColors {

    /** 16 teintes précalculées (0 = éteint, 15 = pleine puissance). */
    private static final int[] RAMP = new int[16];

    static {
        for (int p = 0; p < 16; p++) {
            // f suit la courbe vanilla : progression douce en bas, franche en haut
            float f = p / 15f;
            float g = f * 0.6f + 0.4f;                    // 0.40 → 1.00
            if (p == 0) g = 0.30f;                        // éteint : vert sombre, jamais noir
            int green = (int) (g * 255f);
            int red   = (int) (Math.max(0f, f * f * 0.35f - 0.02f) * 255f);
            int blue  = (int) (Math.max(0f, f * f * 0.45f - 0.05f) * 255f);
            RAMP[p] = (clamp(red) << 16) | (clamp(green) << 8) | clamp(blue);
        }
    }

    private GreenRedstoneColors() {}

    private static int clamp(int v) { return Math.max(0, Math.min(255, v)); }

    /** teinte d'un niveau de puissance donné (utilisable ailleurs : particules, HUD…). */
    public static int colorFor(int power) { return RAMP[Math.max(0, Math.min(15, power))]; }

    public static void init() {
        if (HarborBlocks.GREEN_REDSTONE == null) return;

        // BLOC : la teinte suit la puissance réellement transportée.
        ColorProviderRegistry.BLOCK.register((state, view, pos, idx) -> {
            if (state == null) return RAMP[0];
            return colorFor(state.get(GreenRedstoneBlock.POWER));
        }, HarborBlocks.GREEN_REDSTONE);

        // ITEM : en main et en inventaire il n'y a pas de puissance — on montre
        // le fil « au repos », comme le vanilla montre sa poussière éteinte.
        ColorProviderRegistry.ITEM.register(
                (stack, idx) -> RAMP[0], HarborBlocks.GREEN_REDSTONE_ITEM);
    }
}
