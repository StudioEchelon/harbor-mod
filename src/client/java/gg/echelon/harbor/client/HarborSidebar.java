package gg.echelon.harbor.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.scoreboard.Scoreboard;
import net.minecraft.scoreboard.ScoreboardEntry;
import net.minecraft.scoreboard.ScoreboardObjective;
import net.minecraft.scoreboard.Team;
import net.minecraft.scoreboard.number.NumberFormat;
import net.minecraft.scoreboard.number.StyledNumberFormat;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import com.mojang.blaze3d.systems.RenderSystem;

import java.util.Comparator;

/**
 * SIDEBAR — habillage {@code scoreboard.png} dessiné par la direction :
 * logo graffiti « RAFT » en tête (ZONE INTERDITE au texte — c'est le logo),
 * grande carte grise en dessous où vivent titre et lignes. Les DONNÉES
 * restent le vrai scoreboard vanilla (objectif sidebar, équipes, formats de
 * nombre) : n'importe quel plugin/serveur qui pose une sidebar passe par ici.
 * Branché par {@code ScoreboardSidebarMixin} qui annule le rendu vanilla.
 */
public final class HarborSidebar {

    private static final Identifier TEX = Identifier.of("harbor", "textures/gui/harbor/scoreboard.png");

    // ── mesures pixel de scoreboard.png (1323×1754) ──
    private static final int IMG_W = 1323, IMG_H = 1754;
    /** carte grise : bords mesurés. */
    private static final float CARD_L = 128, CARD_R = 1200, CARD_B = 1632;
    /** le logo plonge sur la carte jusqu'à y≈577 → le texte commence dessous. */
    private static final float TEXT_TOP = 600;
    /** marge intérieure (pixels source) de part et d'autre du texte. */
    private static final float INSET = 56;

    private static final int TITLE = 0xFF3D2A1C;      // titre brun foncé sur gris
    private static final int ACCENT = 0xB33D2A1C;     // filet sous le titre
    private static final int NAME = 0xFF262A2E;       // texte de ligne (presque noir)
    private static final int SCORE = 0xFF7A4A22;      // score à droite (brun chaud)
    /**
     * 9 lignes maximum. La zone de texte de {@code scoreboard.png} est FIXE
     * (sous le logo, au-dessus du bas de carte) : au-delà de 9 lignes, l'échelle
     * calculée dans {@link #draw} rétrécit tout le panneau pour faire tenir le
     * texte, et la sidebar devient minuscule. Le producteur côté serveur
     * ({@code ScoreboardHud}) respecte le même plafond.
     */
    private static final int MAX_ROWS = 9;
    private static final int ROW_H = 10;
    /**
     * Période de reconstruction du texte (ms). Le contenu vient du serveur à
     * 1 Hz au plus : le relire à chaque frame ne fait qu'allouer une collection
     * d'entrées, un stream, un tri et deux tableaux de {@link Text} pour un
     * résultat identique. On rebâtit 5×/s, les autres frames DESSINENT le cache
     * — zéro allocation.
     */
    private static final long REBUILD_MS = 200;
    /** panneau semi-transparent (le PNG source est opaque) : le monde reste visible en filigrane. */
    private static final float PANEL_ALPHA = 0.78f;

    /** ordre vanilla : score décroissant, puis owner (stabilité d'affichage). */
    private static final Comparator<ScoreboardEntry> ORDER =
            Comparator.comparing(ScoreboardEntry::value).reversed()
                    .thenComparing(ScoreboardEntry::owner, String.CASE_INSENSITIVE_ORDER);

    private HarborSidebar() {}

    /** boîte écran {x,y,w,h} du dernier rendu (réel ou aperçu) — lue par l'éditeur de HUD. */
    public static final float[] LAST_BOX = new float[4];

    // ── CACHE DE LIGNES (règle « zéro allocation par frame ») ──
    private static Text cachedTitle = Text.empty();
    private static Text[] cachedNames = new Text[0];
    private static Text[] cachedScores = new Text[0];
    private static ScoreboardObjective cachedFor;
    private static long lastBuildMs;

    public static void render(DrawContext ctx, ScoreboardObjective objective) {
        if (!HudOptions.sidebar.visible) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        TextRenderer tr = mc.textRenderer;

        long now = System.currentTimeMillis();
        // objectif changé = nouveau tableau : on rebâtit tout de suite, sinon
        // au plus 5×/s. Entre deux, on redessine le cache tel quel.
        if (objective != cachedFor || now - lastBuildMs >= REBUILD_MS) {
            rebuild(objective);
            cachedFor = objective;
            lastBuildMs = now;
        }
        draw(ctx, tr, cachedTitle, cachedNames, cachedScores);
    }

    /** relit le scoreboard vanilla et remplit le cache (appelé ~5×/s, pas par frame). */
    private static void rebuild(ScoreboardObjective objective) {
        Scoreboard scoreboard = objective.getScoreboard();
        NumberFormat fmt = objective.getNumberFormatOr(StyledNumberFormat.RED);

        ScoreboardEntry[] entries = scoreboard.getScoreboardEntries(objective).stream()
                .filter(e -> !e.hidden())
                .sorted(ORDER)
                .limit(MAX_ROWS)
                .toArray(ScoreboardEntry[]::new);

        cachedTitle = objective.getDisplayName();
        // les tableaux ne sont réalloués QUE si le nombre de lignes bouge
        if (cachedNames.length != entries.length) {
            cachedNames = new Text[entries.length];
            cachedScores = new Text[entries.length];
        }
        for (int i = 0; i < entries.length; i++) {
            ScoreboardEntry e = entries[i];
            Team team = scoreboard.getScoreHolderTeam(e.owner());
            cachedNames[i] = Team.decorateName(team, e.name());
            cachedScores[i] = e.formatted(fmt);
        }
    }

    // aperçu de l'éditeur : lignes factices bâties UNE fois (elles ne changent
    // jamais) — l'éditeur redessine à chaque frame, il ne doit rien allouer.
    private static Text previewTitle;
    private static Text[] previewNames, previewScores;

    /** aperçu pour l'éditeur de HUD : titre + lignes factices, retourne la boîte écran. */
    public static float[] renderPreview(DrawContext ctx) {
        TextRenderer tr = MinecraftClient.getInstance().textRenderer;
        if (previewNames == null) {
            previewTitle = Text.translatable("harbor.ui.hudedit.sample.sidebar_title").setStyle(HarborUi.BOLD);
            previewNames = new Text[]{
                    HarborUi.t("Or"), HarborUi.t("Métier"), HarborUi.t("Débris"),
                    HarborUi.t("Série"), HarborUi.t("Zone"), HarborUi.t("En ligne"),
            };
            previewScores = new Text[]{
                    HarborUi.t("⛃ 1 250"), HarborUi.t("PÊCHEUR 21"), HarborUi.t("38"),
                    HarborUi.t("×4"), HarborUi.t("Nord"), HarborUi.t("12"),
            };
        }
        draw(ctx, tr, previewTitle, previewNames, previewScores);
        return new float[]{LAST_BOX[0], LAST_BOX[1], LAST_BOX[2], LAST_BOX[3]};
    }

    private static void draw(DrawContext ctx, TextRenderer tr, Text title, Text[] names, Text[] scores) {
        int maxW = tr.getWidth(title);
        for (int i = 0; i < names.length; i++) {
            int sw = tr.getWidth(scores[i]);
            maxW = Math.max(maxW, tr.getWidth(names[i]) + (sw > 0 ? sw + 10 : 0));
        }

        // ── échelle : la texture garde son ratio ; elle doit contenir le texte
        // en largeur (zone grise moins les marges) ET en hauteur (sous le logo) ──
        float innerSrcW = CARD_R - CARD_L - INSET * 2;
        float innerSrcH = CARD_B - TEXT_TOP - INSET;
        int contentH = 16 + 4 + names.length * ROW_H;
        float s = Math.max((maxW + 8) / innerSrcW, contentH / innerSrcH);
        s = Math.max(s, 0.075f);   // plancher : le logo reste lisible même sidebar vide
        s *= HudOptions.sidebar.scale;   // échelle joueur (éditeur de HUD)

        int w = (int) (IMG_W * s), h = (int) (IMG_H * s);
        int sw2 = ctx.getScaledWindowWidth(), sh = ctx.getScaledWindowHeight();

        // ── résolution ancre + offset (défaut : droite-centre = position historique) ──
        HudOptions.Hud o = HudOptions.sidebar;
        int x = (int) (switch (o.anchor % 3) {
            case 0 -> 2;                    // gauche
            case 1 -> (sw2 - w) / 2f;       // centre
            default -> sw2 - w - 2;         // droite
        } + o.offX);
        int y = (int) (switch (o.anchor / 3) {
            case 0 -> 2;                    // haut
            case 1 -> sh / 2 - h / 2;       // milieu (formule historique, au pixel près)
            default -> sh - h - 2;          // bas
        } + o.offY);
        LAST_BOX[0] = x; LAST_BOX[1] = y; LAST_BOX[2] = w; LAST_BOX[3] = h;

        // le panneau (logo + carte) est semi-transparent : le monde derrière
        // reste visible en filigrane, plutôt que le PNG opaque tel quel.
        // La teinte de l'éditeur module la texture (multiplication RGB).
        float tintR = 1f, tintG = 1f, tintB = 1f;
        if (o.tint != -1) {
            tintR = ((o.tint >> 16) & 0xFF) / 255f;
            tintG = ((o.tint >> 8) & 0xFF) / 255f;
            tintB = (o.tint & 0xFF) / 255f;
        }
        ctx.draw();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(tintR, tintG, tintB, PANEL_ALPHA);
        ctx.drawTexture(TEX, x, y, w, h, 0, 0, IMG_W, IMG_H, IMG_W, IMG_H);
        ctx.draw();
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);

        // zone de texte (JAMAIS sur le logo : elle démarre sous ses pointes)
        int zx = x + (int) ((CARD_L + INSET) * s);
        int zw = (int) (innerSrcW * s);
        int zy = y + (int) (TEXT_TOP * s);

        // titre centré + filet
        ctx.drawText(tr, title, zx + (zw - tr.getWidth(title)) / 2, zy, TITLE, false);
        HarborShaders.rrect(ctx, zx, zy + 12, zw, 1.2f, 0.6f, ACCENT);

        // lignes : nom à gauche, score à droite
        int rowY = zy + 18;
        for (int i = 0; i < names.length; i++) {
            ctx.drawText(tr, names[i], zx, rowY, NAME, false);
            int scw = tr.getWidth(scores[i]);
            if (scw > 0) ctx.drawText(tr, scores[i], zx + zw - scw, rowY, SCORE, false);
            rowY += ROW_H;
        }
    }
}
