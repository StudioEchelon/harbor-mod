package gg.echelon.harbor.client;

import net.minecraft.client.gui.DrawContext;

/**
 * Résolution ancre + offset + échelle des HUDs éditables — le pattern le MOINS
 * invasif : chaque HUD garde son code de rendu et son placement historique, on
 * pousse simplement autour une matrice qui envoie le point d'ancrage PAR DÉFAUT
 * du HUD sur le point (ancre choisie + offset), avec l'échelle appliquée autour
 * de ce pivot. Sans édition (ancre = défaut, offset = 0, échelle = 1), la
 * matrice est neutre au pixel près : rien ne bouge.
 */
public final class HudAnchors {

    private HudAnchors() {}

    /** abscisse du point d'ancrage {@code a} (colonne 0/1/2 → gauche/centre/droite). */
    public static float ax(int a, int sw) {
        return switch (a % 3) { case 0 -> 0f; case 1 -> sw / 2f; default -> sw; };
    }

    /** ordonnée du point d'ancrage {@code a} (ligne 0/1/2 → haut/milieu/bas). */
    public static float ay(int a, int sh) {
        return switch (a / 3) { case 0 -> 0f; case 1 -> sh / 2f; default -> sh; };
    }

    /**
     * Pousse la transformation du HUD : translate(pivot) · scale · translate(-pivotDéfaut).
     * TOUJOURS apparier avec {@link #pop}.
     */
    /** pivot borné À L'ÉCRAN : un offset enregistré en 2560px relu en fenêtré
     *  (ou un fichier édité) envoyait le HUD hors écran — visible=true mais
     *  incliquable dans l'éditeur, irrécupérable sans « réinitialiser tout ». */
    private static float clampPX(HudOptions.Hud h, int sw) {
        return Math.max(0f, Math.min(sw, ax(h.anchor, sw) + h.offX));
    }

    private static float clampPY(HudOptions.Hud h, int sh) {
        return Math.max(0f, Math.min(sh, ay(h.anchor, sh) + h.offY));
    }

    public static void push(DrawContext ctx, HudOptions.Hud h) {
        int sw = ctx.getScaledWindowWidth(), sh = ctx.getScaledWindowHeight();
        float px = clampPX(h, sw), py = clampPY(h, sh);
        var m = ctx.getMatrices();
        m.push();
        m.translate(px, py, 0);
        m.scale(h.scale, h.scale, 1f);
        m.translate(-ax(h.defAnchor, sw), -ay(h.defAnchor, sh), 0);
    }

    public static void pop(DrawContext ctx) {
        ctx.getMatrices().pop();
    }

    /**
     * Boîte {@code (x,y,w,h)} exprimée dans le repère PAR DÉFAUT du HUD →
     * boîte en coordonnées écran après la transformation de {@link #push}.
     */
    public static float[] mapBox(HudOptions.Hud h, int sw, int sh,
                                 float x, float y, float w, float h2) {
        float px = clampPX(h, sw), py = clampPY(h, sh);   // même borne que push()
        float p0x = ax(h.defAnchor, sw), p0y = ay(h.defAnchor, sh);
        return new float[]{
                px + h.scale * (x - p0x),
                py + h.scale * (y - p0y),
                w * h.scale,
                h2 * h.scale
        };
    }
}
