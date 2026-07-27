package gg.echelon.harbor.client;

import gg.echelon.harbor.network.KitClaimPayload;
import gg.echelon.harbor.network.KitManagePayload;
import gg.echelon.harbor.network.KitsDataPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.List;

import static gg.echelon.harbor.client.HarborUi.t;
import static gg.echelon.harbor.client.HarborUi.tr;

/**
 * /kit, /kits — CAISSES DE RAVITAILLEMENT, refonte sur les PNG de la direction
 * ({@code textures/gui/kits/}). Exception DA assumée, comme {@link RaftScreen}
 * et {@link LotoScreen} : panneau, boutons et plaques d'ombre = drawTexture aux
 * ratios natifs ; textes, pastilles et surbrillances = kit HarborUi/HarborShaders.
 *
 * <p>Structure : un panneau vertical menthe, wordmark « KITS » dessiné EN
 * DERNIER (leçon /raft : le logo ne doit jamais être recouvert), et sous lui
 * une LISTE DÉFILANTE de tous les kits. Chaque ligne est une plaque
 * {@code shadow.png} portant l'icône du kit, son nom, son cooldown qui
 * s'écoule en direct, une loupe 🔍 et un bouton RÉCLAMER
 * ({@code kitsbutton.png}, ratio natif).</p>
 *
 * <p>Le défilement est borné et strictement découpé ({@code enableScissor}) :
 * aucune ligne ne peut déborder du cadre, même à mi-course.</p>
 */
public class KitsScreen extends Screen {

    // ── ASSETS ────────────────────────────────────────────────────────────
    private static final Identifier TEX_PANEL = Identifier.of("harbor", "textures/gui/kits/kitsui.png");
    private static final Identifier TEX_BTN = Identifier.of("harbor", "textures/gui/kits/kitsbutton.png");
    private static final Identifier TEX_SHADOW = Identifier.of("harbor", "textures/gui/harbor/shadow.png");

    /** dimensions natives des PNG (mesurées, ne pas ré-estimer). */
    private static final int IMG_W = 1849, IMG_H = 1981;
    private static final int BTN_W = 911, BTN_H = 180;
    private static final int SHADOW_W = 1194, SHADOW_H = 648;

    /** carte intérieure de kitsui.png, en pixels SOURCE. */
    private static final float CARD_L = 244, CARD_R = 1608, CARD_B = 1980;
    /** le wordmark graffiti plonge sur la carte jusqu'ici → contenu SOUS cette ligne. */
    private static final float CONTENT_T = 595;
    /** marge horizontale de l'icône dans la plaque (le centrage VERTICAL est
     *  calculé à part : un padding commun mangeait 7 px de largeur de texte). */
    private static final int ICON_PAD = 4;

    // ── encres ────────────────────────────────────────────────────────────
    private static final int INK_NAVY = 0xFF13314B;      // texte sur la menthe
    private static final int INK_SOFT = 0xB313314B;      // secondaire sur la menthe
    private static final int PLATE_CREAM = 0xFFF4F9FC;   // texte sur une plaque shadow
    private static final int PLATE_SOFT = 0xCCC7DAE6;    // secondaire sur plaque
    private static final int READY = 0xFF6BE8A2;         // « Disponible »
    private static final int WAITING = 0xFFF2B33D;       // temps restant (teinte d'attente)
    private static final int LOCKED = 0xFFE08A7E;        // permission manquante
    private static final int BTN_INK = 0xFF12304A;       // libellé sur kitsbutton (menthe clair)
    private static final int BTN_DIM = 0x8812304A;       // libellé grisé
    private static final int TRACK = 0x3313314B;         // piste de la scrollbar
    private static final int THUMB = 0xCC13314B;         // curseur de la scrollbar

    // ── état serveur ──────────────────────────────────────────────────────
    private KitsDataPayload data;

    // ── caches (zéro allocation par frame) ────────────────────────────────
    /** instant absolu de dispo par kit, dérivé UNE fois de readyMs à la réception. */
    private long[] readyAt = new long[0];
    private Text[] nameText = new Text[0];
    private Text[] descText = new Text[0];
    private Text[] cdText = new Text[0];
    /** clé du cache de cooldown : secondes restantes. Change 1×/s, pas 1×/frame. */
    private long[] cdKey = new long[0];
    private ItemStack[] icon = new ItemStack[0];
    /** versions tronquées « … » de nom/description + largeur pour laquelle elles
     *  ont été calculées : recalculées seulement si la mise en page change. */
    private Text[] nameFit = new Text[0], descFit = new Text[0];
    private int[] nameFitW = new int[0], descFitW = new int[0];
    /** libellés constants, construits une fois (jamais dans la boucle de rendu). */
    private Text claimLabel, glyphLoupe, glyphEdit, glyphDel, lockedLabel, headline;
    private int headlineW = -1;

    // ── animation / défilement ────────────────────────────────────────────
    private long openedAt;
    private boolean opened;
    private float scroll, maxScroll;
    private int rowStep = 40;

    /** index du kit dont la loupe est ouverte, -1 sinon. */
    private int magnified = -1;

    // ── zones cliquables recalculées à chaque frame : {x, y, x2, y2, index} ─
    private final List<int[]> claimZones = new ArrayList<>();
    private final List<int[]> loupeZones = new ArrayList<>();
    private final List<int[]> editZones = new ArrayList<>();
    private final List<int[]> delZones = new ArrayList<>();
    private int[] listRect;         // {x, y, w, h} de la fenêtre de liste
    private int[] createZone;       // bouton « Créer » (staff)
    private int[] overlayRect;      // panneau de la loupe (clic dehors = fermer)

    /** infobulle vanilla de l'item survolé dans la loupe (rendue en tout dernier). */
    private ItemStack tooltipStack;

    private TextFieldWidget newNameField;

    public KitsScreen(KitsDataPayload data) {
        super(Text.translatable("harbor.ui.kits.title"));
        apply(data);
    }

    /** rafraîchi par le serveur après chaque réclamation / suppression. */
    public void update(KitsDataPayload d) {
        apply(d);
    }

    // ══ CACHES ════════════════════════════════════════════════════════════

    /** reconstruit TOUS les caches. Appelé uniquement à la réception d'un
     *  payload — jamais pendant le rendu. */
    private void apply(KitsDataPayload d) {
        this.data = d;
        int n = d == null ? 0 : d.kits().size();
        readyAt = new long[n];
        nameText = new Text[n];
        descText = new Text[n];
        cdText = new Text[n];
        cdKey = new long[n];
        icon = new ItemStack[n];
        nameFit = new Text[n];
        descFit = new Text[n];
        nameFitW = new int[n];
        descFitW = new int[n];
        if (claimLabel == null) {
            claimLabel = HarborUi.bold(t(tr("harbor.ui.kits.claim")));
            glyphLoupe = t("🔍");
            glyphEdit = t("✎");
            glyphDel = t("✕");
            lockedLabel = t("🔒 " + tr("harbor.ui.kits.no_perm"));
        }
        headlineW = -1;
        long now = Util.getMeasuringTimeMs();
        for (int i = 0; i < n; i++) {
            KitsDataPayload.Entry k = d.kits().get(i);
            // readyMs est une DURÉE : on la fige en INSTANT une seule fois, puis
            // le compteur s'écoule tout seul à l'écran sans nouveau paquet.
            readyAt[i] = now + Math.max(0, k.readyMs());
            nameText[i] = HarborUi.bold(t(k.name().toUpperCase()));
            descText[i] = t(k.desc() == null ? "" : k.desc());
            cdKey[i] = Long.MIN_VALUE;   // force un premier calcul
            cdText[i] = null;
            nameFitW[i] = descFitW[i] = -1;
            icon[i] = firstItem(k);
        }
        if (magnified >= n) magnified = -1;
    }

    /** icône représentative : premier stack non vide du contenu (le payload porte
     *  déjà le contenu complet — inutile d'ajouter un champ « icône »). */
    private static ItemStack firstItem(KitsDataPayload.Entry k) {
        for (ItemStack s : k.items()) if (s != null && !s.isEmpty()) return s;
        return ItemStack.EMPTY;
    }

    /** Text du cooldown, reconstruit SEULEMENT quand la seconde affichée change. */
    private Text cooldownText(int i, long remainingMs) {
        long key = remainingMs <= 0 ? -1 : remainingMs / 1000L;
        if (cdText[i] == null || cdKey[i] != key) {
            cdKey[i] = key;
            cdText[i] = key < 0
                    ? HarborUi.bold(t(tr("harbor.ui.kits.ready")))
                    : t(human(remainingMs));
        }
        return cdText[i];
    }

    /** « 3 j 4 h » · « 2 h 14 min » · « 5 min 20 s » · « 45 s ». */
    private static String human(long ms) {
        long s = (ms + 999) / 1000;                 // arrondi haut : jamais « 0 s » à l'écran
        long d = s / 86400, h = (s % 86400) / 3600, m = (s % 3600) / 60, sec = s % 60;
        if (d > 0) return h > 0 ? d + " j " + h + " h" : d + " j";
        if (h > 0) return m > 0 ? h + " h " + m + " min" : h + " h";
        if (m > 0) return sec > 0 ? m + " min " + sec + " s" : m + " min";
        return sec + " s";
    }

    private boolean canManage() { return data != null && data.canManage(); }

    // ══ CYCLE DE VIE ══════════════════════════════════════════════════════

    @Override
    protected void init() {
        if (openedAt == 0) openedAt = Util.getMeasuringTimeMs();
        if (!opened) {
            opened = true;
            sfx(gg.echelon.harbor.HarborSounds.UI_FOLDER_OPEN, 1.0f);
        }
        if (canManage()) {
            newNameField = new TextFieldWidget(textRenderer, 0, 0, 80, 12, Text.literal(""));
            newNameField.setPlaceholder(t(tr("harbor.ui.kitedit.new_name")).copy()
                    .styled(st -> st.withColor(0x6E8AA0)));
            newNameField.setDrawsBackground(false);
            newNameField.setMaxLength(24);
            newNameField.setEditableColor(0xF4F9FC);
            addDrawableChild(newNameField);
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

        // ── panneau kitsui.png centré, ratio préservé. RÈGLE PARTAGÉE avec
        // RaftScreen / LotoScreen (mêmes deux fractions) : tous les panneaux du
        // mod s'affichent à la même taille relative, à toute échelle GUI. ──
        float s = Math.min(0.84f * height / IMG_H, 0.90f * width / IMG_W);
        int dw = (int) (IMG_W * s), dh = (int) (IMG_H * s);
        int dx = (width - dw) / 2, dy = (int) ((height - dh) * 0.5f);
        ctx.drawTexture(TEX_PANEL, dx, dy, dw, dh, 0, 0, IMG_W, IMG_H, IMG_W, IMG_H);

        // carte intérieure, en coordonnées écran (dérivée des mesures source)
        int ix = dx + (int) (CARD_L * s);
        int iw = (int) ((CARD_R - CARD_L) * s);
        int contentTop = dy + (int) (CONTENT_T * s);
        int contentBot = dy + (int) (CARD_B * s);
        int pad = Math.max(5, iw / 26);

        claimZones.clear(); loupeZones.clear(); editZones.clear(); delZones.clear();
        createZone = null; overlayRect = null; tooltipStack = null;

        // ── sous-titre, juste sous le wordmark ──
        int hx = ix + pad, hw = iw - pad * 2;
        if (headlineW != hw) { headlineW = hw; headline = t(clip(tr("harbor.ui.kits.desc"), hw)); }
        ctx.drawText(textRenderer, headline, hx, contentTop, INK_SOFT, false);

        int listTop = contentTop + 13;
        int listBot = contentBot - pad;

        // ── barre de création (staff) : réservée en bas, la liste se raccourcit
        if (canManage() && newNameField != null) {
            int fh = 14, fy = listBot - fh;
            int cbw = Math.min(56, hw / 3), cbh = fh;
            int fw = hw - cbw - 5;
            HarborShaders.rrect(ctx, hx, fy, fw, fh, fh / 2f, 0x2613314B);
            newNameField.setX(hx + 6);
            newNameField.setY(fy + (fh - 8) / 2);
            newNameField.setWidth(fw - 12);
            boolean chov = HarborLayout.hit(mouseX, mouseY, hx + fw + 5, fy, cbw, cbh);
            HarborLayout.button(ctx, textRenderer, hx + fw + 5, fy, cbw, cbh,
                    tr("harbor.ui.kitedit.create"), chov, true, HarborLayout.GREEN);
            createZone = new int[]{hx + fw + 5, fy, hx + fw + 5 + cbw, fy + cbh, 0};
            listBot = fy - 5;
        }

        int viewH = Math.max(0, listBot - listTop);
        listRect = new int[]{hx, listTop, hw, viewH};

        // ── état de chargement / liste vide ──
        if (data == null) {
            HarborLayout.label(ctx, textRenderer, t(tr("harbor.ui.kits.loading")),
                    hx, listTop, hw, viewH, INK_SOFT);
            super.render(ctx, mouseX, mouseY, delta);
            drawWordmark(ctx, dx, dy, dw, dh, s);
            return;
        }
        List<KitsDataPayload.Entry> kits = data.kits();
        if (kits.isEmpty()) {
            HarborLayout.label(ctx, textRenderer, t(tr("harbor.ui.kits.empty")),
                    hx, listTop, hw, viewH, INK_SOFT);
            super.render(ctx, mouseX, mouseY, delta);
            drawWordmark(ctx, dx, dy, dw, dh, s);
            return;
        }

        // ── géométrie des lignes ──
        int rowH = MathHelper.clamp((int) (iw * 0.19f), 26, 44);
        int rowGap = Math.max(3, rowH / 8);
        rowStep = rowH + rowGap;
        int total = kits.size() * rowStep - rowGap;

        // BORNES : recalculées à chaque frame (la taille de fenêtre peut changer),
        // pas de sur-défilement élastique — on ne sort jamais de [0, maxScroll].
        maxScroll = Math.max(0, total - viewH);
        scroll = MathHelper.clamp(scroll, 0, maxScroll);
        boolean bar = maxScroll > 0;
        int barW = bar ? 4 : 0;
        int rowW = hw - (bar ? barW + 4 : 0);

        // la loupe ouverte gèle le survol de la liste (le panneau est modal)
        boolean listHot = magnified < 0;

        // ══ CLIPPING STRICT : rien ne sort de la fenêtre, ni en haut ni en bas ══
        ctx.enableScissor(hx, listTop, hx + hw, listTop + viewH);

        int first = MathHelper.clamp((int) (scroll / rowStep), 0, kits.size() - 1);
        int last = MathHelper.clamp((int) ((scroll + viewH) / rowStep), 0, kits.size() - 1);

        // ── PASSE 1 : formes et textures (plaques, boutons, slots) ──
        for (int i = first; i <= last; i++) {
            KitsDataPayload.Entry k = kits.get(i);
            int ry = listTop - (int) scroll + i * rowStep;
            boolean ready = !k.locked() && readyAt[i] - now <= 0;

            // plaque shadow.png : le socle de la ligne
            ctx.drawTexture(TEX_SHADOW, hx, ry, rowW, rowH, 0, 0, SHADOW_W, SHADOW_H, SHADOW_W, SHADOW_H);

            // logement de l'icône
            int isz = 16, ipad = ICON_PAD;
            int islot = isz + 4;
            int ixp = hx + ipad, iyp = ry + (rowH - islot) / 2;
            HarborShaders.rrect(ctx, ixp, iyp, islot, islot, 4, 0x3300121E);

            // bouton RÉCLAMER, à RATIO NATIF (kitsbutton.png 911×180)
            int bw = MathHelper.clamp((int) (rowW * 0.30f), 40, 104);
            int bh = Math.max(9, Math.round(bw * (BTN_H / (float) BTN_W)));
            int bx = hx + rowW - bw - 4, by = ry + (rowH - bh) / 2;
            boolean enabled = ready;
            boolean bhov = listHot && enabled && HarborLayout.hit(mouseX, mouseY, bx, by, bw, bh);
            ctx.drawTexture(TEX_BTN, bx, by, bw, bh, 0, 0, BTN_W, BTN_H, BTN_W, BTN_H);
            if (bhov) HarborShaders.rrect(ctx, bx + 2, by + 2, bw - 4, bh - 4, bh / 3f, 0x33FFFFFF);
            if (!enabled) HarborShaders.rrect(ctx, bx + 1, by + 1, bw - 2, bh - 2, bh / 3f,
                    k.locked() ? 0x77592A28 : 0x7734485C);
            claimZones.add(new int[]{bx, by, bx + bw, by + bh, enabled ? i : -1});

            // loupe 🔍 : carré, juste à gauche du bouton
            int gs = Math.min(14, rowH - 8);
            int gx = bx - gs - 4, gy = ry + (rowH - gs) / 2;
            boolean ghov = listHot && HarborLayout.hit(mouseX, mouseY, gx, gy, gs, gs);
            HarborShaders.rrect(ctx, gx, gy, gs, gs, 4,
                    magnified == i ? 0xCC2AA88C : ghov ? 0x66FFFFFF : 0x3300121E);
            loupeZones.add(new int[]{gx, gy, gx + gs, gy + gs, i});

            // gestion staff : ✎ / ✕ minuscules, coin haut droit de la plaque
            if (canManage()) {
                int mc = 8, my2 = ry + 2;
                int ex = gx - mc * 2 - 6, dx2 = gx - mc - 3;
                boolean ehov = listHot && HarborLayout.hit(mouseX, mouseY, ex, my2, mc, mc);
                boolean dhov = listHot && HarborLayout.hit(mouseX, mouseY, dx2, my2, mc, mc);
                HarborShaders.rrect(ctx, ex, my2, mc, mc, 2, ehov ? 0xCCF2B33D : 0x3300121E);
                HarborShaders.rrect(ctx, dx2, my2, mc, mc, 2, dhov ? 0xCCD64538 : 0x3300121E);
                editZones.add(new int[]{ex, my2, ex + mc, my2 + mc, i});
                delZones.add(new int[]{dx2, my2, dx2 + mc, my2 + mc, i});
            }
        }

        // ── PASSE 2 : items (flush obligatoire entre les passes — mêler
        // drawItem et du texte sans flush casse l'ordre, cf. BuildToolScreen) ──
        ctx.draw();
        for (int i = first; i <= last; i++) {
            if (icon[i].isEmpty()) continue;
            int ry = listTop - (int) scroll + i * rowStep;
            int isz = 16, ipad = ICON_PAD, islot = isz + 4;
            ctx.drawItem(icon[i], hx + ipad + 2, ry + (rowH - islot) / 2 + 2);
        }
        ctx.draw();

        // ── PASSE 3 : textes ──
        for (int i = first; i <= last; i++) {
            KitsDataPayload.Entry k = kits.get(i);
            int ry = listTop - (int) scroll + i * rowStep;
            long rem = readyAt[i] - now;
            boolean ready = !k.locked() && rem <= 0;

            int isz = 16, ipad = ICON_PAD, islot = isz + 4;
            int tx = hx + ipad + islot + 5;
            int bw = MathHelper.clamp((int) (rowW * 0.30f), 40, 104);
            int gs = Math.min(14, rowH - 8);
            // largeur de texte disponible : on retranche bouton + loupe, et les
            // deux pastilles ✎/✕ quand le staff les voit (sinon le nom passe dessous)
            int tw = (hx + rowW - bw - 4 - gs - 8) - tx - (canManage() ? 22 : 0);

            if (nameFitW[i] != tw) { nameFitW[i] = tw; nameFit[i] = clipText(nameText[i], tw); }
            if (descFitW[i] != tw) { descFitW[i] = tw; descFit[i] = clipText(descText[i], tw); }
            ctx.drawText(textRenderer, nameFit[i], tx, ry + 4, PLATE_CREAM, false);
            if (rowH >= 34 && !descText[i].getString().isEmpty()) {
                ctx.drawText(textRenderer, descFit[i], tx, ry + 14, PLATE_SOFT, false);
            }
            // ligne d'état : cooldown vivant, ou permission manquante
            int stateY = rowH >= 34 ? ry + rowH - 12 : ry + 14;
            if (k.locked()) {
                ctx.drawText(textRenderer, lockedLabel, tx, stateY, LOCKED, false);
            } else {
                ctx.drawText(textRenderer, cooldownText(i, rem), tx, stateY,
                        ready ? READY : WAITING, false);
            }

            // libellé du bouton
            int bh = Math.max(9, Math.round(bw * (BTN_H / (float) BTN_W)));
            int bx = hx + rowW - bw - 4, by = ry + (rowH - bh) / 2;
            fit(ctx, claimLabel, bx, by, bw, bh, ready ? BTN_INK : BTN_DIM);
            // glyphe de la loupe
            int gx = bx - gs - 4, gy = ry + (rowH - gs) / 2;
            HarborLayout.label(ctx, textRenderer, glyphLoupe, gx, gy, gs, gs, PLATE_CREAM);
            if (canManage()) {
                int mc = 8, my2 = ry + 2;
                HarborLayout.label(ctx, textRenderer, glyphEdit, gx - mc * 2 - 6, my2, mc, mc, PLATE_CREAM);
                HarborLayout.label(ctx, textRenderer, glyphDel, gx - mc - 3, my2, mc, mc, PLATE_CREAM);
            }
        }
        ctx.disableScissor();

        // ── barre de défilement fine, à droite de la liste (absente si tout tient)
        if (bar) {
            int sx = hx + hw - barW;
            float frac = viewH / (float) total;
            float thumbH = Math.max(12, viewH * frac);
            float pos = scroll / maxScroll;
            HarborShaders.rrect(ctx, sx, listTop, barW, viewH, barW / 2f, TRACK);
            HarborShaders.rrect(ctx, sx, listTop + (viewH - thumbH) * pos, barW, thumbH, barW / 2f, THUMB);
        }

        // ── LA LOUPE : panneau superposé, borné à la carte ──
        if (magnified >= 0 && magnified < kits.size()) {
            drawMagnifier(ctx, kits.get(magnified), hx, listTop, hw, viewH, mouseX, mouseY);
        }

        super.render(ctx, mouseX, mouseY, delta);

        // ── wordmark « KITS » : EN DERNIER, par-dessus tout le contenu ──
        drawWordmark(ctx, dx, dy, dw, dh, s);

        // ── infobulle vanilla de l'item survolé : tout à la fin, hors scissor ──
        if (tooltipStack != null && !tooltipStack.isEmpty()) {
            ctx.drawItemTooltip(textRenderer, tooltipStack, mouseX, mouseY);
        }
    }

    /** re-blit de la bande haute du PNG (cadre + wordmark graffiti), dessinée
     *  APRÈS tout le contenu : le logo ne peut plus jamais être recouvert. */
    private void drawWordmark(DrawContext ctx, int dx, int dy, int dw, int dh, float s) {
        int stripH = (int) (CONTENT_T * s);
        ctx.drawTexture(TEX_PANEL, dx, dy, dw, stripH,
                0, 0, IMG_W, (int) CONTENT_T, IMG_W, IMG_H);
    }

    // ── panneau de la loupe : le contenu du kit, grille d'items + quantités ──
    private void drawMagnifier(DrawContext ctx, KitsDataPayload.Entry k,
                               int lx, int ly, int lw, int lh, int mouseX, int mouseY) {
        List<ItemStack> items = k.items();
        int cell = 18, gap = 2;
        int cols = MathHelper.clamp((lw - 12) / (cell + gap), 1, 9);
        int rows = Math.max(1, (items.size() + cols - 1) / cols);
        int gridW = cols * (cell + gap) - gap;
        int gridH = rows * (cell + gap) - gap;

        int ow = Math.min(lw, gridW + 14);
        int oh = Math.min(lh, gridH + 30);
        int ox = lx + (lw - ow) / 2, oy = ly + (lh - oh) / 2;
        overlayRect = new int[]{ox, oy, ox + ow, oy + oh, 0};

        // voile sur la liste + plaque : le panneau ne dépasse jamais de la fenêtre
        ctx.fill(lx, ly, lx + lw, ly + lh, 0x99061F19);
        ctx.drawTexture(TEX_SHADOW, ox, oy, ow, oh, 0, 0, SHADOW_W, SHADOW_H, SHADOW_W, SHADOW_H);
        HarborShaders.outline(ctx, ox, oy, ow, oh, 6, 1.2f, 0xAA2AA88C);

        int gx = ox + (ow - gridW) / 2, gy = oy + 22;
        // PASSE formes : les cases
        for (int i = 0; i < items.size() && i < cols * rows; i++) {
            int cx = gx + (i % cols) * (cell + gap), cy = gy + (i / cols) * (cell + gap);
            if (cy + cell > oy + oh - 3) break;
            HarborShaders.rrect(ctx, cx, cy, cell, cell, 3, 0x4400121E);
        }
        // PASSE items
        ctx.draw();
        for (int i = 0; i < items.size() && i < cols * rows; i++) {
            int cx = gx + (i % cols) * (cell + gap), cy = gy + (i / cols) * (cell + gap);
            if (cy + cell > oy + oh - 3) break;
            ctx.drawItem(items.get(i), cx + 1, cy + 1);
            if (HarborLayout.hit(mouseX, mouseY, cx, cy, cell, cell)) tooltipStack = items.get(i);
        }
        ctx.draw();
        // PASSE textes : quantités + titre
        for (int i = 0; i < items.size() && i < cols * rows; i++) {
            int cx = gx + (i % cols) * (cell + gap), cy = gy + (i / cols) * (cell + gap);
            if (cy + cell > oy + oh - 3) break;
            ctx.drawItemInSlot(textRenderer, items.get(i), cx + 1, cy + 1);
        }
        HarborLayout.label(ctx, textRenderer,
                HarborUi.bold(t(clip(tr("harbor.ui.kits.contents", k.name().toUpperCase()), ow - 8))),
                ox, oy + 4, ow, 12, PLATE_CREAM);
        if (items.isEmpty()) {
            HarborLayout.label(ctx, textRenderer, t(tr("harbor.ui.kits.contents_empty")),
                    ox, gy, ow, cell, PLATE_SOFT);
        }
    }

    /** libellé centré et réduit pour tenir dans un bouton PNG. */
    private void fit(DrawContext ctx, Text label, int x, int y, int w, int h, int color) {
        float sc = Math.min(1f, (w - 8) / (float) Math.max(1, textRenderer.getWidth(label)));
        ctx.getMatrices().push();
        ctx.getMatrices().translate(x + w / 2f, y + h / 2f, 0);
        ctx.getMatrices().scale(sc, sc, 1f);
        ctx.drawText(textRenderer, label, -textRenderer.getWidth(label) / 2,
                -textRenderer.fontHeight / 2, color, false);
        ctx.getMatrices().pop();
    }

    // ══ ENTRÉES ═══════════════════════════════════════════════════════════

    @Override
    public boolean mouseScrolled(double mx, double my, double hAmount, double vAmount) {
        // molette ACTIVE seulement au-dessus de la liste, et jamais sous la loupe
        if (magnified < 0 && listRect != null
                && HarborLayout.hit(mx, my, listRect[0], listRect[1], listRect[2], listRect[3])) {
            scroll = MathHelper.clamp(scroll - (float) vAmount * rowStep * 0.7f, 0, maxScroll);
            return true;
        }
        return super.mouseScrolled(mx, my, hAmount, vAmount);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        // ── loupe ouverte : elle capte tout ; un clic dehors la referme ──
        if (magnified >= 0) {
            int[] z = zoneAt(loupeZones, mx, my);
            if (z != null && z[4] == magnified) { closeMagnifier(); return true; }
            if (!in(overlayRect, mx, my)) { closeMagnifier(); return true; }
            return true;
        }

        int[] z = zoneAt(loupeZones, mx, my);
        if (z != null) {
            magnified = z[4];
            sfx(gg.echelon.harbor.HarborSounds.UI_SELECT, 1.3f);
            return true;
        }
        z = zoneAt(claimZones, mx, my);
        if (z != null) {
            if (z[4] < 0) { sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 0.7f); return true; }
            sfx(gg.echelon.harbor.HarborSounds.UI_REWARD, 1.1f);
            ClientPlayNetworking.send(new KitClaimPayload(data.kits().get(z[4]).name()));
            return true;
        }
        if (canManage()) {
            z = zoneAt(editZones, mx, my);
            if (z != null) {
                sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.2f);
                ClientPlayNetworking.send(new KitManagePayload((byte) 1, data.kits().get(z[4]).name()));
                return true;
            }
            z = zoneAt(delZones, mx, my);
            if (z != null) {
                sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 0.8f);
                ClientPlayNetworking.send(new KitManagePayload((byte) 2, data.kits().get(z[4]).name()));
                return true;
            }
            if (in(createZone, mx, my) && newNameField != null) {
                String n = newNameField.getText().trim();
                if (!n.isEmpty()) {
                    sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.3f);
                    ClientPlayNetworking.send(new KitManagePayload((byte) 1, n));
                }
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == 256 && magnified >= 0) {   // Échap referme d'abord la loupe
            closeMagnifier();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private void closeMagnifier() {
        magnified = -1;
        sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 0.9f);
    }

    // ── utilitaires ───────────────────────────────────────────────────────

    private static int[] zoneAt(List<int[]> zones, double mx, double my) {
        for (int[] z : zones) if (in(z, mx, my)) return z;
        return null;
    }

    private static boolean in(int[] z, double mx, double my) {
        return z != null && mx >= z[0] && mx <= z[2] && my >= z[1] && my <= z[3];
    }

    /** tronque un libellé variable à {@code maxW} px avec « … » (fonte smooth). */
    private String clip(String s, int maxW) {
        if (maxW <= 0 || textRenderer.getWidth(t(s)) <= maxW) return s;
        StringBuilder sb = new StringBuilder(s);
        while (sb.length() > 1 && textRenderer.getWidth(t(sb + "…")) > maxW)
            sb.setLength(sb.length() - 1);
        return sb + "…";
    }

    /** version « Text » : ne réalloue QUE si le texte déborde réellement. */
    private Text clipText(Text src, int maxW) {
        if (maxW <= 0 || textRenderer.getWidth(src) <= maxW) return src;
        return Text.literal(clip(src.getString(), maxW)).setStyle(src.getStyle());
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }
}
