package gg.echelon.harbor.client;

import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

/**
 * ÉCRAN DE CHARGEMENT DU MONDE — « ARRIVÉE AU PORT » : le blason Harbor (navire,
 * boussole, drapeau, mot-symbole) fourni par la direction, recadré sur sa
 * moitié haute (le bas de la maquette — barre + « CHARGEMENT... » — n'est
 * JAMAIS blitté : on ne garde que l'emblème fixe). En dessous, notre propre
 * barre de progression et notre propre texte d'état, redessinés au shader
 * {@link HarborShaders#rrect}, animés/branchés sur le statut réel de
 * {@code DownloadingTerrainScreen} (pas de faux pourcentage inventé : cet
 * écran vanilla n'expose aucune métrique fine, juste un temps écoulé).
 *
 * Peint PAR-DESSUS {@code DownloadingTerrainScreen} via
 * {@code DownloadingTerrainScreenMixin} (mixin sur {@code Screen} avec
 * garde {@code instanceof}, car {@code DownloadingTerrainScreen} n'a pas de
 * {@code render} propre à mixer : il hérite tel quel de {@code Screen}).
 */
public final class HarborLoadingArt {

    private static final Identifier TEX_BG =
            Identifier.of("harbor", "textures/gui/loading/background.png");
    /** dimensions natives complètes du PNG livré par la direction. */
    private static final int IMG_W = 2249, IMG_H = 1265;
    /**
     * hauteur (en px source) du crop « emblème seul » : le blason (navire +
     * boussole + drapeau + mot-symbole) se termine vers y=776 dans l'image ;
     * la barre-maquette démarre vers y=830. On coupe à 800 pour garder une
     * marge de sécurité SANS jamais mordre sur la barre/texte de la maquette.
     */
    private static final int EMBLEM_CROP_H = 800;

    /** vert sapin uni du fond, échantillonné dans le PNG (R45 G83 B73). */
    private static final int BG_GREEN = 0xFF2D5349;
    private static final int MINT = 0xFF88F7BB, MINT_DARK = 0xFF4FBE8C, INK = 0xFF12332A;

    /** libellé de repli : le mixin appelant passe toujours {@code status == null},
     *  donc cette branche s'exécute à chaque frame pendant tout le chargement —
     *  construite UNE fois plutôt que réallouée par frame. */
    private static final Text FALLBACK_LABEL = Text.translatable("harbor.ui.loading.status");

    private HarborLoadingArt() {}

    /**
     * @param status  texte d'état vanilla (peut être {@code null}) — republié
     *                tel quel sous la barre, sans jamais fabriquer de %.
     * @param elapsedMs temps écoulé depuis l'ouverture de l'écran (ms), pour
     *                l'unique animation honnête possible ici : un remplissage
     *                asymptotique qui traduit "ça avance" sans chiffre menteur.
     */
    public static void render(DrawContext ctx, TextRenderer tr, int width, int height,
                               Text status, long elapsedMs) {
        // fond plein écran = même vert que le PNG (aucune couture visible au letterboxing)
        ctx.fill(0, 0, width, height, BG_GREEN);

        // ── emblème : letterbox du crop haut du PNG, jamais déformé ──
        int availW = width, availH = (int) (height * 0.62f);
        float scale = Math.min(availW / (float) IMG_W, availH / (float) EMBLEM_CROP_H);
        int dw = (int) (IMG_W * scale), dh = (int) (EMBLEM_CROP_H * scale);
        int dx = (width - dw) / 2, dy = (int) (height * 0.06f);
        ctx.drawTexture(TEX_BG, dx, dy, dw, dh, 0, 0, IMG_W, EMBLEM_CROP_H, IMG_W, IMG_H);

        // ── notre barre, animée, sous l'emblème ──
        int barW = Math.min(dw, (int) (width * 0.62f));
        int barH = 16;
        int bx = width / 2 - barW / 2;
        int by = dy + dh + (int) (height * 0.06f);

        float p = (float) Math.min(0.96, 1 - Math.exp(-elapsedMs / 1900.0));
        HarborShaders.rrect(ctx, bx + 2.4f, by + 2.6f, barW, barH, barH / 2f, 0x50000000);
        HarborShaders.rrect(ctx, bx - 1.5f, by - 1.5f, barW + 3, barH + 3, barH / 2f + 1, INK);
        HarborShaders.rrect(ctx, bx, by, barW, barH, barH / 2f, 0x33FFFFFF, 0, 0, 0.06f);
        if (p > 0.02f) {
            HarborShaders.rrect(ctx, bx + 2, by + 2, (barW - 4) * p, barH - 4, (barH - 4) / 2f,
                    MINT, 0, 0, 0.10f);
        }

        // ── texte d'état : celui de vanilla si dispo, sinon notre libellé ──
        Text label = status != null ? status : FALLBACK_LABEL;
        int lw = tr.getWidth(label);
        ctx.drawText(tr, label, width / 2 - lw / 2, by + barH + 10, MINT_DARK, false);
    }
}
