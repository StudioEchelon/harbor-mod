package gg.echelon.harbor.client;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import static gg.echelon.harbor.client.HarborUi.*;

/**
 * ÉCRAN BOUSSOLE (boussole de la hotbar) — refonte sur le PNG de la direction
 * ({@code textures/gui/compass/compass.png}). Exception DA assumée, comme
 * {@link KitsScreen} / {@link LotoScreen} : panneau et plaques = drawTexture
 * aux ratios natifs ; surbrillances, liserés et textes = kit HarborShaders.
 *
 * <p>Structure : panneau PAYSAGE menthe, wordmark graffiti « COMPASS » dont la
 * banderole sombre plonge PROFONDÉMENT sur la carte (jusqu'à Y = 794 source,
 * bien plus bas que les autres assets de la famille). Le wordmark est re-blitté
 * EN DERNIER, découpé en deux comme {@link EcheloniumScreen} : bande pleine
 * largeur (cadre) + colonne centrale (la descente), pour ne pas condamner les
 * flancs de la carte. Sous lui, la GRILLE DES DESTINATIONS : trois familles
 * (Navigation / Social / Boutique), chaque destination = une plaque
 * {@code shadow.png} avec icône d'item, nom, sous-titre, liseré au survol ;
 * clic = la commande d'origine, puis fermeture.</p>
 *
 * <p>Le défilement est borné et strictement découpé ({@code enableScissor}) ;
 * passes jamais entrelacées (formes → items → textes) ; zéro allocation par
 * frame (tous les Text sont pré-construits, les troncatures sont cachées).</p>
 * <p>Seules des commandes RÉELLEMENT enregistrées côté serveur sont câblées.</p>
 */
public class HubScreen extends Screen {

    // ── ASSETS ────────────────────────────────────────────────────────────
    private static final Identifier TEX_PANEL = Identifier.of("harbor", "textures/gui/compass/compass.png");
    private static final Identifier TEX_SHADOW = Identifier.of("harbor", "textures/gui/harbor/shadow.png");

    /** dimensions natives des PNG (mesurées, ne pas ré-estimer). */
    private static final int IMG_W = 3731, IMG_H = 1981;
    private static final int SHADOW_W = 1194, SHADOW_H = 648;

    /** carte intérieure vert-de-gris de compass.png, en pixels SOURCE
     *  (mesures au pixel : intérieur uniforme 0xFF79C8AE). */
    private static final float CARD_L = 357, CARD_R = 3210, CARD_T = 456, CARD_B = 1854;
    /** bande haute re-blittée pleine largeur : cadre + haut du wordmark
     *  (le liseré navy commence à Y = 285, la carte à Y = 456). */
    private static final int STRIP_TOP_H = 470;
    /** descente RÉELLE de la banderole sombre sous « COMPASS » : encre mesurée
     *  jusqu'à Y = 794, X ∈ [1307, 2417] (losange, pointe en bas). La colonne
     *  centrale re-blittée et le haut de la grille en découlent. */
    private static final int WORD_L = 1295, WORD_R = 2430, WORD_BOT = 806;
    /** le contenu défilant commence SOUS la banderole. */
    private static final int CONTENT_T = WORD_BOT;

    // ── encres (alignées sur la famille kits/donjons : navy sur menthe,
    //    crème sur plaque shadow) ────────────────────────────────────────────
    private static final int INK_NAVY = 0xFF13314B;
    private static final int INK_SOFT = 0xB313314B;
    private static final int PLATE_CREAM = 0xFFF4F9FC;
    private static final int PLATE_SOFT = 0xCCC7DAE6;
    private static final int TRACK = 0x3313314B;
    private static final int THUMB = 0xCC13314B;

    /** une destination : icône d'item, clés i18n (nom + sous-titre),
     *  commande (sans /), accent du liseré de survol. */
    private record Shortcut(ItemStack icon, String key, String command, int accent) {}

    private final int unlocked;   // masque de bits (réservé : griser des tuiles par rang)

    // ── données à plat + bornes de groupes (construites UNE fois) ─────────
    private final Shortcut[] flat;
    private final int[] groupStart;          // index de première tuile par groupe
    private final Text[] groupTitle;
    private final Text[] nameText, subText;
    /** troncatures cachées + largeur pour laquelle elles ont été calculées. */
    private final Text[] nameFit, subFit;
    private final int[] nameFitW, subFitW;
    private Text headline, descText;
    private int descFitW = -1;
    private Text descFit;

    // ── géométrie de grille recalculée chaque frame (tableaux préalloués) ──
    private final int[] tileXr, tileYr;      // offsets DANS le contenu défilant
    private final int[] headerYr;
    private int[] gridRect;                  // {x, y, w, h} de la fenêtre de grille

    // ── animation / défilement / survol ───────────────────────────────────
    private long openedAt;
    private boolean opened;
    private float scroll, maxScroll;
    private int hovered = -1;
    private int tileH = 34;

    public HubScreen(int unlocked) {
        super(Text.translatable("harbor.ui.hub.title"));
        this.unlocked = unlocked;

        // NAVIGATION : se déplacer sur la carte · SOCIAL : les autres joueurs
        // BOUTIQUE : dépenser / récompenses. Commandes INCHANGÉES.
        flat = new Shortcut[]{
                new Shortcut(new ItemStack(Items.HEART_OF_THE_SEA), "harbor.ui.hub.spawn",   "spawn",      CYAN),
                new Shortcut(new ItemStack(Items.ENDER_PEARL),      "harbor.ui.hub.warps",   "warps",      CYAN),
                new Shortcut(new ItemStack(Items.OAK_BOAT),         "harbor.ui.hub.raft",    "raft",       CYAN),
                new Shortcut(new ItemStack(Items.SKELETON_SKULL),   "harbor.ui.hub.donjons", "donjons",    CYAN),
                new Shortcut(new ItemStack(Items.RED_BED),          "harbor.ui.hub.home",    "homes",      CYAN),
                // Voyages/Carte retirés de la navigation (pas prêts pour un lancement :
                // grappin/cartes au trésor gardent leurs accroches internes, seul l'accès
                // écran est coupé — voir Voyages.java, commandes désactivées de même).
                new Shortcut(new ItemStack(Items.KNOWLEDGE_BOOK),   "harbor.ui.hub.wiki",    "wiki",       YELLOW),
                new Shortcut(new ItemStack(Items.WHITE_BANNER),     "harbor.ui.hub.clan",    "clan",       TEAL),
                new Shortcut(new ItemStack(Items.WRITABLE_BOOK),    "harbor.ui.hub.journal", "journal",    TEAL),
                new Shortcut(new ItemStack(Items.BREWING_STAND),    "harbor.ui.hub.labo",    "labo",       LILAC),
                new Shortcut(new ItemStack(Items.DIAMOND),          "harbor.ui.hub.coinz",   "coinz",      TEAL),
                new Shortcut(new ItemStack(Items.EMERALD),          "harbor.ui.hub.shop",    "marchand",   ORANGE),
                new Shortcut(new ItemStack(Items.CHEST),            "harbor.ui.hub.kits",    "kits",       ORANGE),
                new Shortcut(new ItemStack(Items.NETHER_STAR),      "harbor.ui.hub.bp",      "battlepass", ORANGE),
                new Shortcut(new ItemStack(Items.PAPER),            "harbor.ui.hub.vote",    "vote",       ORANGE),
        };
        groupStart = new int[]{0, 6, 10, flat.length};
        groupTitle = new Text[]{
                HarborUi.bold(t(tr("harbor.ui.hub.group.nav").toUpperCase())),
                HarborUi.bold(t(tr("harbor.ui.hub.group.social").toUpperCase())),
                HarborUi.bold(t(tr("harbor.ui.hub.group.shop").toUpperCase())),
        };

        int n = flat.length;
        nameText = new Text[n];
        subText = new Text[n];
        nameFit = new Text[n];
        subFit = new Text[n];
        nameFitW = new int[n];
        subFitW = new int[n];
        for (int i = 0; i < n; i++) {
            nameText[i] = HarborUi.bold(t(tr(flat[i].key())));
            subText[i] = t(tr(flat[i].key() + ".sub"));
            nameFitW[i] = subFitW[i] = -1;
        }
        headline = HarborUi.bold(t(tr("harbor.ui.hub.headline").toUpperCase()));
        descText = t(tr("harbor.ui.hub.desc"));

        tileXr = new int[n];
        tileYr = new int[n];
        headerYr = new int[groupTitle.length];
    }

    // ══ CYCLE DE VIE ══════════════════════════════════════════════════════

    @Override
    protected void init() {
        if (openedAt == 0) openedAt = Util.getMeasuringTimeMs();
        if (!opened) {
            opened = true;
            sfx(gg.echelon.harbor.HarborSounds.UI_FOLDER_OPEN, 1.0f);
        }
    }

    @Override
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        // NO-OP : layer sombre peint en tête de render() (fade-in ~150 ms)
    }

    // ══ RENDU ═════════════════════════════════════════════════════════════

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        long now = Util.getMeasuringTimeMs();

        // ── layer sombre progressif au-dessus du jeu (~150 ms, comme LotoScreen)
        float fade = MathHelper.clamp((now - openedAt) / 150f, 0f, 1f);
        ctx.fill(0, 0, width, height, ((int) (fade * 0xB4) << 24));

        // ── panneau compass.png centré, ratio préservé (règle partagée) ──
        float s = Math.min(0.84f * height / IMG_H, 0.90f * width / IMG_W);
        int dw = (int) (IMG_W * s), dh = (int) (IMG_H * s);
        int dx = (width - dw) / 2, dy = (int) ((height - dh) * 0.5f);
        ctx.drawTexture(TEX_PANEL, dx, dy, dw, dh, 0, 0, IMG_W, IMG_H, IMG_W, IMG_H);

        // carte intérieure, en coordonnées écran (dérivées des mesures source)
        int ix = dx + (int) (CARD_L * s);
        int iw = dx + (int) (CARD_R * s) - ix;
        int contentTop = dy + (int) (CONTENT_T * s);
        int contentBot = dy + (int) (CARD_B * s);
        int pad = Math.max(5, iw / 48);

        // ── flanc GAUCHE de la banderole : titre + sous-titre (zone sinon
        // perdue — la banderole ne condamne que la colonne centrale) ──
        int headTop = dy + (int) (STRIP_TOP_H * s) + 3;
        int headW = dx + (int) (WORD_L * s) - (ix + pad) - pad;
        if (headW > 40) {
            ctx.drawText(textRenderer, headline, ix + pad, headTop, INK_NAVY, false);
            if (descFitW != headW) { descFitW = headW; descFit = clipText(descText, headW); }
            ctx.drawText(textRenderer, descFit, ix + pad, headTop + 11, INK_SOFT, false);
        }

        // ── géométrie de la grille ──
        int gx = ix + pad, gw = iw - pad * 2;
        int gridTop = contentTop + 3, gridBot = contentBot - pad;
        int viewH = Math.max(0, gridBot - gridTop);
        int cols = MathHelper.clamp(gw / 96, 3, 5);
        tileH = MathHelper.clamp((int) (iw * 0.028f), 30, 42);
        int gut = 5;

        // BORNES : recalculées à chaque frame, pas de sur-défilement élastique
        int total = layout(cols, gut);
        maxScroll = Math.max(0, total - viewH);
        scroll = MathHelper.clamp(scroll, 0, maxScroll);
        boolean bar = maxScroll > 0;
        int barW = bar ? 4 : 0;
        int rowW = gw - (bar ? barW + 4 : 0);
        int tileW = (rowW - (cols - 1) * gut) / cols;
        gridRect = new int[]{gx, gridTop, gw, viewH};

        hovered = -1;
        boolean inView = HarborLayout.hit(mouseX, mouseY, gx, gridTop, gw, viewH);

        // ══ CLIPPING STRICT : rien ne sort de la fenêtre de grille ══
        ctx.enableScissor(gx, gridTop, gx + gw, gridTop + viewH);

        // ── PASSE 1 : formes et textures (plaques, logements, liserés) ──
        for (int i = 0; i < flat.length; i++) {
            int tx = gx + tileXr[i] * (tileW + gut);   // tileXr porte la COLONNE (voir layout)
            int ty = gridTop - (int) scroll + tileYr[i];
            if (ty + tileH < gridTop || ty > gridTop + viewH) continue;

            // apparition en cascade (offset de dessin seulement, hitbox stable)
            float ease = MathHelper.clamp((now - openedAt - 24L * i) / 220f, 0f, 1f);
            ease = 1 - (1 - ease) * (1 - ease);
            int ay = ty + (int) ((1 - ease) * 14);

            boolean hover = inView && HarborLayout.hit(mouseX, mouseY, tx, ty, tileW, tileH);
            if (hover) hovered = i;
            int lift = hover ? 1 : 0;

            // plaque shadow.png : le socle de la tuile
            ctx.drawTexture(TEX_SHADOW, tx, ay - lift, tileW, tileH, 0, 0,
                    SHADOW_W, SHADOW_H, SHADOW_W, SHADOW_H);
            // logement de l'icône
            int islot = 20;
            HarborShaders.rrect(ctx, tx + 5, ay - lift + (tileH - islot) / 2, islot, islot, 4, 0x3300121E);
            // survol : montée de luminosité + liseré à l'accent de la tuile
            if (hover) {
                HarborShaders.rrect(ctx, tx, ay - lift, tileW, tileH, 6, 0x22FFFFFF);
                HarborShaders.outline(ctx, tx, ay - lift, tileW, tileH, 6, 1.2f,
                        0xCC000000 | (flat[i].accent() & 0xFFFFFF));
            }
        }

        // ── PASSE 2 : items (flush obligatoire entre les passes) ──
        ctx.draw();
        for (int i = 0; i < flat.length; i++) {
            int tx = gx + tileXr[i] * (tileW + gut);
            int ty = gridTop - (int) scroll + tileYr[i];
            if (ty + tileH < gridTop || ty > gridTop + viewH) continue;
            float ease = MathHelper.clamp((now - openedAt - 24L * i) / 220f, 0f, 1f);
            ease = 1 - (1 - ease) * (1 - ease);
            int ay = ty + (int) ((1 - ease) * 14);
            int lift = hovered == i ? 1 : 0;
            ctx.drawItem(flat[i].icon(), tx + 7, ay - lift + (tileH - 16) / 2);
        }
        ctx.draw();

        // ── PASSE 3 : textes (en-têtes de groupes, noms, sous-titres) ──
        for (int g = 0; g < groupTitle.length; g++) {
            int hy = gridTop - (int) scroll + headerYr[g];
            if (hy + 10 >= gridTop && hy <= gridTop + viewH) {
                ctx.drawText(textRenderer, groupTitle[g], gx + 1, hy + 2, INK_NAVY, false);
            }
        }
        for (int i = 0; i < flat.length; i++) {
            int tx = gx + tileXr[i] * (tileW + gut);
            int ty = gridTop - (int) scroll + tileYr[i];
            if (ty + tileH < gridTop || ty > gridTop + viewH) continue;
            float ease = MathHelper.clamp((now - openedAt - 24L * i) / 220f, 0f, 1f);
            ease = 1 - (1 - ease) * (1 - ease);
            int ay = ty + (int) ((1 - ease) * 14);
            int lift = hovered == i ? 1 : 0;

            int textX = tx + 5 + 20 + 5;
            int tw = tileW - (textX - tx) - 4;
            if (nameFitW[i] != tw) { nameFitW[i] = tw; nameFit[i] = clipText(nameText[i], tw); }
            if (subFitW[i] != tw) { subFitW[i] = tw; subFit[i] = clipText(subText[i], tw); }
            ctx.drawText(textRenderer, nameFit[i], textX, ay - lift + tileH / 2 - 10,
                    hovered == i ? 0xFFFFFFFF : PLATE_CREAM, false);
            ctx.drawText(textRenderer, subFit[i], textX, ay - lift + tileH / 2 + 1, PLATE_SOFT, false);
        }
        ctx.disableScissor();

        // ── barre de défilement fine, à droite (absente si tout tient) ──
        if (bar) {
            int sx = gx + gw - barW;
            float frac = viewH / (float) total;
            float thumbH = Math.max(12, viewH * frac);
            float pos = scroll / maxScroll;
            HarborShaders.rrect(ctx, sx, gridTop, barW, viewH, barW / 2f, TRACK);
            HarborShaders.rrect(ctx, sx, gridTop + (viewH - thumbH) * pos, barW, thumbH, barW / 2f, THUMB);
        }

        super.render(ctx, mouseX, mouseY, delta);

        // ── wordmark « COMPASS » : EN DERNIER, par-dessus tout le contenu ──
        drawWordmark(ctx, dx, dy, s);
    }

    /** pose les tuiles : {@code tileXr} = COLONNE, {@code tileYr} = offset Y
     *  dans le contenu défilant. Renvoie la hauteur totale du contenu. */
    private int layout(int cols, int gut) {
        int y = 0, idx = 0;
        for (int g = 0; g < groupTitle.length; g++) {
            headerYr[g] = y;
            y += 13;
            int col = 0;
            for (int k = groupStart[g]; k < groupStart[g + 1]; k++, idx++) {
                tileXr[idx] = col;
                tileYr[idx] = y;
                if (++col >= cols) { col = 0; y += tileH + gut; }
            }
            if (col != 0) y += tileH + gut;   // termine la rangée entamée
            y += 3;
        }
        return y - 3 - gut;   // pas de gouttière sous la dernière rangée
    }

    /**
     * Re-blit du wordmark, DÉCOUPÉ EN DEUX (pattern {@link EcheloniumScreen}).
     * La banderole plonge à Y = 794 source alors que le cadre s'arrête à 456 :
     * une bande pleine largeur jusqu'à 806 aurait effacé 350 px source de carte
     * de chaque côté. On ne repeint donc que ce qui porte réellement de l'encre.
     */
    private void drawWordmark(DrawContext ctx, int dx, int dy, float s) {
        // 1) bande pleine largeur : cadre, liseré et haut du wordmark
        ctx.drawTexture(TEX_PANEL, dx, dy, (int) (IMG_W * s), (int) (STRIP_TOP_H * s),
                0, 0, IMG_W, STRIP_TOP_H, IMG_W, IMG_H);
        // 2) colonne centrale : la descente de la banderole sur la carte.
        // Bords écran dérivés par le MÊME arrondi que le reste : ni couture ni jour.
        int x0 = dx + (int) (WORD_L * s), x1 = dx + (int) (WORD_R * s);
        int y0 = dy + (int) (STRIP_TOP_H * s), y1 = dy + (int) (WORD_BOT * s);
        ctx.drawTexture(TEX_PANEL, x0, y0, x1 - x0, y1 - y0,
                WORD_L, STRIP_TOP_H, WORD_R - WORD_L, WORD_BOT - STRIP_TOP_H, IMG_W, IMG_H);
    }

    // ══ ENTRÉES ═══════════════════════════════════════════════════════════

    @Override
    public boolean mouseScrolled(double mx, double my, double hAmount, double vAmount) {
        if (gridRect != null
                && HarborLayout.hit(mx, my, gridRect[0], gridRect[1], gridRect[2], gridRect[3])) {
            scroll = MathHelper.clamp(scroll - (float) vAmount * (tileH + 5) * 0.7f, 0, maxScroll);
            return true;
        }
        return super.mouseScrolled(mx, my, hAmount, vAmount);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (hovered >= 0 && hovered < flat.length) {
            String cmd = flat[hovered].command();
            sfx(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, 1.15f);
            if (client != null && client.player != null) {
                client.player.networkHandler.sendChatCommand(cmd);
            }
            close();
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    // ── utilitaires ───────────────────────────────────────────────────────

    /** tronque un libellé variable à {@code maxW} px avec « … » (fonte smooth) ;
     *  ne réalloue QUE si le texte déborde réellement. */
    private Text clipText(Text src, int maxW) {
        if (maxW <= 0 || textRenderer.getWidth(src) <= maxW) return src;
        String str = src.getString();
        StringBuilder sb = new StringBuilder(str);
        while (sb.length() > 1 && textRenderer.getWidth(t(sb + "…")) > maxW)
            sb.setLength(sb.length() - 1);
        return Text.literal(sb + "…").setStyle(src.getStyle());
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }
}
