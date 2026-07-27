package gg.echelon.harbor.client;

import gg.echelon.harbor.game.CoinZ;
import gg.echelon.harbor.game.Gold;
import gg.echelon.harbor.network.CoinzSendPayload;
import gg.echelon.harbor.network.CoinzUiPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.util.List;

import static gg.echelon.harbor.client.HarborUi.t;
import static gg.echelon.harbor.client.HarborUi.tr;

/**
 * /coinz — LE PORTEFEUILLE. Même exception DA assumée que {@link RaftScreen},
 * {@link LotoScreen} et {@link KitsScreen} : le panneau est un PNG de la
 * direction ({@code textures/gui/coinz/coinz.png}, format PAYSAGE), les plaques
 * de ligne sont {@code shadow.png} au ratio natif, et tout le reste (textes,
 * boutons, surbrillances) sort du kit HarborUi / HarborShaders.
 *
 * <p><b>Mesures du PNG</b> (scan alpha + couleur, pas d'estimation) :
 * image 3731×1981 ; cadre navy {@code #0E2845} de 20 px sur x=241..3341 et
 * y=285..1980 ; aire de contenu violette {@code #B266FF} à partir de x≈309 /
 * y≈353 (un liseré clair {@code #C287FF} occupe l'entre-deux). Le wordmark
 * graffiti « COINZ » démarre à y=13 <i>au-dessus</i> du cadre et <b>plonge sur
 * la carte jusqu'à y=555</b> (colonne x=1946, la pointe du diamant), sur la
 * bande x≈1290..2285. D'où {@link #CONTENT_T} = 575 : rien ne se dessine
 * au-dessus.</p>
 *
 * <p><b>Protection du wordmark</b> : il est cuit dans le PNG, donc invisible au
 * moteur. Comme sur {@link KitsScreen}, on re-blitte la bande haute du PNG
 * (0..CONTENT_T) <b>en tout dernier</b>, après le contenu ET après
 * {@code super.render()} — le logo ne peut plus jamais être recouvert, même par
 * un champ de saisie ou une infobulle de widget.</p>
 *
 * <p>Contenu : solde en grand, classement défilant strictement découpé
 * ({@code enableScissor}) avec ta ligne épinglée, formulaire d'envoi (qui passe
 * par la logique de {@code Economy.pay} côté serveur — tout est revérifié
 * là-bas) et un encart « comment en gagner ».</p>
 */
public class CoinzScreen extends Screen {

    // ── ASSETS ────────────────────────────────────────────────────────────
    private static final Identifier TEX_PANEL = Identifier.of("harbor", "textures/gui/coinz/coinz.png");
    private static final Identifier TEX_SHADOW = Identifier.of("harbor", "textures/gui/harbor/shadow.png");

    /** dimensions natives des PNG (mesurées, ne pas ré-estimer). */
    private static final int IMG_W = 3731, IMG_H = 1981;
    private static final int SHADOW_W = 1194, SHADOW_H = 648;

    /** carte intérieure de coinz.png, en pixels SOURCE (bord navy exclu). */
    private static final float CARD_L = 310, CARD_R = 3272, CARD_B = 1950;
    /** descente réelle du wordmark sur la carte (mesurée : 555) + marge. */
    private static final float CONTENT_T = 575;

    // ── encres ────────────────────────────────────────────────────────────
    private static final int INK_NAVY = 0xFF122A46;      // texte sur le violet
    private static final int INK_SOFT = 0xB3122A46;      // secondaire sur le violet
    private static final int PLATE_CREAM = 0xFFF4F0FF;   // texte sur une plaque shadow
    private static final int PLATE_SOFT = 0xCCCDBFE6;    // secondaire sur plaque
    /** OR (vedette de l'écran) et LILAS premium (encart CoinZ) — jamais confondus. */
    private static final int GOLD = 0xFF000000 | Gold.COLOR;
    private static final int LILAC = 0xFF000000 | CoinZ.GOLD;   // CoinZ.GOLD = lilas premium désormais
    private static final int OK = 0xFF6BE8A2;
    private static final int BAD = 0xFFE08A7E;
    private static final int TRACK = 0x33122A46;
    private static final int THUMB = 0xCC122A46;
    private static final int FIELD_BG = 0x4400121E;
    private static final int SELF_TINT = 0x552AA88C;
    private static final int SELF_LINE = 0xAA6BE8A2;

    // ── état serveur ──────────────────────────────────────────────────────
    private CoinzUiPayload data;

    // ── caches (zéro allocation par frame) ────────────────────────────────
    private Text balanceText;        // « ⛃ 12 500 »
    private long balanceKey = Long.MIN_VALUE;
    private Text rankText;
    private int rankKey = Integer.MIN_VALUE;
    private Text[] rowRank = new Text[0], rowName = new Text[0], rowAmount = new Text[0];
    /** versions tronquées « … » + largeur pour laquelle elles ont été calculées :
     *  recalculées seulement si la mise en page change, jamais par frame. */
    private Text[] rowNameFit = new Text[0];
    private int[] rowNameFitW = new int[0];
    private Text[] earnFit = new Text[0];
    private int earnFitW = -1;
    private Text feedback, feedbackFit;
    private boolean feedbackOk;
    private int feedbackFitW = -1;
    /** encart CoinZ premium : « ❖ 1 250 CoinZ » (lilas). */
    private Text premiumText;
    private long premiumKey = Long.MIN_VALUE;
    private Text selfName, selfNameFit;
    private int selfNameFitW = -1;
    private Text lblBalance, lblRanking, lblSend, lblEarn, lblButton,
            lblEmpty, lblLoading, lblYou, phName, phAmount;
    private Text[] earnLines = new Text[0];

    // ── animation / défilement ────────────────────────────────────────────
    private long openedAt;
    private boolean opened;
    private float scroll, maxScroll;
    private int rowStep = 17;

    // ── zones cliquables recalculées à chaque frame ───────────────────────
    private int[] sendZone;          // {x, y, x2, y2}
    private int[] listRect;          // {x, y, w, h}

    private TextFieldWidget nameField, amountField;

    public CoinzScreen(CoinzUiPayload data) {
        super(Text.translatable("harbor.ui.coinz.title"));
        apply(data);
    }

    /** rafraîchi par le serveur après chaque envoi. */
    public void update(CoinzUiPayload d) {
        boolean wasOk = d != null && d.feedbackOk();
        apply(d);
        if (wasOk) {
            sfx(gg.echelon.harbor.HarborSounds.UI_REWARD, 1.2f);
            if (amountField != null) amountField.setText("");
        }
    }

    // ══ CACHES ════════════════════════════════════════════════════════════

    /** reconstruit TOUS les caches. Appelé uniquement à la réception d'un
     *  payload — jamais pendant le rendu. */
    private void apply(CoinzUiPayload d) {
        this.data = d;
        int n = d == null ? 0 : d.top().size();
        rowRank = new Text[n];
        rowName = new Text[n];
        rowAmount = new Text[n];
        rowNameFit = new Text[n];
        rowNameFitW = new int[n];
        for (int i = 0; i < n; i++) {
            rowNameFitW[i] = -1;
            CoinzUiPayload.Entry e = d.top().get(i);
            rowRank[i] = HarborUi.bold(t("#" + (i + 1)));
            rowName[i] = e.self() ? HarborUi.bold(t(e.name())) : t(e.name());
            rowAmount[i] = HarborUi.bold(t(Gold.format(e.amount()) + " " + Gold.SYMBOL));
        }
        balanceKey = Long.MIN_VALUE;   // force un recalcul du gros solde
        rankKey = Integer.MIN_VALUE;
        premiumKey = Long.MIN_VALUE;   // et de l'encart CoinZ premium
        setFeedback(d != null && !d.feedbackKey().isEmpty()
                ? t(tr(d.feedbackKey(), d.feedbackArg())) : null,
                d != null && d.feedbackOk());
    }

    private void setFeedback(Text f, boolean ok) {
        feedback = f;
        feedbackOk = ok;
        feedbackFit = null;
        feedbackFitW = -1;
    }

    /** libellés constants : construits UNE fois, jamais dans la boucle de rendu. */
    private void buildLabels() {
        if (lblBalance != null) return;
        lblBalance = HarborUi.bold(t(tr("harbor.ui.coinz.balance")));
        lblRanking = HarborUi.bold(t(tr("harbor.ui.coinz.ranking")));
        lblSend = HarborUi.bold(t(tr("harbor.ui.coinz.send")));
        lblEarn = HarborUi.bold(t(tr("harbor.ui.coinz.earn")));
        lblButton = t(tr("harbor.ui.coinz.send_btn"));
        lblEmpty = t(tr("harbor.ui.coinz.empty"));
        lblLoading = t(tr("harbor.ui.coinz.loading"));
        lblYou = HarborUi.bold(t(tr("harbor.ui.coinz.you")));
        phName = t(tr("harbor.ui.coinz.ph_name"));
        phAmount = t(tr("harbor.ui.coinz.ph_amount"));
        // encart PREMIUM : comment obtenir des CoinZ (boutique web, votes)
        earnLines = new Text[]{
                t("• " + tr("harbor.ui.coinz.earn.shop")),
                t("• " + tr("harbor.ui.coinz.earn.vote")),
        };
    }

    // ══ CYCLE DE VIE ══════════════════════════════════════════════════════

    @Override
    protected void init() {
        buildLabels();
        if (openedAt == 0) openedAt = Util.getMeasuringTimeMs();
        if (!opened) {
            opened = true;
            sfx(gg.echelon.harbor.HarborSounds.UI_FOLDER_OPEN, 1.0f);
        }
        String keepName = nameField == null ? "" : nameField.getText();
        String keepAmount = amountField == null ? "" : amountField.getText();

        nameField = new TextFieldWidget(textRenderer, 0, 0, 80, 12, Text.literal(""));
        nameField.setPlaceholder(phName.copy().styled(st -> st.withColor(0x9A8BB8)));
        nameField.setDrawsBackground(false);
        nameField.setMaxLength(16);
        nameField.setEditableColor(PLATE_CREAM);
        nameField.setText(keepName);
        addDrawableChild(nameField);

        amountField = new TextFieldWidget(textRenderer, 0, 0, 44, 12, Text.literal(""));
        amountField.setPlaceholder(phAmount.copy().styled(st -> st.withColor(0x9A8BB8)));
        amountField.setDrawsBackground(false);
        amountField.setMaxLength(10);
        amountField.setEditableColor(PLATE_CREAM);
        // le client ne DOIT pas pouvoir composer autre chose qu'un entier ; le
        // serveur revérifie de toute façon (voir CoinZCommands.handleSend).
        amountField.setTextPredicate(s -> s.isEmpty() || s.matches("\\d{1,10}"));
        amountField.setText(keepAmount);
        addDrawableChild(amountField);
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

        // ── panneau coinz.png centré, ratio préservé. RÈGLE PARTAGÉE avec
        // RaftScreen / LotoScreen / KitsScreen (mêmes deux fractions). ──
        float s = Math.min(0.84f * height / IMG_H, 0.90f * width / IMG_W);
        int dw = (int) (IMG_W * s), dh = (int) (IMG_H * s);
        int dx = (width - dw) / 2, dy = (int) ((height - dh) * 0.5f);
        ctx.drawTexture(TEX_PANEL, dx, dy, dw, dh, 0, 0, IMG_W, IMG_H, IMG_W, IMG_H);

        // carte intérieure, en coordonnées écran (dérivée des mesures source)
        int ix = dx + (int) (CARD_L * s);
        int iw = (int) ((CARD_R - CARD_L) * s);
        int contentTop = dy + (int) (CONTENT_T * s);
        int contentBot = dy + (int) (CARD_B * s);
        int pad = Math.max(4, iw / 60);

        int cx = ix + pad, cw = iw - pad * 2;
        int top = contentTop, bot = contentBot - pad;
        int colGap = Math.max(5, cw / 40);
        int leftW = (int) (cw * 0.44f);
        int rightX = cx + leftW + colGap, rightW = cw - leftW - colGap;

        sendZone = null;
        listRect = null;

        // ── chargement : rien d'autre à dessiner ──
        if (data == null) {
            hideFields();
            HarborLayout.label(ctx, textRenderer, lblLoading, cx, top, cw, bot - top, INK_SOFT);
            super.render(ctx, mouseX, mouseY, delta);
            drawWordmark(ctx, dx, dy, dw, s);
            return;
        }

        // ══ COLONNE GAUCHE : solde, envoi, sources ═════════════════════════
        int y = top;

        // plaque du solde
        int balH = Math.max(26, (int) (leftW * 0.24f));
        // plaque du formulaire d'envoi : titre + 2 rangées de 12 px
        int fieldH = 12;
        int formH = 10 + fieldH * 2 + 6 + 10;
        int earnTop = y + balH + 6 + formH + 6;
        int earnH = Math.max(0, bot - earnTop);

        int fx = cx + 5, fw = leftW - 10;
        int r1y = y + balH + 6 + 10;
        int r2y = r1y + fieldH + 3;
        int btnW = Math.min(52, fw / 2);
        int amtW = fw - btnW - 4;

        // positions des champs (les widgets sont dessinés par super.render)
        nameField.setX(fx + 4); nameField.setY(r1y + 2);
        nameField.setWidth(fw - 8);
        amountField.setX(fx + 4); amountField.setY(r2y + 2);
        amountField.setWidth(amtW - 8);
        nameField.visible = amountField.visible = true;

        boolean sendHot = HarborLayout.hit(mouseX, mouseY, fx + amtW + 4, r2y, btnW, fieldH);
        sendZone = new int[]{fx + amtW + 4, r2y, fx + amtW + 4 + btnW, r2y + fieldH};

        // ══ COLONNE DROITE : classement ════════════════════════════════════
        int rTop = top + 11;
        int selfRowH = 15;
        int listBot = bot - selfRowH - 3;
        int viewH = Math.max(0, listBot - rTop);
        listRect = new int[]{rightX, rTop, rightW, viewH};

        List<CoinzUiPayload.Entry> rows = data.top();
        int rowH = 15;
        rowStep = rowH + 2;
        int total = rows.isEmpty() ? 0 : rows.size() * rowStep - 2;
        maxScroll = Math.max(0, total - viewH);
        scroll = MathHelper.clamp(scroll, 0, maxScroll);
        boolean bar = maxScroll > 0;
        int barW = bar ? 3 : 0;
        int rowW = rightW - (bar ? barW + 3 : 0);

        // ── PASSE 1 : formes et textures ───────────────────────────────────
        ctx.drawTexture(TEX_SHADOW, cx, y, leftW, balH, 0, 0, SHADOW_W, SHADOW_H, SHADOW_W, SHADOW_H);
        ctx.drawTexture(TEX_SHADOW, cx, y + balH + 6, leftW, formH, 0, 0, SHADOW_W, SHADOW_H, SHADOW_W, SHADOW_H);
        HarborShaders.rrect(ctx, fx, r1y, fw, fieldH, 3, FIELD_BG);
        HarborShaders.rrect(ctx, fx, r2y, amtW, fieldH, 3, FIELD_BG);
        HarborLayout.button(ctx, textRenderer, fx + amtW + 4, r2y, btnW, fieldH,
                lblButton, sendHot, true, HarborLayout.GOLD);
        if (earnH >= 26) {
            ctx.drawTexture(TEX_SHADOW, cx, earnTop, leftW, earnH, 0, 0, SHADOW_W, SHADOW_H, SHADOW_W, SHADOW_H);
        }

        // ligne « TOI », épinglée : visible même hors du top affiché
        ctx.drawTexture(TEX_SHADOW, rightX, bot - selfRowH, rowW, selfRowH,
                0, 0, SHADOW_W, SHADOW_H, SHADOW_W, SHADOW_H);
        HarborShaders.rrect(ctx, rightX, bot - selfRowH, rowW, selfRowH, 4, SELF_TINT);
        HarborShaders.outline(ctx, rightX, bot - selfRowH, rowW, selfRowH, 4, 1.0f, SELF_LINE);

        int first = 0, last = -1;
        if (!rows.isEmpty() && viewH > 0) {
            // ══ CLIPPING STRICT : aucune ligne ne sort de la fenêtre ══
            ctx.enableScissor(rightX, rTop, rightX + rightW, rTop + viewH);
            first = MathHelper.clamp((int) (scroll / rowStep), 0, rows.size() - 1);
            last = MathHelper.clamp((int) ((scroll + viewH) / rowStep), 0, rows.size() - 1);
            for (int i = first; i <= last; i++) {
                int ry = rTop - (int) scroll + i * rowStep;
                ctx.drawTexture(TEX_SHADOW, rightX, ry, rowW, rowH, 0, 0, SHADOW_W, SHADOW_H, SHADOW_W, SHADOW_H);
                if (rows.get(i).self()) {
                    HarborShaders.rrect(ctx, rightX, ry, rowW, rowH, 4, SELF_TINT);
                    HarborShaders.outline(ctx, rightX, ry, rowW, rowH, 4, 1.0f, SELF_LINE);
                }
            }
            ctx.disableScissor();
        }

        // ── flush obligatoire entre les passes (cf. BuildToolScreen) ───────
        ctx.draw();

        // ── PASSE 2 : textes ───────────────────────────────────────────────
        // solde
        HarborLayout.left(ctx, textRenderer, lblBalance, cx + 6, y + 2, 9, PLATE_SOFT);
        if (balanceKey != data.balance()) {
            balanceKey = data.balance();
            balanceText = HarborUi.bold(t(Gold.SYMBOL + " " + Gold.format(data.balance())));
        }
        drawScaled(ctx, balanceText, cx + 6, y + 12, leftW - 12, 1.7f, GOLD);
        if (rankKey != data.rank()) {
            rankKey = data.rank();
            rankText = t(data.rank() > 0 ? tr("harbor.ui.coinz.rank", data.rank()) : tr("harbor.ui.coinz.norank"));
        }
        HarborLayout.right(ctx, textRenderer, rankText, cx + leftW - 6, y + 2, 9, PLATE_SOFT);

        // envoi
        HarborLayout.left(ctx, textRenderer, lblSend, cx + 6, y + balH + 6, 10, PLATE_SOFT);
        if (feedback != null) {
            if (feedbackFitW != fw) { feedbackFitW = fw; feedbackFit = clipText(feedback, fw); }
            HarborLayout.left(ctx, textRenderer, feedbackFit,
                    fx, r2y + fieldH, 10, feedbackOk ? OK : BAD);
        }

        // encart COINZ — PREMIUM : solde ❖ lilas + comment en obtenir
        if (earnH >= 26) {
            HarborLayout.left(ctx, textRenderer, lblEarn, cx + 6, earnTop + 1, 10, PLATE_SOFT);
            if (premiumKey != data.coinz()) {
                premiumKey = data.coinz();
                premiumText = HarborUi.bold(t(CoinZ.SYMBOL + " " + CoinZ.format(data.coinz()) + " CoinZ"));
            }
            HarborLayout.left(ctx, textRenderer, premiumText, cx + 6, earnTop + 11, 10, LILAC);
            int ew = leftW - 12;
            if (earnFitW != ew) {
                earnFitW = ew;
                earnFit = new Text[earnLines.length];
                for (int i = 0; i < earnLines.length; i++) earnFit[i] = clipText(earnLines[i], ew);
            }
            int ly = earnTop + 22;
            for (Text line : earnFit) {
                if (ly + 9 > earnTop + earnH - 1) break;
                ctx.drawText(textRenderer, line, cx + 6, ly, PLATE_CREAM, false);
                ly += 9;
            }
        }

        // classement
        HarborLayout.left(ctx, textRenderer, lblRanking, rightX, top, 10, INK_NAVY);
        if (rows.isEmpty()) {
            HarborLayout.label(ctx, textRenderer, lblEmpty, rightX, rTop, rightW, viewH, INK_SOFT);
        } else if (viewH > 0) {
            ctx.enableScissor(rightX, rTop, rightX + rightW, rTop + viewH);
            for (int i = first; i <= last; i++) {
                int ry = rTop - (int) scroll + i * rowStep;
                int nw = rowW - 18 - textRenderer.getWidth(rowAmount[i]) - 12;
                if (rowNameFitW[i] != nw) { rowNameFitW[i] = nw; rowNameFit[i] = clipText(rowName[i], nw); }
                drawRow(ctx, rowRank[i], rowNameFit[i], rowAmount[i], rightX, ry, rowW, rowH,
                        i < 3 ? GOLD : PLATE_SOFT);
            }
            ctx.disableScissor();
        }

        // ligne « TOI » épinglée — toujours visible, même hors du top affiché
        if (selfName == null && client != null && client.player != null) {
            selfName = HarborUi.bold(t(client.player.getGameProfile().getName()));
            selfNameFitW = -1;
        }
        if (selfName != null) {
            int nw = rowW - 18 - textRenderer.getWidth(balanceText) - 12;
            if (selfNameFitW != nw) { selfNameFitW = nw; selfNameFit = clipText(selfName, nw); }
            drawRow(ctx, lblYou, selfNameFit, balanceText, rightX, bot - selfRowH, rowW, selfRowH, OK);
        }

        // ── barre de défilement fine ──
        if (bar) {
            int sx = rightX + rightW - barW;
            float frac = viewH / (float) total;
            float thumbH = Math.max(10, viewH * frac);
            float pos = scroll / maxScroll;
            HarborShaders.rrect(ctx, sx, rTop, barW, viewH, barW / 2f, TRACK);
            HarborShaders.rrect(ctx, sx, rTop + (viewH - thumbH) * pos, barW, thumbH, barW / 2f, THUMB);
        }

        super.render(ctx, mouseX, mouseY, delta);

        // ── wordmark « COINZ » : EN DERNIER, par-dessus tout le contenu ──
        drawWordmark(ctx, dx, dy, dw, s);
    }

    /** re-blit de la bande haute du PNG (cadre + wordmark graffiti), dessinée
     *  APRÈS tout le contenu : le logo ne peut plus jamais être recouvert. */
    private void drawWordmark(DrawContext ctx, int dx, int dy, int dw, float s) {
        int stripH = (int) (CONTENT_T * s);
        ctx.drawTexture(TEX_PANEL, dx, dy, dw, stripH,
                0, 0, IMG_W, (int) CONTENT_T, IMG_W, IMG_H);
    }

    /** une ligne de classement : rang · pseudo (déjà tronqué) · montant à droite. */
    private void drawRow(DrawContext ctx, Text rank, Text name, Text amount,
                         int x, int y, int w, int h, int rankColor) {
        HarborLayout.left(ctx, textRenderer, rank, x + 4, y, h, rankColor);
        HarborLayout.left(ctx, textRenderer, name, x + 4 + 18, y, h, PLATE_CREAM);
        HarborLayout.right(ctx, textRenderer, amount, x + w - 4, y, h, GOLD);
    }

    /** texte agrandi (le gros solde), borné en largeur pour ne jamais déborder. */
    private void drawScaled(DrawContext ctx, Text txt, int x, int y, int maxW, float scale, int color) {
        int tw = textRenderer.getWidth(txt);
        float sc = Math.min(scale, maxW / (float) Math.max(1, tw));
        ctx.getMatrices().push();
        ctx.getMatrices().translate(x, y, 0);
        ctx.getMatrices().scale(sc, sc, 1f);
        ctx.drawText(textRenderer, txt, 0, 0, color, false);
        ctx.getMatrices().pop();
    }

    private void hideFields() {
        if (nameField != null) nameField.visible = false;
        if (amountField != null) amountField.visible = false;
    }

    // ══ ENTRÉES ═══════════════════════════════════════════════════════════

    @Override
    public boolean mouseScrolled(double mx, double my, double hAmount, double vAmount) {
        if (listRect != null && HarborLayout.hit(mx, my, listRect[0], listRect[1], listRect[2], listRect[3])) {
            scroll = MathHelper.clamp(scroll - (float) vAmount * rowStep * 0.9f, 0, maxScroll);
            return true;
        }
        return super.mouseScrolled(mx, my, hAmount, vAmount);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (sendZone != null && mx >= sendZone[0] && mx <= sendZone[2]
                && my >= sendZone[1] && my <= sendZone[3]) {
            submit();
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if ((keyCode == 257 || keyCode == 335)      // Entrée / Entrée du pavé
                && (nameField != null && nameField.isFocused()
                || amountField != null && amountField.isFocused())) {
            submit();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    /** envoie la demande. AUCUNE décision n'est prise ici : le serveur revérifie
     *  destinataire, montant et solde (CoinZCommands.handleSend → Economy.pay). */
    private void submit() {
        if (nameField == null || amountField == null) return;
        String name = nameField.getText().trim();
        String amt = amountField.getText().trim();
        long n;
        try { n = Long.parseLong(amt); } catch (NumberFormatException e) { n = 0; }
        if (name.isEmpty() || n <= 0) {
            sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 0.7f);
            setFeedback(t(tr("harbor.ui.coinz.fb.amount")), false);
            return;
        }
        sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.2f);
        ClientPlayNetworking.send(new CoinzSendPayload(name, n));
    }

    // ── utilitaires ───────────────────────────────────────────────────────

    /** tronque un libellé à {@code maxW} px avec « … ». Ne réalloue QUE s'il
     *  déborde réellement (le cas courant ne coûte rien). */
    private Text clipText(Text src, int maxW) {
        if (maxW <= 0 || textRenderer.getWidth(src) <= maxW) return src;
        String s = src.getString();
        StringBuilder sb = new StringBuilder(s);
        while (sb.length() > 1 && textRenderer.getWidth(t(sb + "…")) > maxW)
            sb.setLength(sb.length() - 1);
        return Text.literal(sb + "…").setStyle(src.getStyle());
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }
}
