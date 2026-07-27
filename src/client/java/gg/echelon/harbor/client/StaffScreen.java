package gg.echelon.harbor.client;

import gg.echelon.harbor.network.StaffActionPayload;
import gg.echelon.harbor.network.StaffUiPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.List;

import static gg.echelon.harbor.client.HarborUi.t;
import static gg.echelon.harbor.client.HarborUi.tr;

/**
 * PANNEAU /staff — refonte sur le PNG de la direction
 * ({@code textures/gui/staff/staff.png}). Même exception DA que
 * {@link RaftScreen}, {@link LotoScreen} et {@link KitsScreen} : le panneau est
 * une texture au ratio natif, tout le reste (plaques, touches, pastilles,
 * textes) sort du kit HarborUi / HarborLayout / HarborShaders.
 *
 * <h2>Géométrie — mesurée au pixel sur le PNG, pas estimée</h2>
 * <pre>
 *   image          2950 × 1960
 *   cadre brun     x 400 .. 2549      y  473 .. 1773
 *   carte (brun    x 492 .. 2456      y  626 .. 1673  (bas utile : 1640,
 *   clair 186,138,98)                                  les coins s'arrondissent)
 *   wordmark       descend jusqu'à y = 792 sur la carte, entre x 973 et 1980
 * </pre>
 *
 * <h2>Le wordmark n'est JAMAIS recouvert</h2>
 * Il est cuit dans le PNG. À la toute fin du rendu, {@link #drawWordmark} re-blitte
 * <b>deux</b> morceaux du PNG par-dessus tout le contenu :
 * <ol>
 *   <li>la bande pleine largeur au-dessus de la carte (y &lt; 626) ;</li>
 *   <li>la bande CENTRALE de la descente sur la carte (x 920..2030, y 626..800).</li>
 * </ol>
 * Découper la protection en deux au lieu d'une seule bande pleine largeur libère
 * les deux gouttières latérales du haut de carte — c'est là que vivent la
 * recherche et le compteur de joueurs, sans quoi le format paysage perdait 40 px
 * de hauteur utile pour rien.
 *
 * <h2>Quatre colonnes de travail</h2>
 * JOUEURS (liste filtrable + panneau d'actions) · SANCTIONS en cours (compte à
 * rebours vivant + levée) · SIGNALEMENTS · HISTORIQUE. Chaque liste est bornée et
 * strictement découpée ({@code enableScissor}).
 *
 * <h2>Sécurité</h2>
 * Le masque {@code perms} du payload ne sert QU'À griser un bouton et à afficher
 * la raison. Chaque action repart en {@link StaffActionPayload} et le serveur
 * revérifie son nœud dans {@code Moderation.handle} : un panneau staff est
 * exactement l'écran où une vérification client-only serait une faille.
 */
public class StaffScreen extends Screen {

    // ══ ASSETS ════════════════════════════════════════════════════════════
    private static final Identifier TEX_PANEL = Identifier.of("harbor", "textures/gui/staff/staff.png");
    private static final Identifier TEX_SHADOW = Identifier.of("harbor", "textures/gui/harbor/shadow.png");

    /** dimensions natives des PNG (mesurées, ne pas ré-estimer). */
    private static final int IMG_W = 2950, IMG_H = 1960;
    private static final int SHADOW_W = 1194, SHADOW_H = 648;

    /** Carte intérieure brun clair, en pixels SOURCE. Le bas s'arrondit : à
     *  y = 1660 la carte ne va plus que de x 519 à 2429, or le contenu s'arrête
     *  à 548 / 2400 (marge {@code pad}) — il reste dedans. */
    private static final int CARD_L = 492, CARD_R = 2456, CARD_T = 626, CARD_B = 1660;
    /** Le wordmark graffiti plonge sur la carte jusqu'à y = 792 (mesuré) → rien
     *  au-dessus de cette ligne, majorée de 20 px pour absorber les arrondis. */
    private static final int WORD_B = 812;
    /** Emprise horizontale de cette descente (encre mesurée : x 973..1980). Les
     *  deux colonnes x = 920 et x = 2030 sont du brun UNI sur toute la hauteur
     *  de la bande : les deux coutures du re-blit y sont invisibles. */
    private static final int WORD_L = 920, WORD_R = 2030;

    // ══ ENCRES ════════════════════════════════════════════════════════════
    // Le brun de la carte (186,138,98) est un TON MOYEN : le crème n'y tient pas
    // (2,6:1). Donc — texte posé DIRECTEMENT sur la carte = encre sombre ;
    // texte posé sur une plaque sombre = crème. Jamais l'inverse.
    private static final int INK = 0xFF2A1608;          // encre sur la carte (5,5:1)
    private static final int INK_SOFT = 0xBB2A1608;     // secondaire sur la carte
    private static final int PLATE_CREAM = 0xFFF6EEDF;  // texte sur plaque sombre
    private static final int PLATE_SOFT = 0xCCD9C4A8;   // secondaire sur plaque
    private static final int PLATE_BG = 0x66190D06;     // plaque de ligne
    private static final int FIELD_BG = 0x59190D06;     // creux d'un champ de saisie
    private static final int GOLD = 0xFFF2B33D;
    private static final int RED = 0xFFD64538;
    private static final int RED_INK = 0xFF8C2318;      // rouge lisible SUR la carte
    private static final int TEAL = 0xFF2AA88C;
    private static final int ICE = 0xFF7FC7EF;
    private static final int ORANGE = 0xFFF25C2A;
    private static final int LILAC = 0xFFC88AFF;
    private static final int GREEN = 0xFF5AE68C;
    private static final int MUTED_TXT = 0x99D9C4A8;

    // ══ ONGLETS ═══════════════════════════════════════════════════════════
    private static final int T_PLAYERS = 0, T_SANCTIONS = 1, T_REPORTS = 2, T_HISTORY = 3;
    private static final String[] TAB_KEYS = {
            "harbor.ui.staff.tab.players", "harbor.ui.staff.tab.sanctions",
            "harbor.ui.staff.tab.reports", "harbor.ui.staff.tab.history"};

    /** durées proposées (bouton cyclique). "perm" = permanent. */
    private static final String[] DURS = {"10m", "1h", "6h", "1d", "7d", "30d", "perm"};

    private static final int REFRESH_TICKS = 40;

    // ══ ACTIONS (identifiants de zone cliquable) ══════════════════════════
    private static final int A_TAB = 1, A_SELPLAYER = 2, A_DURCYCLE = 3, A_MUTE = 4, A_UNMUTE = 5,
            A_KICK = 6, A_BAN = 7, A_UNBAN = 8, A_FREEZE = 9, A_WARN = 10, A_SPECTATE = 11,
            A_CLEARALL = 12, A_CLEARONE = 13, A_LIFT = 14, A_REPORT_RESOLVE = 15,
            A_REPORT_GOTO = 16, A_REPORT_SELECT = 17;

    // ══ ÉTAT SERVEUR ══════════════════════════════════════════════════════
    private StaffUiPayload data;

    // ══ ÉTAT D'ÉCRAN ══════════════════════════════════════════════════════
    private int tab = T_PLAYERS, durIdx = 3, selPlayer = -1;
    private long openedAt, msgAt;
    private boolean opened;
    private int refreshTimer;
    private String status = "";
    private int statusColor = INK_SOFT;
    /** index (dans la liste filtrée) du ban en attente de confirmation, -1 sinon. */
    private int banArm = -1;
    private long banArmAt;

    private TextFieldWidget searchField, reasonField;

    /** défilement mémorisé par onglet (en pixels), + bornes du dernier rendu. */
    private final float[] scroll = new float[4];
    private float maxScroll;
    private int[] listRect;          // {x, y, w, h} de la fenêtre défilante courante
    private int rowStep = 20;

    /** zones cliquables du dernier rendu : {x0, y0, x1, y1, action, index}. */
    private final List<int[]> zones = new ArrayList<>(96);
    /** libellé de raison à afficher si la zone survolée est un bouton grisé. */
    private String hoverDenied;

    // ══ CACHES (zéro allocation par frame) ════════════════════════════════
    /** glyphes d'état de ligne : les deux constants sont statiques, ⚠N est par joueur. */
    private static Text GL_MUTED, GL_FROZEN;
    private Text[] pWarnGlyph = new Text[0];

    private Text[] pName = new Text[0], pMeta = new Text[0];
    private Text[] pNameFit = new Text[0], pMetaFit = new Text[0];
    private int[] pNameFitW = new int[0], pMetaFitW = new int[0];

    private Text[] sHead = new Text[0], sReason = new Text[0];
    private Text[] sHeadFit = new Text[0], sReasonFit = new Text[0];
    private int[] sHeadFitW = new int[0], sReasonFitW = new int[0];
    /** compte à rebours : reconstruit SEULEMENT quand la seconde affichée change. */
    private Text[] sLeft = new Text[0];
    private long[] sLeftKey = new long[0];

    private Text[] hAction = new Text[0], hWho = new Text[0], hDetail = new Text[0];
    private Text[] hWhoFit = new Text[0];
    private int[] hWhoFitW = new int[0];

    private Text[] rHead = new Text[0], rReason = new Text[0], rTime = new Text[0];
    private Text[] rHeadFit = new Text[0], rReasonFit = new Text[0];
    private int[] rHeadFitW = new int[0], rReasonFitW = new int[0];

    /** filtre de recherche : indices des joueurs retenus. Recalculé quand la
     *  requête OU le payload change — jamais par frame. */
    private int[] filtered = new int[0];
    private int filteredN;
    private String filterKey = " ";

    /** libellés constants, construits une fois. */
    private Text lblOnline, lblActions, lblPick, lblSearch, lblEmptyPlayers, lblEmptySanc,
            lblEmptyReports, lblEmptyHist, lblNoReports;
    private Text[] tabLabels = new Text[TAB_KEYS.length];
    /** « 👥 N en ligne » : ne change qu'à la réception d'un payload. */
    private Text lblCount;
    /** état du joueur sélectionné, préconstruit par joueur (change au payload). */
    private Text[] pState = new Text[0];

    // ── libellés de TOUCHE : construits une fois, tronqués avec mémo de largeur ──
    private static final int B_DUR = 0, B_MUTE = 1, B_UNMUTE = 2, B_FREEZE = 3, B_WARN = 4,
            B_KICK = 5, B_SPECTATE = 6, B_BAN = 7, B_BAN_ARM = 8, B_UNBAN = 9,
            B_CLEAR_ONE = 10, B_CLEAR_ALL = 11, B_LIFT = 12, B_RESOLVE = 13, B_GOTO = 14,
            B_COUNT = 15;
    private final Text[] bLbl = new Text[B_COUNT];
    private final Text[] bFit = new Text[B_COUNT];
    private final int[] bFitW = new int[B_COUNT];
    /** les 7 libellés de durée (le bouton cyclique) — un par valeur, pas un par frame. */
    private final Text[] durLbl = new Text[DURS.length];

    /** dernier texte de ligne d'état effectivement mis en forme (mémo anti-alloc). */
    private Text statusFit, deniedFit;
    private String statusFitKey = "", deniedFitKey = "";
    private int statusFitW = -1, deniedFitW = -1;

    public StaffScreen(StaffUiPayload data) {
        super(Text.translatable("harbor.ui.staff.title"));
        apply(data);
    }

    /** rafraîchi par le serveur toutes les 2 s et après chaque action. */
    public void update(StaffUiPayload d) {
        String sel = selectedName();
        apply(d);
        // la sélection suit le PSEUDO, pas l'indice : la liste est retriée à
        // chaque paquet (départs / arrivées), un indice mémorisé désignerait
        // quelqu'un d'autre — et donc sanctionnerait quelqu'un d'autre.
        selPlayer = -1;
        if (sel != null) for (int i = 0; i < d.players().size(); i++)
            if (d.players().get(i).name().equals(sel)) { selPlayer = i; break; }
        if (selPlayer < 0) banArm = -1;
    }

    private String selectedName() {
        return data != null && selPlayer >= 0 && selPlayer < data.players().size()
                ? data.players().get(selPlayer).name() : null;
    }

    // ══ CACHES ════════════════════════════════════════════════════════════

    /** reconstruit TOUS les caches. Appelé à la réception d'un payload seulement. */
    private void apply(StaffUiPayload d) {
        this.data = d;
        if (lblOnline == null) buildConstants();

        lblCount = t(tr("harbor.ui.staff.online", d.players().size()));

        int n = d.players().size();
        pName = new Text[n]; pMeta = new Text[n]; pState = new Text[n]; pWarnGlyph = new Text[n];
        pNameFit = new Text[n]; pMetaFit = new Text[n];
        pNameFitW = new int[n]; pMetaFitW = new int[n];
        for (int i = 0; i < n; i++) {
            StaffUiPayload.Player p = d.players().get(i);
            pName[i] = HarborUi.bold(t(p.name()));
            StringBuilder sb = new StringBuilder(40);
            if (!p.rank().isEmpty()) sb.append(p.rank()).append(" · ");
            sb.append(world(p.world())).append(" · ").append(p.ping()).append("ms");
            pMeta[i] = t(sb.toString());
            pState[i] = t((p.muted() ? "🔇" + (p.muteInfo().isEmpty() ? "" : " " + p.muteInfo()) : "🔊")
                    + "   " + (p.frozen() ? "❄" : "—") + "   ⚠" + p.warns());
            // ⚠N change avec le compteur → un Text par joueur, pas un par frame
            pWarnGlyph[i] = p.warns() > 0 ? t("⚠" + p.warns()) : null;
            pNameFitW[i] = pMetaFitW[i] = -1;
        }
        filterKey = " ";   // force un recalcul du filtre

        n = d.sanctions().size();
        sHead = new Text[n]; sReason = new Text[n];
        sHeadFit = new Text[n]; sReasonFit = new Text[n];
        sHeadFitW = new int[n]; sReasonFitW = new int[n];
        sLeft = new Text[n]; sLeftKey = new long[n];
        for (int i = 0; i < n; i++) {
            StaffUiPayload.Sanc s = d.sanctions().get(i);
            sHead[i] = HarborUi.bold(t((s.kind().equals("ban") ? "🔨 " : "🔇 ") + s.target()));
            sReason[i] = t(tr("harbor.ui.staff.sanc_by", s.by()) + " · "
                    + (s.reason().isEmpty() ? "—" : s.reason()));
            sHeadFitW[i] = sReasonFitW[i] = -1;
            sLeftKey[i] = Long.MIN_VALUE;
        }

        n = d.history().size();
        hAction = new Text[n]; hWho = new Text[n]; hDetail = new Text[n];
        hWhoFit = new Text[n]; hWhoFitW = new int[n];
        for (int i = 0; i < n; i++) {
            StaffUiPayload.Hist h = d.history().get(i);
            hAction[i] = HarborUi.bold(t(actionIcon(h.action()) + " " + h.action().toUpperCase()));
            hWho[i] = t(h.staff() + " → " + h.target());
            hDetail[i] = t(h.detail().isEmpty() ? h.time() : h.time() + "  " + h.detail());
            hWhoFitW[i] = -1;
        }

        n = d.reports().size();
        rHead = new Text[n]; rReason = new Text[n]; rTime = new Text[n];
        rHeadFit = new Text[n]; rReasonFit = new Text[n];
        rHeadFitW = new int[n]; rReasonFitW = new int[n];
        for (int i = 0; i < n; i++) {
            StaffUiPayload.Report r = d.reports().get(i);
            rHead[i] = HarborUi.bold(t("📨 " + r.reporter() + " → " + r.target()));
            rReason[i] = t(r.reason());
            rTime[i] = t(r.time());
            rHeadFitW[i] = rReasonFitW[i] = -1;
        }
    }

    private void buildConstants() {
        if (GL_MUTED == null) { GL_MUTED = t("🔇"); GL_FROZEN = t("❄"); }
        lblOnline = t(tr("harbor.ui.staff.online_players"));
        lblActions = t(tr("harbor.ui.staff.actions"));
        lblPick = t(tr("harbor.ui.staff.pick"));
        lblSearch = t(tr("harbor.ui.staff.search"));
        lblEmptyPlayers = t(tr("harbor.ui.staff.empty_players"));
        lblEmptySanc = t(tr("harbor.ui.staff.empty_sanctions"));
        lblEmptyReports = t(tr("harbor.ui.staff.empty_reports"));
        lblEmptyHist = t(tr("harbor.ui.staff.empty_hist"));
        lblNoReports = t(tr("harbor.ui.staff.no_reports_perm"));
        for (int i = 0; i < TAB_KEYS.length; i++) tabLabels[i] = HarborUi.bold(t(tr(TAB_KEYS[i])));

        // libellés de touche : construits UNE fois. Le kit les repasse en Bold ;
        // ici on ne garde que la version « smooth », le clip travaille dessus.
        bLbl[B_MUTE] = t(tr("harbor.ui.staff.mute"));
        bLbl[B_UNMUTE] = t(tr("harbor.ui.staff.unmute"));
        bLbl[B_FREEZE] = t(tr("harbor.ui.staff.freeze"));
        bLbl[B_WARN] = t(tr("harbor.ui.staff.warn"));
        bLbl[B_KICK] = t(tr("harbor.ui.staff.kick"));
        bLbl[B_SPECTATE] = t(tr("harbor.ui.staff.spectate"));
        bLbl[B_BAN] = t(tr("harbor.ui.staff.ban"));
        bLbl[B_BAN_ARM] = t(tr("harbor.ui.staff.ban_confirm"));
        bLbl[B_UNBAN] = t(tr("harbor.ui.staff.unban"));
        bLbl[B_CLEAR_ONE] = t(tr("harbor.ui.staff.clearchat_one"));
        bLbl[B_CLEAR_ALL] = t(tr("harbor.ui.staff.clearchat_all"));
        bLbl[B_LIFT] = t(tr("harbor.ui.staff.lift"));
        bLbl[B_RESOLVE] = t(tr("harbor.ui.staff.resolve"));
        bLbl[B_GOTO] = t(tr("harbor.ui.staff.goto"));
        for (int i = 0; i < DURS.length; i++) durLbl[i] = t(tr("harbor.ui.staff.dur", DURS[i]));
        bLbl[B_DUR] = durLbl[durIdx];
        java.util.Arrays.fill(bFitW, -1);
    }

    /** libellé de touche tronqué à {@code w}, mémorisé : ne réalloue que si la
     *  largeur disponible a réellement changé. */
    private Text bt(int slot, int w) {
        if (bFitW[slot] != w) { bFitW[slot] = w; bFit[slot] = clipText(bLbl[slot], w); }
        return bFit[slot];
    }

    /** « overworld » → libellé court lisible. */
    private static String world(String path) {
        return switch (path) {
            case "overworld" -> "Surface";
            case "the_nether" -> "Nether";
            case "the_end" -> "End";
            default -> path;
        };
    }

    /** recalcule les indices retenus par la recherche. Jamais dans le rendu si
     *  la requête n'a pas bougé. */
    private void refilter() {
        String q = searchField == null ? "" : searchField.getText().trim().toLowerCase(java.util.Locale.ROOT);
        if (q.equals(filterKey)) return;
        filterKey = q;
        int n = data.players().size();
        if (filtered.length < n) filtered = new int[Math.max(8, n)];
        filteredN = 0;
        for (int i = 0; i < n; i++) {
            if (q.isEmpty() || data.players().get(i).name().toLowerCase(java.util.Locale.ROOT).contains(q))
                filtered[filteredN++] = i;
        }
    }

    // ══ PERMISSIONS (affichage seul — le serveur revérifie tout) ══════════

    private boolean can(int bit) { return data != null && (data.perms() & bit) != 0; }

    /** libellé du nœud manquant, affiché dans la ligne d'état au survol. */
    private static String node(int bit) {
        return switch (bit) {
            case StaffUiPayload.P_REPORTS -> "harbor.mod.reports";
            case StaffUiPayload.P_MUTE -> "harbor.mod.mute";
            case StaffUiPayload.P_KICK -> "harbor.mod.kick";
            case StaffUiPayload.P_BAN -> "harbor.mod.ban";
            case StaffUiPayload.P_FREEZE -> "harbor.mod.freeze";
            case StaffUiPayload.P_WARN -> "harbor.mod.warn";
            case StaffUiPayload.P_CLEARCHAT -> "harbor.mod.clearchat";
            case StaffUiPayload.P_TP -> "harbor.command.tp";
            default -> "?";
        };
    }

    // ══ CYCLE DE VIE ══════════════════════════════════════════════════════

    @Override
    protected void init() {
        if (openedAt == 0) openedAt = Util.getMeasuringTimeMs();
        if (!opened) { opened = true; sfx(gg.echelon.harbor.HarborSounds.UI_FOLDER_OPEN, 1.0f); }

        searchField = new TextFieldWidget(textRenderer, 0, 0, 60, 10, Text.literal(""));
        searchField.setPlaceholder(lblSearch.copy().styled(st -> st.withColor(0x9C8A6E)));
        searchField.setDrawsBackground(false);
        searchField.setMaxLength(24);
        searchField.setEditableColor(0xF6EEDF);
        addDrawableChild(searchField);

        reasonField = new TextFieldWidget(textRenderer, 0, 0, 60, 10, Text.literal(""));
        reasonField.setPlaceholder(t(tr("harbor.ui.staff.reason_ph")).copy().styled(st -> st.withColor(0x9C8A6E)));
        reasonField.setDrawsBackground(false);
        reasonField.setMaxLength(120);
        reasonField.setEditableColor(0xF6EEDF);
        addDrawableChild(reasonField);
    }

    @Override
    public void tick() {
        if (++refreshTimer >= REFRESH_TICKS) { refreshTimer = 0; send((byte) 0, "", "", "", 0); }
        // la visibilité des deux champs est décidée par le RENDU (il seul sait
        // s'il a eu la place de les poser) — pas ici.
        // l'armement du ban retombe tout seul : une confirmation ne doit pas
        // rester en attente pendant qu'on regarde ailleurs.
        if (banArm >= 0 && Util.getMeasuringTimeMs() - banArmAt > 5000) banArm = -1;
    }

    private void send(byte op, String target, String dur, String reason, int id) {
        if (client != null && client.getNetworkHandler() != null)
            ClientPlayNetworking.send(new StaffActionPayload(op, target, dur, reason, id));
    }

    @Override public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        // NO-OP : layer sombre peint en tête de render() (fondu ~150 ms)
    }

    // ══ RENDU ═════════════════════════════════════════════════════════════

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        long now = Util.getMeasuringTimeMs();

        // ── layer sombre progressif au-dessus du jeu (~150 ms, comme LotoScreen)
        float fade = MathHelper.clamp((now - openedAt) / 150f, 0f, 1f);
        ctx.fill(0, 0, width, height, ((int) (fade * 0xB4) << 24));

        // ── panneau staff.png centré, ratio préservé. RÈGLE PARTAGÉE avec
        // RaftScreen / LotoScreen / KitsScreen : mêmes deux fractions, donc même
        // taille relative à toute échelle GUI, et le wordmark qui dépasse en haut
        // n'est jamais coupé par le bord d'écran. ──
        float s = Math.min(0.84f * height / IMG_H, 0.90f * width / IMG_W);
        int dw = (int) (IMG_W * s), dh = (int) (IMG_H * s);
        int dx = (width - dw) / 2, dy = (int) ((height - dh) * 0.5f);
        ctx.drawTexture(TEX_PANEL, dx, dy, dw, dh, 0, 0, IMG_W, IMG_H, IMG_W, IMG_H);

        // ── carte intérieure, en coordonnées écran ──
        // Toute la géométrie se dérive de dw/dh — l'échelle EFFECTIVE du panneau
        // réellement dessiné. Prendre « s » ici et dw/dh dans le re-blit du
        // wordmark ferait diverger les deux d'un pixel.
        float kx = dw / (float) IMG_W, ky = dh / (float) IMG_H;
        int cx0 = dx + Math.round(CARD_L * kx), cx1 = dx + Math.round(CARD_R * kx);
        int cy0 = dy + Math.round(CARD_T * ky), cy1 = dy + Math.round(CARD_B * ky);
        // bas EXACT de la bande protectrice : le contenu commence en dessous,
        // au pixel près, quel que soit l'arrondi.
        int wordB = dy + Math.round(CARD_T * ky) + Math.round((WORD_B - CARD_T) * ky);
        int wl = dx + Math.round(WORD_L * kx), wr = dx + Math.round(WORD_R * kx);
        int pad = MathHelper.clamp(Math.round(56 * kx), 4, 14);

        zones.clear();
        hoverDenied = null;
        listRect = null;
        // les deux champs sont RALLUMÉS par la passe qui les pose réellement ;
        // sans ce reset ils survivraient à un changement d'onglet.
        if (searchField != null) searchField.visible = false;
        if (reasonField != null) reasonField.visible = false;

        int bx = cx0 + pad, bw = (cx1 - cx0) - pad * 2;

        // ══ BANDE HAUTE : les deux gouttières laissées libres par la protection
        // centrale du wordmark. Rien d'autre ne peut y tenir, et rien d'autre n'y
        // est dessiné — le re-blit final ne mange que la partie centrale. ══
        int hbY = cy0 + Math.max(2, pad / 2);
        int hbH = Math.max(10, wordB - hbY - 3);
        renderHeader(ctx, bx, hbY, wl - 6 - bx, cx1 - pad, wr + 6, hbH, mouseX, mouseY);

        // ══ BARRE D'ONGLETS, sous le wordmark ══
        int tabY = wordB + 3;
        int tabH = MathHelper.clamp((int) (76 * s), 13, 20);
        renderTabs(ctx, bx, tabY, bw, tabH, mouseX, mouseY);

        // ══ CORPS ══
        int by = tabY + tabH + 4;
        int bh = (cy1 - pad) - by;
        // ligne d'état réservée en bas : elle ne mange le corps qu'une fois
        int statusH = 11;
        bh -= statusH;
        if (bh > 12) {
            switch (tab) {
                case T_PLAYERS -> renderPlayers(ctx, bx, by, bw, bh, mouseX, mouseY, now);
                case T_SANCTIONS -> renderSanctions(ctx, bx, by, bw, bh, mouseX, mouseY, now);
                case T_REPORTS -> renderReports(ctx, bx, by, bw, bh, mouseX, mouseY);
                case T_HISTORY -> renderHistory(ctx, bx, by, bw, bh, mouseX, mouseY);
            }
        }

        // ══ LIGNE D'ÉTAT : raison d'un bouton grisé, ou dernier message ══
        // (les deux libellés sont mémorisés : ils ne changent qu'au survol d'une
        // AUTRE touche grisée ou à la réception d'un nouveau message)
        int sy = cy1 - pad - statusH + 2;
        if (hoverDenied != null) {
            if (deniedFitW != bw || !deniedFitKey.equals(hoverDenied)) {
                deniedFitW = bw; deniedFitKey = hoverDenied;
                deniedFit = t(clip("🔒 " + tr("harbor.ui.staff.no_perm", hoverDenied), bw));
            }
            ctx.drawText(textRenderer, deniedFit, bx, sy, RED_INK, false);
        } else if (now - msgAt < 3200 && !status.isEmpty()) {
            if (statusFitW != bw || !statusFitKey.equals(status)) {
                statusFitW = bw; statusFitKey = status;
                statusFit = t(clip(status, bw));
            }
            ctx.drawText(textRenderer, statusFit, bx, sy, statusColor, false);
        }

        super.render(ctx, mouseX, mouseY, delta);

        // ══ WORDMARK : EN DERNIER, par-dessus tout le contenu ══
        drawWordmark(ctx, dx, dy, dw, dh);
    }

    /**
     * Re-blit du PNG par-dessus le contenu, en DEUX morceaux :
     * <ol>
     *   <li>bande pleine largeur au-dessus de la carte (le cadre + le haut du
     *       wordmark, qui dépasse hors panneau) ;</li>
     *   <li>bande centrale de la descente du wordmark SUR la carte.</li>
     * </ol>
     * Les deux bords verticaux de la bande centrale (x 920 et 2030) tombent en
     * plein brun uni : un éventuel arrondi d'un pixel y est invisible.
     */
    private void drawWordmark(DrawContext ctx, int dx, int dy, int dw, int dh) {
        // Les positions se dérivent de dw/dh — l'échelle EFFECTIVE du panneau
        // déjà dessiné — et non de « s » : sinon les deux blits dérivent d'un
        // pixel l'un par rapport à l'autre.
        float kx = dw / (float) IMG_W, ky = dh / (float) IMG_H;
        // 1) tout ce qui est au-dessus de la carte (cadre + haut du wordmark)
        ctx.drawTexture(TEX_PANEL, dx, dy, dw, Math.round(CARD_T * ky),
                0, 0, IMG_W, CARD_T, IMG_W, IMG_H);
        // 2) la descente du wordmark SUR la carte
        int sx = dx + Math.round(WORD_L * kx), sy = dy + Math.round(CARD_T * ky);
        int sw = Math.round((WORD_R - WORD_L) * kx), sh = Math.round((WORD_B - CARD_T) * ky);
        ctx.drawTexture(TEX_PANEL, sx, sy, sw, sh,
                WORD_L, CARD_T, WORD_R - WORD_L, WORD_B - CARD_T, IMG_W, IMG_H);
    }

    // ── BANDE HAUTE : recherche (gauche) + compteur (droite) ─────────────
    private void renderHeader(DrawContext ctx, int lx, int y, int lw, int rRight, int rLeft,
                              int h, int mx, int my) {
        int fh = Math.min(h, 13);
        int fy = y + (h - fh) / 2;

        // recherche : uniquement pertinente sur l'onglet JOUEURS, et seulement si
        // la gouttière gauche est assez large. Sinon le champ est MASQUÉ — un
        // widget vanilla non positionné se dessinerait à sa place précédente.
        boolean placed = tab == T_PLAYERS && lw > 40 && searchField != null;
        if (searchField != null) searchField.visible = placed;
        if (placed) {
            HarborShaders.rrect(ctx, lx, fy, lw, fh, fh / 2f, FIELD_BG);
            searchField.setX(lx + 6);
            searchField.setY(fy + (fh - 8) / 2);
            searchField.setWidth(Math.max(10, lw - 12));
            searchField.setHeight(fh);
        }

        // compteur de joueurs en ligne, calé à droite (Text mémorisé au payload)
        if (rRight - rLeft > 40)
            HarborLayout.badge(ctx, textRenderer, lblCount, rRight, fy, fh, GOLD);
    }

    // ── BARRE D'ONGLETS ──────────────────────────────────────────────────
    private void renderTabs(DrawContext ctx, int x, int y, int w, int h, int mx, int my) {
        int gut = 3, n = TAB_KEYS.length;
        int tw = (w - gut * (n - 1)) / n;
        // PASSE formes
        for (int i = 0; i < n; i++) {
            int tx = x + i * (tw + gut);
            boolean act = tab == i;
            boolean hov = HarborLayout.hit(mx, my, tx, y, tw, h);
            HarborShaders.rrect(ctx, tx, y, tw, h, Math.min(6f, h * 0.35f),
                    act ? 0xCC1E120A : hov ? 0x59321E10 : 0x33321E10);
            if (act) HarborShaders.rrect(ctx, tx + tw / 4, y + h - 2, tw / 2, 2, 1f, GOLD);
            zones.add(new int[]{tx, y, tx + tw, y + h, A_TAB, i});
        }
        ctx.draw();
        // PASSE textes
        for (int i = 0; i < n; i++) {
            int tx = x + i * (tw + gut);
            HarborLayout.label(ctx, textRenderer, clipText(tabLabels[i], tw - 6),
                    tx, y, tw, h, tab == i ? PLATE_CREAM : PLATE_SOFT);
        }
    }

    // ══ ONGLET JOUEURS ════════════════════════════════════════════════════
    private void renderPlayers(DrawContext ctx, int x, int y, int w, int h,
                               int mx, int my, long now) {
        refilter();
        int gut = 8;
        // Split 44/56. Le clamp du kit renverrait son MIN si min > max (écran
        // étroit) et donnerait une colonne d'actions négative : on borne à la main.
        int listW = Math.max(60, w * 44 / 100);
        int aw = w - listW - gut;
        if (aw < 96) { listW = Math.max(40, (w - gut) / 2); aw = w - listW - gut; }
        int ax = x + listW + gut;

        // ── en-têtes de colonne, encre sombre POSÉE SUR LA CARTE ──
        ctx.drawText(textRenderer, lblOnline, x, y, INK, false);
        ctx.drawText(textRenderer, lblActions, ax, y, INK, false);
        int ly = y + 11;
        int lh = h - 11;

        renderPlayerList(ctx, x, ly, listW, lh, mx, my);
        renderActions(ctx, ax, ly, aw, lh, mx, my, now);
    }

    private void renderPlayerList(DrawContext ctx, int x, int y, int w, int h, int mx, int my) {
        if (h <= 8) return;
        int rowH = MathHelper.clamp(h / 7, 16, 24);
        int gap = 2;
        rowStep = rowH + gap;
        int total = filteredN * rowStep - (filteredN > 0 ? gap : 0);
        maxScroll = Math.max(0, total - h);
        scroll[T_PLAYERS] = MathHelper.clamp(scroll[T_PLAYERS], 0, maxScroll);
        boolean bar = maxScroll > 0;
        int rowW = w - (bar ? 6 : 0);
        listRect = new int[]{x, y, w, h};

        if (filteredN == 0) {
            HarborLayout.label(ctx, textRenderer, lblEmptyPlayers, x, y, w, Math.min(h, 24), INK_SOFT);
            return;
        }

        int sc = (int) scroll[T_PLAYERS];
        int first = MathHelper.clamp(sc / rowStep, 0, filteredN - 1);
        int last = MathHelper.clamp((sc + h) / rowStep, 0, filteredN - 1);

        // ══ CLIPPING STRICT : aucune ligne ne sort de la fenêtre ══
        ctx.enableScissor(x, y, x + w, y + h);

        // ── PASSE 1 : plaques + têtes de skin (formes et textures) ──
        for (int k = first; k <= last; k++) {
            int i = filtered[k];
            StaffUiPayload.Player p = data.players().get(i);
            int ry = y - sc + k * rowStep;
            boolean sel = i == selPlayer;
            boolean hov = HarborLayout.hit(mx, my, x, ry, rowW, rowH) && my >= y && my <= y + h;
            ctx.drawTexture(TEX_SHADOW, x, ry, rowW, rowH, 0, 0, SHADOW_W, SHADOW_H, SHADOW_W, SHADOW_H);
            if (sel) HarborShaders.outline(ctx, x, ry, rowW, rowH, 5, 1.2f, 0xCC5AE68C);
            else if (hov) HarborShaders.rrect(ctx, x, ry, rowW, rowH, 5, 0x22FFFFFF);

            int hs = Math.min(rowH - 6, 14);
            int hx = x + 4, hy = ry + (rowH - hs) / 2;
            Identifier skin = skinOf(p);
            if (skin != null) {
                ctx.drawTexture(skin, hx, hy, hs, hs, 8f, 8f, 8, 8, 64, 64);
                ctx.drawTexture(skin, hx, hy, hs, hs, 40f, 8f, 8, 8, 64, 64);
            } else {
                HarborShaders.rrect(ctx, hx, hy, hs, hs, 2, 0x66000000);
            }
            zones.add(new int[]{x, Math.max(y, ry), x + rowW, Math.min(y + h, ry + rowH), A_SELPLAYER, i});
        }
        ctx.draw();

        // ── PASSE 2 : textes et pastilles d'état ──
        for (int k = first; k <= last; k++) {
            int i = filtered[k];
            StaffUiPayload.Player p = data.players().get(i);
            int ry = y - sc + k * rowStep;
            int hs = Math.min(rowH - 6, 14);
            int tx = x + 4 + hs + 5;

            // pastilles d'état, calées à DROITE ; le nom prend ce qui reste
            int rightX = x + rowW - 4;
            if (p.muted()) rightX = glyph(ctx, rightX, ry, rowH, GL_MUTED, RED);
            if (p.frozen()) rightX = glyph(ctx, rightX, ry, rowH, GL_FROZEN, ICE);
            if (pWarnGlyph[i] != null) rightX = glyph(ctx, rightX, ry, rowH, pWarnGlyph[i], GOLD);

            int tw = rightX - 4 - tx;
            if (pNameFitW[i] != tw) { pNameFitW[i] = tw; pNameFit[i] = clipText(pName[i], tw); }
            if (pMetaFitW[i] != tw) { pMetaFitW[i] = tw; pMetaFit[i] = clipText(pMeta[i], tw); }
            if (rowH >= 20) {
                ctx.drawText(textRenderer, pNameFit[i], tx, ry + 3, PLATE_CREAM, false);
                ctx.drawText(textRenderer, pMetaFit[i], tx, ry + rowH - 11, PLATE_SOFT, false);
            } else {
                HarborLayout.left(ctx, textRenderer, pNameFit[i], tx, ry, rowH, PLATE_CREAM);
            }
        }
        ctx.disableScissor();

        if (bar) scrollbarPx(ctx, x + w - 4, y, h, total);
    }

    /** petite pastille de glyphe à droite d'une ligne. Renvoie le nouveau bord droit. */
    private int glyph(DrawContext ctx, int rightX, int y, int rowH, Text g, int col) {
        int gw = textRenderer.getWidth(g) + 4;
        HarborLayout.left(ctx, textRenderer, g, rightX - gw + 2, y, rowH, col);
        return rightX - gw;
    }

    private Identifier skinOf(StaffUiPayload.Player p) {
        if (client == null || client.getNetworkHandler() == null) return null;
        PlayerListEntry e = client.getNetworkHandler().getPlayerListEntry(p.id());
        return e == null || e.getSkinTextures() == null ? null : e.getSkinTextures().texture();
    }

    // ── PANNEAU D'ACTIONS ────────────────────────────────────────────────
    private void renderActions(DrawContext ctx, int x, int y, int w, int h, int mx, int my, long now) {
        boolean has = selPlayer >= 0 && selPlayer < data.players().size();
        int gap = 3;
        int cw = (w - gap) / 2;

        // Hauteur de touche DÉDUITE de la place réelle, jamais devinée : le
        // panneau tient 2 lignes de texte (identité + état) puis SIX rangées de
        // touches (durée/raison, 4 rangées d'actions, clearchat).
        final int headH = 23, rows = 6;
        int bh = MathHelper.clamp((h - headH - (rows - 1) * gap) / rows, 11, 20);
        int cy = y + h - bh;                       // rangée clearchat, calée en bas

        // clearchat global : toujours accessible, même sans sélection
        btn(ctx, x + cw + gap, cy, cw, bh, B_CLEAR_ALL, mx, my,
                RED, A_CLEARALL, -1, StaffUiPayload.P_CLEARCHAT);

        if (!has) {
            HarborLayout.label(ctx, textRenderer, lblPick, x, y, w, Math.min(h - bh, 30), INK_SOFT);
            return;
        }
        StaffUiPayload.Player p = data.players().get(selPlayer);

        // ── identité + état (encre sombre, posés directement sur la carte) ──
        HarborLayout.title(ctx, textRenderer, x, y, p.name(), w, INK);
        ctx.drawText(textRenderer, pState[selPlayer], x, y + 12, INK_SOFT, false);

        // ── durée (cyclique) + champ de raison ──
        int ry = y + headH;
        int dw = MathHelper.clamp(w / 3, 40, 62);
        bLbl[B_DUR] = durLbl[durIdx];
        bFitW[B_DUR] = -1;                          // le libellé change avec la durée
        btn(ctx, x, ry, dw, bh, B_DUR, mx, my, TEAL, A_DURCYCLE, -1, 0);
        int fx = x + dw + gap, fw = w - dw - gap;
        HarborShaders.rrect(ctx, fx, ry, fw, bh, bh / 2f, FIELD_BG);
        if (reasonField != null && fw > 30) {
            reasonField.visible = true;
            reasonField.setX(fx + 5);
            reasonField.setY(ry + (bh - 8) / 2);
            reasonField.setWidth(Math.max(10, fw - 10));
            reasonField.setHeight(bh);
        }

        // ── grille d'actions : chaque touche porte SON nœud ──
        int step = bh + gap;
        int gy = ry + step;
        btn(ctx, x, gy, cw, bh, B_MUTE, mx, my, GOLD, A_MUTE, -1, StaffUiPayload.P_MUTE);
        btn(ctx, x + cw + gap, gy, cw, bh, B_UNMUTE, mx, my, TEAL, A_UNMUTE, -1, StaffUiPayload.P_MUTE);
        gy += step;
        btn(ctx, x, gy, cw, bh, B_FREEZE, mx, my, ICE, A_FREEZE, -1, StaffUiPayload.P_FREEZE);
        btn(ctx, x + cw + gap, gy, cw, bh, B_WARN, mx, my, GOLD, A_WARN, -1, StaffUiPayload.P_WARN);
        gy += step;
        btn(ctx, x, gy, cw, bh, B_KICK, mx, my, ORANGE, A_KICK, -1, StaffUiPayload.P_KICK);
        btn(ctx, x + cw + gap, gy, cw, bh, B_SPECTATE, mx, my, LILAC, A_SPECTATE, -1, StaffUiPayload.P_TP);
        gy += step;
        // BAN : action lourde → confirmation en deux temps, armée 5 s
        boolean armed = banArm == selPlayer;
        btn(ctx, x, gy, cw, bh, armed ? B_BAN_ARM : B_BAN, mx, my,
                armed ? RED : 0xFF8C2318, A_BAN, -1, StaffUiPayload.P_BAN);
        btn(ctx, x + cw + gap, gy, cw, bh, B_UNBAN, mx, my, TEAL, A_UNBAN, -1, StaffUiPayload.P_BAN);

        btn(ctx, x, cy, cw, bh, B_CLEAR_ONE, mx, my,
                ORANGE, A_CLEARONE, -1, StaffUiPayload.P_CLEARCHAT);
    }

    // ══ ONGLET SANCTIONS EN COURS ═════════════════════════════════════════
    private void renderSanctions(DrawContext ctx, int x, int y, int w, int h,
                                 int mx, int my, long now) {
        int n = data.sanctions().size();
        if (n == 0) {
            HarborLayout.label(ctx, textRenderer, lblEmptySanc, x, y, w, Math.min(h, 30), INK_SOFT);
            return;
        }
        int rowH = MathHelper.clamp(h / 5, 20, 30);
        int gap = 3;
        rowStep = rowH + gap;
        int total = n * rowStep - gap;
        maxScroll = Math.max(0, total - h);
        scroll[T_SANCTIONS] = MathHelper.clamp(scroll[T_SANCTIONS], 0, maxScroll);
        boolean bar = maxScroll > 0;
        int rowW = w - (bar ? 6 : 0);
        listRect = new int[]{x, y, w, h};

        int liftW = Math.min(58, rowW / 4);
        int bh = Math.min(rowH - 8, 16);
        int sc = (int) scroll[T_SANCTIONS];
        int first = MathHelper.clamp(sc / rowStep, 0, n - 1);
        int last = MathHelper.clamp((sc + h) / rowStep, 0, n - 1);

        ctx.enableScissor(x, y, x + w, y + h);
        // ── PASSE 1 : plaques + touches ──
        for (int i = first; i <= last; i++) {
            StaffUiPayload.Sanc s = data.sanctions().get(i);
            int ry = y - sc + i * rowStep;
            ctx.drawTexture(TEX_SHADOW, x, ry, rowW, rowH, 0, 0, SHADOW_W, SHADOW_H, SHADOW_W, SHADOW_H);
            int bit = s.kind().equals("ban") ? StaffUiPayload.P_BAN : StaffUiPayload.P_MUTE;
            int lx = x + rowW - liftW - 4, ly = ry + (rowH - bh) / 2;
            btnClipped(ctx, lx, ly, liftW, bh, B_LIFT, mx, my,
                    TEAL, A_LIFT, i, bit, y, y + h);
        }
        ctx.draw();
        // ── PASSE 2 : textes (dont le compte à rebours vivant) ──
        for (int i = first; i <= last; i++) {
            StaffUiPayload.Sanc s = data.sanctions().get(i);
            int ry = y - sc + i * rowStep;
            int tw = rowW - liftW - 14;
            if (sHeadFitW[i] != tw) { sHeadFitW[i] = tw; sHeadFit[i] = clipText(sHead[i], tw); }
            if (sReasonFitW[i] != tw) { sReasonFitW[i] = tw; sReasonFit[i] = clipText(sReason[i], tw); }
            ctx.drawText(textRenderer, sHeadFit[i], x + 6, ry + 3,
                    s.kind().equals("ban") ? 0xFFFFAFA4 : PLATE_CREAM, false);
            ctx.drawText(textRenderer, sReasonFit[i], x + 6, ry + 13, PLATE_SOFT, false);
            if (rowH >= 26)
                ctx.drawText(textRenderer, remaining(i, s.expiry()), x + 6, ry + rowH - 11,
                        s.expiry() == 0 ? RED : GOLD, false);
            else
                HarborLayout.right(ctx, textRenderer, remaining(i, s.expiry()),
                        x + rowW - liftW - 8, ry, rowH, s.expiry() == 0 ? RED : GOLD);
        }
        ctx.disableScissor();
        if (bar) scrollbarPx(ctx, x + w - 4, y, h, total);
    }

    /** compte à rebours d'une sanction. Reconstruit SEULEMENT quand la seconde
     *  affichée change — pas à chaque frame. */
    private Text remaining(int i, long expiry) {
        long key;
        if (expiry == 0) key = -1;
        else key = Math.max(0, (expiry - System.currentTimeMillis())) / 1000L;
        if (sLeft[i] == null || sLeftKey[i] != key) {
            sLeftKey[i] = key;
            sLeft[i] = HarborUi.bold(t(key < 0 ? tr("harbor.ui.staff.perm") : human(key)));
        }
        return sLeft[i];
    }

    /** « 3 j 4 h » · « 2 h 14 min » · « 5 min 20 s » · « 45 s ». */
    private static String human(long sec) {
        if (sec <= 0) return "0 s";
        long d = sec / 86400, h = (sec % 86400) / 3600, m = (sec % 3600) / 60, s = sec % 60;
        if (d > 0) return h > 0 ? d + " j " + h + " h" : d + " j";
        if (h > 0) return m > 0 ? h + " h " + m + " min" : h + " h";
        if (m > 0) return s > 0 ? m + " min " + s + " s" : m + " min";
        return s + " s";
    }

    // ══ ONGLET SIGNALEMENTS ═══════════════════════════════════════════════
    private void renderReports(DrawContext ctx, int x, int y, int w, int h, int mx, int my) {
        if (!can(StaffUiPayload.P_REPORTS)) {
            HarborLayout.label(ctx, textRenderer, lblNoReports, x, y, w, Math.min(h, 30), RED_INK);
            return;
        }
        int n = data.reports().size();
        if (n == 0) {
            HarborLayout.label(ctx, textRenderer, lblEmptyReports, x, y, w, Math.min(h, 30), INK_SOFT);
            return;
        }
        int rowH = MathHelper.clamp(h / 4, 24, 34);
        int gap = 3;
        rowStep = rowH + gap;
        int total = n * rowStep - gap;
        maxScroll = Math.max(0, total - h);
        scroll[T_REPORTS] = MathHelper.clamp(scroll[T_REPORTS], 0, maxScroll);
        boolean bar = maxScroll > 0;
        int rowW = w - (bar ? 6 : 0);
        listRect = new int[]{x, y, w, h};

        int actW = Math.min(56, rowW / 4);
        int bh = Math.min((rowH - 10) / 2, 14);
        int sc = (int) scroll[T_REPORTS];
        int first = MathHelper.clamp(sc / rowStep, 0, n - 1);
        int last = MathHelper.clamp((sc + h) / rowStep, 0, n - 1);

        ctx.enableScissor(x, y, x + w, y + h);
        for (int i = first; i <= last; i++) {
            StaffUiPayload.Report r = data.reports().get(i);
            int ry = y - sc + i * rowStep;
            ctx.drawTexture(TEX_SHADOW, x, ry, rowW, rowH, 0, 0, SHADOW_W, SHADOW_H, SHADOW_W, SHADOW_H);
            int axr = x + rowW - actW - 4;
            btnClipped(ctx, axr, ry + 4, actW, bh, B_RESOLVE, mx, my,
                    TEAL, A_REPORT_RESOLVE, r.id(), StaffUiPayload.P_REPORTS, y, y + h);
            btnClipped(ctx, axr, ry + 6 + bh, actW, bh, B_GOTO, mx, my,
                    LILAC, A_REPORT_GOTO, i, StaffUiPayload.P_TP, y, y + h);
            // clic sur le corps de la ligne → sélectionne la cible dans JOUEURS
            zones.add(new int[]{x, Math.max(y, ry), axr - 4, Math.min(y + h, ry + rowH),
                    A_REPORT_SELECT, i});
        }
        ctx.draw();
        for (int i = first; i <= last; i++) {
            int ry = y - sc + i * rowStep;
            int tw = rowW - actW - 16;
            if (rHeadFitW[i] != tw) { rHeadFitW[i] = tw; rHeadFit[i] = clipText(rHead[i], tw); }
            if (rReasonFitW[i] != tw) { rReasonFitW[i] = tw; rReasonFit[i] = clipText(rReason[i], tw); }
            ctx.drawText(textRenderer, rHeadFit[i], x + 6, ry + 4, PLATE_CREAM, false);
            ctx.drawText(textRenderer, rReasonFit[i], x + 6, ry + 15, PLATE_SOFT, false);
            if (rowH >= 30) ctx.drawText(textRenderer, rTime[i], x + 6, ry + rowH - 11, MUTED_TXT, false);
        }
        ctx.disableScissor();
        if (bar) scrollbarPx(ctx, x + w - 4, y, h, total);
    }

    // ══ ONGLET HISTORIQUE ═════════════════════════════════════════════════
    private void renderHistory(DrawContext ctx, int x, int y, int w, int h, int mx, int my) {
        int n = data.history().size();
        if (n == 0) {
            HarborLayout.label(ctx, textRenderer, lblEmptyHist, x, y, w, Math.min(h, 30), INK_SOFT);
            return;
        }
        int rowH = MathHelper.clamp(h / 9, 14, 20);
        int gap = 2;
        rowStep = rowH + gap;
        int total = n * rowStep - gap;
        maxScroll = Math.max(0, total - h);
        scroll[T_HISTORY] = MathHelper.clamp(scroll[T_HISTORY], 0, maxScroll);
        boolean bar = maxScroll > 0;
        int rowW = w - (bar ? 6 : 0);
        listRect = new int[]{x, y, w, h};

        int sc = (int) scroll[T_HISTORY];
        int first = MathHelper.clamp(sc / rowStep, 0, n - 1);
        int last = MathHelper.clamp((sc + h) / rowStep, 0, n - 1);

        ctx.enableScissor(x, y, x + w, y + h);
        for (int i = first; i <= last; i++) {
            int ry = y - sc + i * rowStep;
            HarborShaders.rrect(ctx, x, ry, rowW, rowH, 4, PLATE_BG);
        }
        ctx.draw();
        int actW = Math.min(84, rowW / 3);
        for (int i = first; i <= last; i++) {
            StaffUiPayload.Hist hh = data.history().get(i);
            int ry = y - sc + i * rowStep;
            HarborLayout.left(ctx, textRenderer, hAction[i], x + 6, ry, rowH, actionColor(hh.action()));
            int detailRight = x + rowW - 6;
            HarborLayout.right(ctx, textRenderer, hDetail[i], detailRight, ry, rowH, MUTED_TXT);
            int tw = detailRight - textRenderer.getWidth(hDetail[i]) - 8 - (x + 6 + actW);
            if (hWhoFitW[i] != tw) { hWhoFitW[i] = tw; hWhoFit[i] = clipText(hWho[i], tw); }
            HarborLayout.left(ctx, textRenderer, hWhoFit[i], x + 6 + actW, ry, rowH, PLATE_CREAM);
        }
        ctx.disableScissor();
        if (bar) scrollbarPx(ctx, x + w - 4, y, h, total);
    }

    // ══ HELPERS DE DESSIN ═════════════════════════════════════════════════

    /** barre de défilement en PIXELS (la version du kit raisonne en lignes). */
    private void scrollbarPx(DrawContext ctx, int sx, int sy, int viewH, int total) {
        float frac = viewH / (float) total;
        float thumbH = Math.max(12, viewH * frac);
        float pos = maxScroll <= 0 ? 0 : scroll[tab] / maxScroll;
        HarborShaders.rrect(ctx, sx, sy, 3, viewH, 1.5f, 0x3A190D06);
        HarborShaders.rrect(ctx, sx, sy + (viewH - thumbH) * pos, 3, thumbH, 1.5f, 0xCC2A1608);
    }

    /**
     * Touche du kit + enregistrement de sa zone. {@code permBit} = 0 si l'action
     * ne demande aucun nœud ; sinon le bouton est GRISÉ et sa zone n'est pas
     * enregistrée quand le nœud manque, et le survol affiche la raison.
     * (Ce n'est que de l'affichage : le serveur revérifie de toute façon.)
     */
    private void btn(DrawContext ctx, int x, int y, int w, int h, int slot, int mx, int my,
                     int accent, int action, int index, int permBit) {
        boolean ok = permBit == 0 || can(permBit);
        boolean hov = HarborLayout.hit(mx, my, x, y, w, h);
        HarborLayout.button(ctx, textRenderer, x, y, w, h, bt(slot, w - 10), hov && ok, ok, accent);
        if (ok) zones.add(new int[]{x, y, x + w, y + h, action, index});
        else if (hov) hoverDenied = node(permBit);
    }

    /** même chose, mais dans une liste défilante : le survol et la zone sont
     *  bornés à la fenêtre visible (une touche à moitié sortie ne se clique pas). */
    private void btnClipped(DrawContext ctx, int x, int y, int w, int h, int slot,
                            int mx, int my, int accent, int action, int index, int permBit,
                            int clipTop, int clipBottom) {
        boolean ok = permBit == 0 || can(permBit);
        boolean inView = y >= clipTop && y + h <= clipBottom;
        boolean hov = inView && HarborLayout.hit(mx, my, x, y, w, h);
        HarborLayout.button(ctx, textRenderer, x, y, w, h, bt(slot, w - 10), hov && ok, ok, accent);
        if (!inView) return;
        if (ok) zones.add(new int[]{x, y, x + w, y + h, action, index});
        else if (hov) hoverDenied = node(permBit);
    }

    private static String actionIcon(String a) {
        return switch (a) {
            case "mute" -> "🔇"; case "unmute" -> "🔊"; case "kick" -> "👢"; case "ban" -> "🔨";
            case "unban" -> "♻"; case "freeze" -> "❄"; case "unfreeze" -> "✔"; case "warn" -> "⚠";
            case "clearchat" -> "🧹"; default -> "•";
        };
    }

    private static int actionColor(String a) {
        return switch (a) {
            case "ban", "kick" -> 0xFFFFAFA4; case "mute", "warn" -> GOLD;
            case "freeze" -> ICE; default -> GREEN;
        };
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

    // ══ ENTRÉES ═══════════════════════════════════════════════════════════

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        for (int i = zones.size() - 1; i >= 0; i--) {
            int[] z = zones.get(i);
            if (mx < z[0] || mx > z[2] || my < z[1] || my > z[3]) continue;
            handleZone(z[4], z[5]);
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    private void handleZone(int action, int index) {
        String target = selectedName();
        switch (action) {
            case A_TAB -> {
                if (tab != index) {
                    tab = index;
                    banArm = -1;
                    sfx(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, 1.1f);
                }
            }
            case A_SELPLAYER -> {
                selPlayer = index;
                banArm = -1;
                sfx(gg.echelon.harbor.HarborSounds.UI_SELECT, 1.3f);
            }
            case A_DURCYCLE -> {
                durIdx = (durIdx + 1) % DURS.length;
                sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.5f);
            }
            case A_MUTE -> act((byte) 1, target, true);
            case A_UNMUTE -> act((byte) 2, target, false);
            case A_KICK -> act((byte) 3, target, true);
            case A_BAN -> {
                // action lourde : premier clic = armement, second = envoi
                if (banArm != selPlayer) {
                    banArm = selPlayer;
                    banArmAt = Util.getMeasuringTimeMs();
                    flash(tr("harbor.ui.staff.ban_arm"), GOLD);
                    sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 0.8f);
                } else {
                    banArm = -1;
                    act((byte) 4, target, true);
                }
            }
            case A_UNBAN -> act((byte) 5, target, false);
            case A_FREEZE -> act((byte) 6, target, false);
            case A_WARN -> act((byte) 7, target, true);
            case A_SPECTATE -> {
                if (target == null) { flash(tr("harbor.ui.staff.pick"), RED_INK); return; }
                send((byte) 11, target, "", "", 0);
                sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.3f);
                close();
            }
            case A_CLEARALL -> {
                send((byte) 8, "", "", "", 0);
                flash(tr("harbor.ui.staff.done"), GREEN);
                sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.3f);
            }
            case A_CLEARONE -> {
                if (target == null) { flash(tr("harbor.ui.staff.pick"), RED_INK); return; }
                send((byte) 9, target, "", "", 0);
                flash(tr("harbor.ui.staff.done"), GREEN);
                sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.3f);
            }
            case A_LIFT -> {
                if (index < 0 || index >= data.sanctions().size()) return;
                StaffUiPayload.Sanc s = data.sanctions().get(index);
                send(s.kind().equals("ban") ? (byte) 5 : (byte) 2, s.target(), "", "", 0);
                flash(tr("harbor.ui.staff.done"), GREEN);
                sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.4f);
            }
            case A_REPORT_RESOLVE -> {
                send((byte) 10, "", "", "", index);
                flash(tr("harbor.ui.staff.done"), GREEN);
                sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.3f);
            }
            case A_REPORT_GOTO -> {
                if (index < 0 || index >= data.reports().size()) return;
                send((byte) 11, data.reports().get(index).target(), "", "", 0);
                sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.3f);
                close();
            }
            case A_REPORT_SELECT -> {
                if (index < 0 || index >= data.reports().size()) return;
                int k = indexOfOnline(data.reports().get(index).target());
                if (k < 0) { flash(tr("harbor.ui.staff.offline"), GOLD); return; }
                selPlayer = k;
                banArm = -1;
                tab = T_PLAYERS;
                if (searchField != null) { searchField.setText(""); filterKey = " "; }
                sfx(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, 1.2f);
            }
        }
    }

    /** envoie une action ciblée. {@code needReason} : refuse localement une
     *  raison vide — le serveur l'exige aussi, ceci évite juste l'aller-retour. */
    private void act(byte op, String target, boolean needReason) {
        if (target == null) { flash(tr("harbor.ui.staff.pick"), RED_INK); return; }
        String reason = reasonField == null ? "" : reasonField.getText().trim();
        if (needReason && reason.isEmpty()) {
            flash(tr("harbor.ui.staff.reason_required"), RED_INK);
            sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 0.7f);
            return;
        }
        send(op, target, DURS[durIdx], reason, 0);
        if (reasonField != null && needReason) reasonField.setText("");
        flash(tr("harbor.ui.staff.done"), GREEN);
        sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.3f);
    }

    private void flash(String msg, int color) {
        status = msg;
        statusColor = color;
        msgAt = Util.getMeasuringTimeMs();
    }

    private int indexOfOnline(String name) {
        for (int i = 0; i < data.players().size(); i++)
            if (data.players().get(i).name().equalsIgnoreCase(name)) return i;
        return -1;
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double hAmount, double vAmount) {
        // molette ACTIVE seulement au-dessus de la liste de l'onglet courant, et
        // bornée à la géométrie RÉELLE du dernier rendu.
        if (listRect != null && HarborLayout.hit(mx, my, listRect[0], listRect[1], listRect[2], listRect[3])) {
            scroll[tab] = MathHelper.clamp(scroll[tab] - (float) vAmount * rowStep * 0.7f, 0, maxScroll);
            return true;
        }
        return super.mouseScrolled(mx, my, hAmount, vAmount);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        // Échap désarme d'abord un ban en attente de confirmation
        if (keyCode == 256 && banArm >= 0) { banArm = -1; return true; }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }
}
