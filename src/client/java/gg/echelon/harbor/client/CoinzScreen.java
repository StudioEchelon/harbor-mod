package gg.echelon.harbor.client;

import gg.echelon.harbor.game.CoinZ;
import gg.echelon.harbor.game.Gold;
import gg.echelon.harbor.game.PremiumShop;
import gg.echelon.harbor.network.CoinzSendPayload;
import gg.echelon.harbor.network.CoinzUiPayload;
import gg.echelon.harbor.network.PremiumShopBuyPayload;
import gg.echelon.harbor.network.PremiumShopUiPayload;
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
 * /coinz — LE PORTEFEUILLE. Identité CoinZ MÉTAL : le panneau n'est plus le PNG
 * violet (coinz.png retiré de l'écran), c'est un habillage vectoriel sombre
 * (HarborShaders : cadre navy + carte charbon) sur lequel se détache le
 * wordmark métal argenté {@code textures/gui/coinz/wordmark_metal.png} — le
 * métal est CLAIR, il ne se pose que sur du sombre. Les plaques de ligne
 * restent {@code shadow.png} au ratio natif, et tout le reste (textes, boutons,
 * surbrillances) sort du kit HarborUi / HarborShaders.
 *
 * <p><b>Mesures</b> : la géométrie (3731×1981, carte x=310..3272 / y≤1950,
 * contenu sous y=575) est conservée du panneau historique pour ne pas toucher
 * la mise en page. {@code wordmark_metal.png} fait 1024×1024 avec de grosses
 * marges transparentes : sa boîte OPAQUE mesurée (scan alpha, pas d'estimation)
 * est <b>x=34..990, y=282..824</b> → UV 34,282 taille 956×542 (ratio ≈ 1,764),
 * pièce à clé du coin haut-droit incluse. On ne blitte QUE cette boîte, centrée
 * dans la bande haute (0..{@link #CONTENT_T}).</p>
 *
 * <p><b>Règle du wordmark</b> : blitté <b>en tout dernier</b>, après le contenu
 * ET après {@code super.render()} — il ne peut jamais être recouvert, même par
 * un champ de saisie ou une infobulle de widget.</p>
 *
 * <p>Contenu : solde en grand, classement défilant strictement découpé
 * ({@code enableScissor}) avec ta ligne épinglée, formulaire d'envoi (qui passe
 * par la logique de {@code Economy.pay} côté serveur — tout est revérifié
 * là-bas), un encart « comment en gagner » et l'onglet BOUTIQUE (pavillons
 * Founder / VIP / VIP+ contre des CoinZ — cf. {@link PremiumShop}).</p>
 */
public class CoinzScreen extends Screen {

    // ── ASSETS ────────────────────────────────────────────────────────────
    private static final Identifier TEX_WORDMARK = Identifier.of("harbor", "textures/gui/coinz/wordmark_metal.png");
    private static final Identifier TEX_SHADOW = Identifier.of("harbor", "textures/gui/harbor/shadow.png");

    /** géométrie du panneau historique, conservée comme repère de layout. */
    private static final int IMG_W = 3731, IMG_H = 1981;
    private static final int SHADOW_W = 1194, SHADOW_H = 648;

    /** carte intérieure, en pixels SOURCE (bord navy exclu). */
    private static final float CARD_L = 310, CARD_R = 3272, CARD_B = 1950;
    /** haut historique du cadre (y=285) et de la carte (y=353), pixels SOURCE. */
    private static final float FRAME_T = 285, CARD_T = 353;
    /** bande réservée au wordmark métal : rien ne se dessine au-dessus. */
    private static final float CONTENT_T = 575;

    /** boîte OPAQUE de wordmark_metal.png (1024², scan alpha : x=34..990, y=282..824). */
    private static final int WM_U = 34, WM_V = 282, WM_UW = 956, WM_VH = 542, WM_TEX = 1024;

    // ── habillage vectoriel sombre (le métal est clair → fond sombre) ─────
    private static final int FRAME_NAVY = 0xFF0E2845;    // cadre (couleur du panneau historique)
    private static final int CARD_DARK = 0xFF101B2C;     // carte charbon-marine
    private static final int CARD_EDGE = 0x338FB4D9;     // liseré discret de la carte

    // ── encres ────────────────────────────────────────────────────────────
    private static final int INK_NAVY = 0xFFE7EDF5;      // texte principal sur la carte sombre
    private static final int INK_SOFT = 0xB3C6D2E2;      // secondaire sur la carte sombre
    private static final int PLATE_CREAM = 0xFFF4F0FF;   // texte sur une plaque shadow
    private static final int PLATE_SOFT = 0xCCCDBFE6;    // secondaire sur plaque
    /** OR (vedette de l'écran) et LILAS premium (encart CoinZ) — jamais confondus. */
    private static final int GOLD = 0xFF000000 | Gold.COLOR;
    private static final int LILAC = 0xFF000000 | CoinZ.GOLD;   // CoinZ.GOLD = lilas premium désormais
    private static final int OK = 0xFF6BE8A2;
    private static final int BAD = 0xFFE08A7E;
    private static final int TRACK = 0x33C6D2E2;
    private static final int THUMB = 0xCCC6D2E2;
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

    // ── zones cliquables : allouées UNE fois, mutées en place à chaque frame ──
    private final int[] sendZone = new int[4];          // {x, y, x2, y2}
    private final int[] listRect = new int[4];          // {x, y, w, h}

    // ── onglet BOUTIQUE premium (dépenser les CoinZ en grades) ────────────
    /** délai de la confirmation en deux clics (« ACHETER » → « SÛR ? »). */
    private static final long CONFIRM_MS = 4000;
    private boolean shopTab;
    private PremiumShopUiPayload shop;          // état serveur de l'onglet (null = pas encore reçu)
    private String confirmId;                   // offre en attente du 2e clic
    private long confirmAt;
    private final int[] tabWalletZone = new int[4], tabShopZone = new int[4];   // {x, y, w, h}
    private int[][] buyZones;                   // par offre : {x, y, w, h} — alloué une fois dans buildLabels()
    private Text lblTabWallet, lblTabShop, lblShopTitle, lblBuy, lblConfirm, lblOwned;
    private Text[] offerName = new Text[0], offerPrice = new Text[0];
    private Text shopBalText;
    private long shopBalKey = Long.MIN_VALUE;
    private Text statusFounder, statusVip, statusVipPlus;
    private Text shopFeedback, shopFeedbackFit;
    private boolean shopFeedbackOk;
    private int shopFeedbackFitW = -1;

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

    /** rafraîchi par le serveur : état de l'onglet BOUTIQUE (+ retour d'achat). */
    public void updateShop(PremiumShopUiPayload d) {
        shop = d;
        confirmId = null;
        shopBalKey = Long.MIN_VALUE;   // force le recalcul du solde ❖
        statusFounder = d == null ? null : statusLine("Founder", d.founderState(), d.founderExpiry());
        statusVip = d == null ? null : statusLine("VIP", d.vipState(), d.vipExpiry());
        statusVipPlus = d == null ? null : statusLine("VIP+", d.vipPlusState(), d.vipPlusExpiry());
        shopFeedback = d != null && !d.feedbackKey().isEmpty()
                ? t(tr(d.feedbackKey(), d.feedbackArg())) : null;
        shopFeedbackOk = d != null && d.feedbackOk();
        shopFeedbackFit = null;
        shopFeedbackFitW = -1;
        if (shopFeedbackOk) sfx(gg.echelon.harbor.HarborSounds.UI_REWARD, 1.2f);
    }

    /** « VIP : jusqu'au 12/08 » / « VIP+ : permanent » / « VIP : — ». */
    private Text statusLine(String label, byte state, long expiryMs) {
        String v = state == 2 ? tr("harbor.ui.pshop.perm")
                : state == 1 ? tr("harbor.ui.pshop.until",
                        new java.text.SimpleDateFormat("dd/MM").format(new java.util.Date(expiryMs)))
                : "—";
        return t(label + " : " + v);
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
        // onglet BOUTIQUE : libellés + catalogue (code partagé PremiumShop.OFFERS —
        // affichage seulement, le serveur re-vérifie prix et état à l'achat)
        lblTabWallet = t(tr("harbor.ui.pshop.tab_wallet"));
        lblTabShop = t(tr("harbor.ui.pshop.tab_shop"));
        lblShopTitle = HarborUi.bold(t(tr("harbor.ui.pshop.title")));
        lblBuy = t(tr("harbor.ui.pshop.buy"));
        lblConfirm = t(tr("harbor.ui.pshop.confirm"));
        lblOwned = t(tr("harbor.ui.pshop.owned"));
        int nOffers = PremiumShop.OFFERS.size();
        offerName = new Text[nOffers];
        offerPrice = new Text[nOffers];
        buyZones = new int[nOffers][];
        for (int i = 0; i < nOffers; i++) buyZones[i] = new int[4];
        for (int i = 0; i < nOffers; i++) {
            PremiumShop.Offer o = PremiumShop.OFFERS.get(i);
            String dur = o.days() == 0 ? tr("harbor.ui.pshop.perm") : tr("harbor.ui.pshop.days", o.days());
            offerName[i] = HarborUi.bold(t(o.groupLabel() + " " + dur));
            // le ❖ est remplacé par la pièce blittée en passe 1 (cf. CoinIcon)
            offerPrice[i] = t(CoinZ.format(o.price()));
        }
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
        nameField.setPlaceholder(phName.copy().styled(st -> st.withColor(0x7C8CA6)));
        nameField.setDrawsBackground(false);
        nameField.setMaxLength(16);
        nameField.setEditableColor(PLATE_CREAM);
        nameField.setText(keepName);
        addDrawableChild(nameField);

        amountField = new TextFieldWidget(textRenderer, 0, 0, 44, 12, Text.literal(""));
        amountField.setPlaceholder(phAmount.copy().styled(st -> st.withColor(0x7C8CA6)));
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

        // ── panneau VECTORIEL sombre centré, même gabarit que l'ancien PNG
        // (mêmes deux fractions que RaftScreen / LotoScreen / KitsScreen). ──
        float s = Math.min(0.84f * height / IMG_H, 0.90f * width / IMG_W);
        int dw = (int) (IMG_W * s), dh = (int) (IMG_H * s);
        int dx = (width - dw) / 2, dy = (int) ((height - dh) * 0.5f);
        // cadre navy (de FRAME_T au bas) + carte charbon + liseré discret —
        // le wordmark métal, clair, se détachera sur cette carte sombre.
        HarborShaders.rrect(ctx, dx + (int) ((CARD_L - 70) * s), dy + (int) (FRAME_T * s),
                (int) ((CARD_R - CARD_L + 140) * s), dh - (int) (FRAME_T * s), 26 * s, FRAME_NAVY);
        int cardX = dx + (int) (CARD_L * s), cardY = dy + (int) (CARD_T * s);
        int cardW = (int) ((CARD_R - CARD_L) * s), cardH = dy + (int) (CARD_B * s) - cardY;
        HarborShaders.rrect(ctx, cardX, cardY, cardW, cardH, 14 * s, CARD_DARK);
        HarborShaders.outline(ctx, cardX, cardY, cardW, cardH, 14 * s, 1.0f, CARD_EDGE);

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

        // ── barre d'onglets PORTEFEUILLE / BOUTIQUE ────────────────────────
        // (HarborLayout.button en « passe formes » : même tolérance que le
        // bouton ENVOYER du portefeuille, déjà dessiné avant le ctx.draw())
        int tabH = 13;
        int tabW = Math.min(96, (cw - 6) / 2);
        boolean hotTabW = HarborLayout.hit(mouseX, mouseY, cx, top, tabW, tabH);
        boolean hotTabS = HarborLayout.hit(mouseX, mouseY, cx + tabW + 6, top, tabW, tabH);
        tabWalletZone[0] = cx; tabWalletZone[1] = top; tabWalletZone[2] = tabW; tabWalletZone[3] = tabH;
        tabShopZone[0] = cx + tabW + 6; tabShopZone[1] = top; tabShopZone[2] = tabW; tabShopZone[3] = tabH;
        // l'onglet ACTIF est en couleur, l'inactif est éteint (mais cliquable)
        HarborLayout.button(ctx, textRenderer, cx, top, tabW, tabH,
                lblTabWallet, hotTabW, !shopTab, HarborLayout.GOLD);
        HarborLayout.button(ctx, textRenderer, cx + tabW + 6, top, tabW, tabH,
                lblTabShop, hotTabS, shopTab, LILAC);
        top += tabH + 6;

        // ── onglet BOUTIQUE : remplace tout le contenu du portefeuille ─────
        if (shopTab) {
            hideFields();
            renderShop(ctx, mouseX, mouseY, cx, cw, top, bot);
            super.render(ctx, mouseX, mouseY, delta);
            drawWordmark(ctx, dx, dy, dw, s);
            return;
        }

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
        sendZone[0] = fx + amtW + 4; sendZone[1] = r2y; sendZone[2] = fx + amtW + 4 + btnW; sendZone[3] = r2y + fieldH;

        // ══ COLONNE DROITE : classement ════════════════════════════════════
        int rTop = top + 11;
        int selfRowH = 15;
        int listBot = bot - selfRowH - 3;
        int viewH = Math.max(0, listBot - rTop);
        listRect[0] = rightX; listRect[1] = rTop; listRect[2] = rightW; listRect[3] = viewH;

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
            // pièce CoinZ du solde premium : c'est une TEXTURE, donc passe 1.
            // Le texte du montant est décalé de CoinIcon.ADVANCE en passe 2.
            CoinIcon.inline(ctx, cx + 6, earnTop + 11, 10);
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
                premiumText = HarborUi.bold(t(CoinZ.format(data.coinz()) + " CoinZ"));
            }
            HarborLayout.left(ctx, textRenderer, premiumText, cx + 6 + CoinIcon.ADVANCE, earnTop + 11, 10, LILAC);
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

    /** colonne d'affichage d'un pavillon : Founder (l'entrée de gamme) d'abord. */
    private static int shopCol(String group) {
        return "founder".equals(group) ? 0 : "vip".equals(group) ? 1 : 2;
    }

    /** rangée d'une offre dans sa colonne (OFFERS est trié par groupe). */
    private static int shopRow(int offerIdx) {
        int col = shopCol(PremiumShop.OFFERS.get(offerIdx).group());
        int row = 0;
        for (int j = offerIdx - 1; j >= 0 && shopCol(PremiumShop.OFFERS.get(j).group()) == col; j--) row++;
        return row;
    }

    /** état serveur (0/1/2) du pavillon d'une offre. */
    private byte shopState(String group) {
        return "founder".equals(group) ? shop.founderState()
                : "vip".equals(group) ? shop.vipState() : shop.vipPlusState();
    }

    /**
     * Onglet BOUTIQUE : bandeau (solde ❖ + état des pavillons), grille 3
     * colonnes (Founder / VIP / VIP+) — Founder n'a qu'une offre (30j, soutien
     * mensuel), VIP et VIP+ en ont trois (7j, 30j, permanent). Retour d'achat
     * en bas. Achat en DEUX clics (« ACHETER » → « SÛR ? ») ; toutes les
     * décisions sont prises côté serveur ({@code PremiumShop.handle}), ici on
     * ne fait qu'afficher.
     * Passes : formes/boutons → {@code ctx.draw()} → textes (règle du mod).
     */
    private void renderShop(DrawContext ctx, int mouseX, int mouseY, int cx, int cw, int top, int bot) {
        if (shop == null) {
            HarborLayout.label(ctx, textRenderer, lblLoading, cx, top, cw, bot - top, INK_SOFT);
            return;
        }
        long now = Util.getMeasuringTimeMs();
        if (confirmId != null && now - confirmAt > CONFIRM_MS) confirmId = null;

        List<PremiumShop.Offer> offers = PremiumShop.OFFERS;
        int headH = 24, fbH = 11, gap = 5;
        int gridTop = top + headH + gap;
        int gridBot = bot - fbH - 2;
        int colW = (cw - 2 * gap) / 3;
        int rowH = Math.max(16, (gridBot - gridTop - 2 * gap) / 3);

        // ── PASSE 1 : plaques + boutons ────────────────────────────────────
        ctx.drawTexture(TEX_SHADOW, cx, top, cw, headH, 0, 0, SHADOW_W, SHADOW_H, SHADOW_W, SHADOW_H);
        CoinIcon.inline(ctx, cx + 6, top + 11, 11);   // pièce du solde de l'onglet Boutique
        for (int i = 0; i < offers.size(); i++) {
            PremiumShop.Offer o = offers.get(i);
            int col = shopCol(o.group());
            int x = cx + col * (colW + gap);
            int y = gridTop + shopRow(i) * (rowH + gap);
            ctx.drawTexture(TEX_SHADOW, x, y, colW, rowH, 0, 0, SHADOW_W, SHADOW_H, SHADOW_W, SHADOW_H);
            // pièce du prix — mêmes coordonnées que le texte de la passe 2
            if (rowH >= 24) CoinIcon.inline(ctx, x + 5, y + rowH - 12, 10);
            else CoinIcon.inline(ctx, x + 5 + textRenderer.getWidth(offerName[i]) + 6, y, rowH);

            byte st = shopState(o.group());
            boolean buyable = st != 2;   // pavillon déjà permanent → plus rien à vendre
            int btnH = Math.min(12, rowH - 4);
            int btnW = Math.min(56, colW / 3);
            int bx = x + colW - btnW - 3, by = y + (rowH - btnH) / 2;
            boolean hot = buyable && HarborLayout.hit(mouseX, mouseY, bx, by, btnW, btnH);
            boolean confirming = buyable && o.id().equals(confirmId);
            HarborLayout.button(ctx, textRenderer, bx, by, btnW, btnH,
                    confirming ? lblConfirm : buyable ? lblBuy : lblOwned, hot, buyable, LILAC);
            buyZones[i][0] = bx; buyZones[i][1] = by; buyZones[i][2] = btnW; buyZones[i][3] = btnH;
        }
        ctx.draw();

        // ── PASSE 2 : textes ───────────────────────────────────────────────
        HarborLayout.left(ctx, textRenderer, lblShopTitle, cx + 6, top + 2, 9, PLATE_SOFT);
        if (shopBalKey != shop.coinz()) {
            shopBalKey = shop.coinz();
            shopBalText = HarborUi.bold(t(CoinZ.format(shop.coinz()) + " CoinZ"));
        }
        HarborLayout.left(ctx, textRenderer, shopBalText, cx + 6 + CoinIcon.ADVANCE, top + 11, 11, LILAC);
        // état des trois pavillons : Founder + VIP sur la ligne 1, VIP+ dessous
        if (statusVip != null) HarborLayout.right(ctx, textRenderer, statusVip, cx + cw - 6, top + 2, 9, PLATE_CREAM);
        if (statusFounder != null && statusVip != null)
            HarborLayout.right(ctx, textRenderer, statusFounder,
                    cx + cw - 6 - textRenderer.getWidth(statusVip) - 12, top + 2, 9, PLATE_CREAM);
        if (statusVipPlus != null) HarborLayout.right(ctx, textRenderer, statusVipPlus, cx + cw - 6, top + 12, 9, PLATE_CREAM);

        for (int i = 0; i < offers.size(); i++) {
            int x = cx + shopCol(offers.get(i).group()) * (colW + gap);
            int y = gridTop + shopRow(i) * (rowH + gap);
            if (rowH >= 24) {
                HarborLayout.left(ctx, textRenderer, offerName[i], x + 5, y + 3, 10, PLATE_CREAM);
                HarborLayout.left(ctx, textRenderer, offerPrice[i], x + 5 + CoinIcon.ADVANCE, y + rowH - 12, 10, LILAC);
            } else {   // fenêtre basse : nom + prix sur la même ligne
                HarborLayout.left(ctx, textRenderer, offerName[i], x + 5, y, rowH, PLATE_CREAM);
                HarborLayout.left(ctx, textRenderer, offerPrice[i],
                        x + 5 + textRenderer.getWidth(offerName[i]) + 6 + CoinIcon.ADVANCE, y, rowH, LILAC);
            }
        }

        if (shopFeedback != null) {
            if (shopFeedbackFitW != cw) { shopFeedbackFitW = cw; shopFeedbackFit = clipText(shopFeedback, cw); }
            HarborLayout.left(ctx, textRenderer, shopFeedbackFit, cx + 2, gridBot + 2, fbH,
                    shopFeedbackOk ? OK : BAD);
        }
    }

    /** wordmark « COINZ » métal, dessiné APRÈS tout le contenu : le logo ne
     *  peut jamais être recouvert. On ne blitte QUE la boîte opaque mesurée
     *  ({@link #WM_U}…), centrée dans la bande haute (0..CONTENT_T) — jamais
     *  le PNG 1024² plein cadre et ses marges transparentes. */
    private void drawWordmark(DrawContext ctx, int dx, int dy, int dw, float s) {
        int stripH = (int) (CONTENT_T * s);
        int th = (int) (stripH * 0.94f);
        int tw = th * WM_UW / WM_VH;             // ratio opaque ≈ 1,764
        int x = dx + (dw - tw) / 2;
        int y = dy + (stripH - th) / 2;
        ctx.drawTexture(TEX_WORDMARK, x, y, tw, th, WM_U, WM_V, WM_UW, WM_VH, WM_TEX, WM_TEX);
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
        // ── onglets PORTEFEUILLE / BOUTIQUE ──
        if (tabWalletZone != null && HarborLayout.hit(mx, my,
                tabWalletZone[0], tabWalletZone[1], tabWalletZone[2], tabWalletZone[3])) {
            if (shopTab) { shopTab = false; sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.0f); }
            return true;
        }
        if (tabShopZone != null && HarborLayout.hit(mx, my,
                tabShopZone[0], tabShopZone[1], tabShopZone[2], tabShopZone[3])) {
            if (!shopTab) {
                shopTab = true;
                hideFields();
                sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.0f);
                // (re)demande l'état au serveur — solde et grades toujours frais
                ClientPlayNetworking.send(new PremiumShopBuyPayload(""));
            }
            return true;
        }

        // ── onglet BOUTIQUE : achats en deux clics ──
        if (shopTab) {
            if (buyZones != null && shop != null) {
                for (int i = 0; i < buyZones.length; i++) {
                    int[] z = buyZones[i];
                    if (z == null || !HarborLayout.hit(mx, my, z[0], z[1], z[2], z[3])) continue;
                    PremiumShop.Offer o = PremiumShop.OFFERS.get(i);
                    byte st = shopState(o.group());
                    if (st == 2) { sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 0.7f); return true; }
                    long now = Util.getMeasuringTimeMs();
                    if (o.id().equals(confirmId) && now - confirmAt <= CONFIRM_MS) {
                        // 2e clic : on envoie — le serveur re-vérifie TOUT (prix, solde, état)
                        confirmId = null;
                        sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.2f);
                        ClientPlayNetworking.send(new PremiumShopBuyPayload(o.id()));
                    } else {
                        confirmId = o.id();   // 1er clic : demande de confirmation
                        confirmAt = now;
                        sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 0.9f);
                    }
                    return true;
                }
            }
            return super.mouseClicked(mx, my, button);
        }

        if (sendZone != null && mx >= sendZone[0] && mx <= sendZone[2]
                && my >= sendZone[1] && my <= sendZone[3]) {
            submit();
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (shopTab) return super.keyPressed(keyCode, scanCode, modifiers);   // pas d'envoi d'Or depuis la boutique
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
