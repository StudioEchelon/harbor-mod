package gg.echelon.harbor.client;

import com.mojang.blaze3d.systems.RenderSystem;
import gg.echelon.harbor.network.ClanActionPayload;
import gg.echelon.harbor.network.ClanUiPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static gg.echelon.harbor.client.HarborUi.*;

/**
 * ÉCRAN DE CLAN — dossier bleu royal plein écran sur verre dépoli (DA /rang,
 * marché, donjons). Quatre onglets : ÉQUIPAGE (emblème, statistiques, membres
 * avec tête de skin / statut / contribution + actions capitaine), INVITATIONS
 * (envoyer avec autocomplétion, en attente, reçues), CLASSEMENT (podium),
 * ÉVÉNEMENTS (branché sur ClanEvents + historique).
 *
 * <p>Toute la logique est serveur : l'écran n'envoie que des {@link ClanActionPayload}
 * et redessine l'état complet reçu ({@link ClanUiPayload}). Rafraîchi toutes les
 * 2 s TANT QUE l'écran est ouvert, jamais par tick de jeu.
 *
 * <p>Rendu en 3 passes strictes : formes SDF → têtes de skin (une seule passe
 * texturée) → texte. Jamais deux VertexConsumers entrelacés.
 */
public class ClanScreen extends Screen {

    private static final int W = 566, H = 372;
    private static final int MAX_MEMBERS = 8;
    private static final int REFRESH_TICKS = 40;   // 2 s

    private static final String[] TABS_CLAN_KEYS = {"harbor.ui.clan.tab.crew", "harbor.ui.clan.tab.invites", "harbor.ui.clan.tab.ranking", "harbor.ui.clan.tab.events"};
    private static final String[] TABS_SOLO_KEYS = {"harbor.ui.clan.tab.found", "harbor.ui.clan.tab.invites", "harbor.ui.clan.tab.ranking", "harbor.ui.clan.tab.events"};

    private static String[] tabLabels(String[] keys) {
        String[] out = new String[keys.length];
        for (int i = 0; i < out.length; i++) out[i] = tr(keys[i]);
        return out;
    }

    // ── couleurs SPÉCIFIQUES à l'écran (le reste vient des tokens HarborLayout) ──
    private static final int OFFLINE = 0xFF6E7F8A;        // pastille hors ligne
    private static final int POINTS = 0xFF9BE8A7;         // vert clair des points/contributions
    private static final int ERROR_TEXT = 0xFFFF6A5A;     // message d'erreur / temps critique
    private static final int CREAM_DIM = 0x99F2E9DA;      // crème atténuée (membre hors ligne)
    private static final int CREAM_FAINT = 0x55F2E9DA;    // crème très atténuée (slot libre)
    private static final int FIELD_BG = 0x66101C2E;       // fond de champ de saisie
    private static final int FIELD_LINE = 0x33FFFFFF;     // liseré de champ au repos
    private static final int FIELD_OK = 0x805AE68C;       // liseré de champ valide
    private static final int PILL_ON = 0x662AA88C;        // pilule de suggestion survolée
    private static final int PODIUM_BG = 0x33F2B33D;      // fond de ligne du podium
    private static final int EMPTY_SLOT = 0x1AFFFFFF;     // place libre d'équipage
    private static final int HEAD_BG_OFF = 0x44101C2E;    // socle de tête hors ligne
    private static final int HEAD_BG_ON = 0x552AA88C;     // socle de tête en ligne
    private static final int EMBLEM_SHADOW = 0x9A060B0F;  // ombre portée de l'emblème
    private static final int EMBLEM_RING = 0x44FFFFFF;    // liseré de l'emblème
    private static final int BAR_BG = 0x8010181E;         // piste de la barre de temps

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy")
            .withZone(ZoneId.systemDefault());

    /** cache des Text (zéro allocation par frame une fois chaud). */
    private static final Map<String, Text> TXT = new HashMap<>();
    private static final Map<String, Text> BIG = new HashMap<>();

    private static Text ct(String s) {
        if (TXT.size() > 320) TXT.clear();
        return TXT.computeIfAbsent(s, HarborUi::t);
    }

    private static Text cbig(String s) {
        if (BIG.size() > 80) BIG.clear();
        return BIG.computeIfAbsent(s, HarborUi::big);
    }

    // ── état ──────────────────────────────────────────────────────────
    private ClanUiPayload data;
    private int tab = 0;
    private long openedAt, tabAt;
    private boolean captured;
    private int refreshTimer;
    private String error = "", info = "";
    private long msgAt;

    private TextFieldWidget nameField, inviteField;
    private String lastQuery = "";
    private final List<String> suggestions = new ArrayList<>(6);

    private float scroll, scrollTarget;

    // zones cliquables (réutilisées d'une frame à l'autre)
    private final List<int[]> zones = new ArrayList<>(32);   // x0,y0,x1,y1,action,index
    private int hoverTab = -1;

    // passe têtes de skin
    private static final class Head { float x, y, s; Identifier skin; }
    private final Head[] heads = new Head[MAX_MEMBERS];
    private int headCount;

    // actions
    private static final int A_LEAVE = 1, A_CREATE = 2, A_INVITE = 3, A_KICK = 4,
            A_PROMOTE = 5, A_ACCEPT = 6, A_REFUSE = 7, A_SUGGEST = 8;

    public ClanScreen(ClanUiPayload data) {
        super(Text.translatable("harbor.ui.clan.title"));
        this.data = data;
        for (int i = 0; i < heads.length; i++) heads[i] = new Head();
    }

    public void update(ClanUiPayload d) {
        boolean was = data.hasClan();
        this.data = d;
        if (was != d.hasClan()) { tab = 0; scroll = scrollTarget = 0; }
    }

    private int px() { return width / 2 - W / 2; }
    private int py() { return height / 2 - H / 2; }

    @Override
    protected void init() {
        openedAt = tabAt = Util.getMeasuringTimeMs();
        if (!captured) {
            FrostedBackground.capture();
            captured = true;
            sfx(gg.echelon.harbor.HarborSounds.UI_FOLDER_OPEN, 1.0f);
        }
        nameField = new TextFieldWidget(textRenderer, px() + 40, py() + 120, 190, 14, Text.literal(""));
        nameField.setPlaceholder(Text.translatable("harbor.ui.clan.name_placeholder"));
        nameField.setDrawsBackground(false);
        nameField.setMaxLength(16);
        nameField.setEditableColor(CREAM & 0xFFFFFF);
        addDrawableChild(nameField);

        inviteField = new TextFieldWidget(textRenderer, px() + 40, py() + 120, 190, 14, Text.literal(""));
        inviteField.setPlaceholder(Text.translatable("harbor.ui.clan.invite_placeholder"));
        inviteField.setDrawsBackground(false);
        inviteField.setMaxLength(16);
        inviteField.setEditableColor(CREAM & 0xFFFFFF);
        addDrawableChild(inviteField);
    }

    @Override
    public void tick() {
        // rafraîchissement UNIQUEMENT tant que l'écran est ouvert
        if (++refreshTimer >= REFRESH_TICKS) {
            refreshTimer = 0;
            send((byte) 0, "");
        }
    }

    private void send(byte op, String arg) {
        if (client != null && client.getNetworkHandler() != null) {
            ClientPlayNetworking.send(new ClanActionPayload(op, arg));
        }
    }

    private void act(byte op, String arg, String feedback) {
        send(op, arg);
        info = feedback;
        error = "";
        msgAt = Util.getMeasuringTimeMs();
        sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.3f);
    }

    @Override
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        // NO-OP : fond peint en tête de render(), sinon super.render() le repeindrait par-dessus l'UI
    }

    // ── rendu ─────────────────────────────────────────────────────────
    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        FrostedBackground.draw(ctx, width, height);
        long now = Util.getMeasuringTimeMs();

        float open = ease(MathHelper.clamp((now - openedAt) / 260f, 0f, 1f));
        float tabIn = ease(MathHelper.clamp((now - tabAt) / 170f, 0f, 1f));
        int x = px(), y = py() + (int) ((1 - open) * 26);

        scroll += (scrollTarget - scroll) * MathHelper.clamp(delta * 0.45f, 0.06f, 1f);

        zones.clear();
        headCount = 0;

        hoverTab = HarborUi.folder(ctx, textRenderer, x, y, W, H,
                data.hasClan() ? tabLabels(TABS_CLAN_KEYS) : tabLabels(TABS_SOLO_KEYS), tab, mouseX, mouseY, CYAN, CYAN_DARK);
        int bodyY = HarborUi.bodyY(y);

        // pilule d'identité en haut à droite
        String badge = data.hasClan()
                ? tr("harbor.ui.clan.badge", data.tag(), data.points())
                : tr("harbor.ui.clan.badge_none");
        HarborLayout.badge(ctx, textRenderer, ct(badge), x + W - HarborLayout.PAD,
                HarborLayout.titleY(bodyY), 18,
                data.hasClan() ? HarborLayout.GOLD : HarborLayout.PALE);

        // décalage d'entrée d'onglet (ease-out, ~170 ms)
        int ox = (int) ((1 - tabIn) * 22);
        int alpha = (int) (0x40 + 0xBF * tabIn) << 24;

        nameField.visible = !data.hasClan() && tab == 0;
        inviteField.visible = data.hasClan() && tab == 1 && data.leader();

        switch (tab) {
            case 0 -> { if (data.hasClan()) renderCrew(ctx, x + ox, bodyY, mouseX, mouseY, now, alpha);
                        else renderFound(ctx, x + ox, bodyY, mouseX, mouseY, alpha); }
            case 1 -> renderInvites(ctx, x + ox, bodyY, mouseX, mouseY, alpha);
            case 2 -> renderRanking(ctx, x + ox, bodyY, mouseX, mouseY, alpha);
            default -> renderEvents(ctx, x + ox, bodyY, mouseX, mouseY, now, alpha);
        }

        // PASSE 2 : têtes de skin (une seule passe texturée, jamais entrelacée)
        drawHeads(ctx);

        // message d'action éphémère (3 s)
        if (now - msgAt < 3000 && !(info.isEmpty() && error.isEmpty())) {
            String m = error.isEmpty() ? info : error;
            ctx.drawText(textRenderer, ct(m), x + HarborLayout.PAD, y + H - 6,
                    error.isEmpty() ? HarborLayout.GREEN : ERROR_TEXT, false);
        }

        super.render(ctx, mouseX, mouseY, delta);
    }

    private static float ease(float t) { return 1 - (1 - t) * (1 - t); }

    /** PASSE 2 : toutes les têtes d'un coup, entre les formes et le texte. */
    private void drawHeads(DrawContext ctx) {
        if (headCount == 0) return;
        ctx.draw();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        for (int i = 0; i < headCount; i++) {
            Head h = heads[i];
            int hx = (int) h.x, hy = (int) h.y, s = (int) h.s;
            ctx.drawTexture(h.skin, hx, hy, s, s, 8f, 8f, 8, 8, 64, 64);      // visage
            ctx.drawTexture(h.skin, hx, hy, s, s, 40f, 8f, 8, 8, 64, 64);     // calotte
        }
        ctx.draw();
        RenderSystem.disableBlend();
    }

    private void queueHead(float x, float y, float size, java.util.UUID id) {
        if (headCount >= heads.length || client == null || client.getNetworkHandler() == null) return;
        var entry = client.getNetworkHandler().getPlayerListEntry(id);
        if (entry == null || entry.getSkinTextures() == null) return;
        Head h = heads[headCount++];
        h.x = x; h.y = y; h.s = size;
        h.skin = entry.getSkinTextures().texture();
    }

    // ── onglet 0a : SANS CLAN → fonder ───────────────────────────────
    private void renderFound(DrawContext ctx, int x, int bodyY, int mouseX, int mouseY, int alpha) {
        titleLine(ctx, x, bodyY, tr("harbor.ui.clan.found_headline"));

        int cx = x + HarborLayout.PAD, cy = HarborLayout.contentY(bodyY), cw = W - 2 * HarborLayout.PAD;
        HarborShaders.rrect(ctx, cx, cy, cw, 128, 12, HarborLayout.PANEL_BG);
        ctx.drawText(textRenderer, ct(tr("harbor.ui.clan.found_desc1")),
                cx + 18, cy + 16, HarborLayout.PALE, false);
        ctx.drawText(textRenderer, ct(tr("harbor.ui.clan.found_desc2")),
                cx + 18, cy + 29, HarborLayout.PALE, false);

        // champ + aperçu du tag en direct
        String raw = nameField.getText().trim();
        boolean okLen = raw.length() >= 3 && raw.length() <= 16;
        boolean okChars = raw.matches("[A-Za-z0-9_-]*");
        boolean ok = okLen && okChars && !raw.isEmpty();

        nameField.setX(cx + 20);
        nameField.setY(cy + 58);
        HarborShaders.rrect(ctx, cx + 12, cy + 50, 210, 28, 9, FIELD_BG);
        HarborShaders.embossInset(ctx, cx + 12, cy + 50, 210, 28, 9);   // champ creusé
        HarborShaders.outline(ctx, cx + 12, cy + 50, 210, 28, 9, 1.2f,
                ok ? FIELD_OK : FIELD_LINE);

        // badge du tag généré
        String tag = raw.isEmpty() ? "····" : raw.substring(0, Math.min(4, raw.length())).toUpperCase();
        emblem(ctx, cx + 244, cy + 46, 36, tag, tagColor(tag));
        ctx.drawText(textRenderer, ct(tr("harbor.ui.clan.your_tag")), cx + 244, cy + 86, HarborLayout.PALE, false);

        String hint = raw.isEmpty() ? tr("harbor.ui.clan.hint_len")
                : !okLen ? tr("harbor.ui.clan.hint_len_current", raw.length())
                : !okChars ? tr("harbor.ui.clan.hint_chars")
                : tr("harbor.ui.clan.hint_ready");
        ctx.drawText(textRenderer, ct(hint), cx + 12, cy + 84, ok ? HarborLayout.GREEN : HarborLayout.GOLD, false);

        int bx = cx + 12, by = cy + 100, bw = 200, bh = 22;
        HarborLayout.button(ctx, textRenderer, bx, by, bw, bh, tr("harbor.ui.clan.found_button"),
                HarborLayout.hit(mouseX, mouseY, bx, by, bw, bh), ok, TEAL);
        if (ok) zones.add(new int[]{bx, by, bx + bw, by + bh, A_CREATE, 0});

        // raccourci invitations
        int nOffers = data.offers().size();
        ctx.drawText(textRenderer, ct(nOffers == 0
                        ? tr("harbor.ui.clan.no_offers")
                        : tr("harbor.ui.clan.offers_waiting", nOffers)),
                cx, cy + 148, nOffers == 0 ? HarborLayout.PALE : HarborLayout.GOLD, false);
    }

    // ── onglet 0b : MON ÉQUIPAGE ─────────────────────────────────────
    private void renderCrew(DrawContext ctx, int x, int bodyY, int mouseX, int mouseY, long now, int alpha) {
        titleLine(ctx, x, bodyY, data.name());

        // colonne gauche : emblème + statistiques
        int cx = x + HarborLayout.PAD, cy = HarborLayout.contentY(bodyY), cw = 158;
        HarborShaders.rrect(ctx, cx, cy, cw, H - 96, 12, HarborLayout.PANEL_BG);
        emblem(ctx, cx + cw / 2 - 28, cy + 14, 56, data.tag(), tagColor(data.tag()));

        // nom d'équipage CENTRÉ dans la colonne : display si ça rentre, sinon repli
        // fonte lisible TRONQUÉE (le clamp de HarborLayout.title est aligné à gauche,
        // il ne convient pas ici — même règle de bascule, centrage conservé)
        Text nm = cbig(data.name());
        int nw = textRenderer.getWidth(nm);
        if (nw <= cw - 16) {
            HarborLayout.label(ctx, textRenderer, nm, cx, cy + 78, cw, HarborLayout.TEXT_H, CREAM);
        } else {
            HarborLayout.label(ctx, textRenderer, ct(trim(data.name(), cw - 16)),
                    cx, cy + 80, cw, HarborLayout.TEXT_H, CREAM);
        }

        String[][] stats = {
                {tr("harbor.ui.clan.stat.points"), String.valueOf(data.points())},
                {tr("harbor.ui.clan.stat.members"), data.members().size() + "/" + MAX_MEMBERS},
                {tr("harbor.ui.clan.stat.wins"), String.valueOf(data.eventsWon())},
                {tr("harbor.ui.clan.stat.founded"), data.createdAt() > 0 ? DATE.format(Instant.ofEpochSecond(data.createdAt())) : "—"},
        };
        for (int i = 0; i < stats.length; i++) {
            int sy = cy + 100 + i * 26;
            HarborShaders.rrect(ctx, cx + 10, sy, cw - 20, 22, 8, HarborLayout.SLOT_BG);
            HarborShaders.embossInset(ctx, cx + 10, sy, cw - 20, 22, 8);   // carte creusée
            HarborLayout.left(ctx, textRenderer, ct(stats[i][0]), cx + 18, sy, 22, HarborLayout.PALE);
            // valeurs alignées à DROITE (colonne nette, plus de zigzag)
            HarborLayout.right(ctx, textRenderer, ct(stats[i][1]), cx + cw - 18, sy, 22, HarborLayout.GOLD);
        }

        int qx = cx + 10, qy = cy + H - 96 - 32, qw = cw - 20, qh = 22;
        HarborLayout.button(ctx, textRenderer, qx, qy, qw, qh, tr("harbor.ui.clan.leave"),
                HarborLayout.hit(mouseX, mouseY, qx, qy, qw, qh), true, RED);
        zones.add(new int[]{qx, qy, qx + qw, qy + qh, A_LEAVE, 0});

        // colonne droite : les membres
        int lx = cx + cw + 12, lw = W - 2 * HarborLayout.PAD - cw - 12;
        HarborShaders.rrect(ctx, lx, cy, lw, H - 96, 12, HarborLayout.PANEL_BG);
        ctx.drawText(textRenderer, ct(tr("harbor.ui.clan.crew_header")), lx + 14, cy + 12, HarborLayout.PALE, false);
        ctx.drawText(textRenderer, ct(tr("harbor.ui.clan.contribution")), lx + lw - 14 - textRenderer.getWidth(ct(tr("harbor.ui.clan.contribution"))),
                cy + 12, CREAM_FAINT, false);

        var members = data.members();
        int ry = cy + 30, rowH = HarborLayout.ROW_H;
        // gouttière d'actions RÉSERVÉE pour toutes les lignes (même sans bouton) :
        // la colonne de contributions reste alignée d'une ligne à l'autre
        int actW = data.leader() ? 46 : 0;
        for (int i = 0; i < members.size(); i++) {
            var m = members.get(i);
            float rowEase = ease(MathHelper.clamp((now - tabAt - 30L * i) / 200f, 0f, 1f));
            int rx = lx + 8 - (int) ((1 - rowEase) * 24);
            int rw = lw - 16, rh = rowH - 3;
            boolean hov = HarborLayout.hit(mouseX, mouseY, rx, ry, rw, rh);
            HarborLayout.rowBg(ctx, rx, ry, rw, rh, false, hov);

            // socle de la tête (dessiné AVANT la passe texturée)
            HarborShaders.rrect(ctx, rx + 7, ry + 4, 20, 20, 5, m.online() ? HEAD_BG_ON : HEAD_BG_OFF);
            queueHead(rx + 8, ry + 5, 18, m.id());

            int ptsRight = rx + rw - 10 - actW;
            int textMax = ptsRight - 44 - (rx + 34) - HarborLayout.GAP;
            ctx.drawText(textRenderer, ct(trim(m.name(), textMax)), rx + 34, ry + 4,
                    m.online() ? CREAM : CREAM_DIM, false);

            // pastille de statut + rang
            HarborShaders.rrect(ctx, rx + 34, ry + 18, 5, 5, 2.5f, m.online() ? HarborLayout.GREEN : OFFLINE);
            String sub = (m.captain() ? tr("harbor.ui.clan.role.captain") : tr("harbor.ui.clan.role.sailor")) + " · "
                    + (m.online() ? tr("harbor.ui.clan.online") : tr("harbor.ui.clan.last_seen", ago(m.lastSeen())));
            ctx.drawText(textRenderer, ct(trim(sub, textMax - 10)), rx + 44, ry + 16,
                    m.captain() ? HarborLayout.GOLD : HarborLayout.SUBTLE, false);

            // contribution : colonne alignée à DROITE
            HarborLayout.right(ctx, textRenderer, ct("◆ " + m.contribution()), ptsRight, ry, rh, POINTS);

            // actions capitaine
            if (data.leader() && !m.captain()) {
                int ax = rx + rw - 44, ay = ry + 5, as = 18;
                HarborLayout.iconButton(ctx, textRenderer, ax, ay, as, "⬆",
                        HarborLayout.hit(mouseX, mouseY, ax, ay, as, as), HarborLayout.TEAL);
                zones.add(new int[]{ax, ay, ax + as, ay + as, A_PROMOTE, i});
                HarborLayout.iconButton(ctx, textRenderer, ax + 22, ay, as, "✕",
                        HarborLayout.hit(mouseX, mouseY, ax + 22, ay, as, as), RED);
                zones.add(new int[]{ax + 22, ay, ax + 22 + as, ay + as, A_KICK, i});
            }
            ry += rowH;
        }

        for (int i = members.size(); i < MAX_MEMBERS; i++) {
            HarborShaders.rrect(ctx, lx + 8, ry, lw - 16, rowH - 3, 9, EMPTY_SLOT);
            HarborLayout.left(ctx, textRenderer, ct(tr("harbor.ui.clan.free_slot")),
                    lx + 42, ry, rowH - 3, CREAM_FAINT);
            ry += rowH;
        }
    }

    // ── onglet 1 : INVITATIONS ───────────────────────────────────────
    private void renderInvites(DrawContext ctx, int x, int bodyY, int mouseX, int mouseY, int alpha) {
        titleLine(ctx, x, bodyY, tr("harbor.ui.clan.invites_headline"));
        int cx = x + HarborLayout.PAD, cy = HarborLayout.contentY(bodyY), cw = W - 2 * HarborLayout.PAD;

        if (!data.hasClan()) {
            HarborShaders.rrect(ctx, cx, cy, cw, H - 96, 12, HarborLayout.PANEL_BG);
            ctx.drawText(textRenderer, ct(tr("harbor.ui.clan.received")), cx + 16, cy + 12, HarborLayout.PALE, false);
            var offers = data.offers();
            if (offers.isEmpty()) {
                ctx.drawText(textRenderer, ct(tr("harbor.ui.clan.no_received")),
                        cx + 16, cy + 36, HarborLayout.PALE, false);
                return;
            }
            int ry = cy + 32;
            for (int i = 0; i < offers.size() && i < 8; i++) {
                var o = offers.get(i);
                int ax = cx + cw - 10 - 164;
                boolean hovRow = HarborLayout.hit(mouseX, mouseY, cx + 10, ry, cw - 20, 34);
                HarborLayout.rowBg(ctx, cx + 10, ry, cw - 20, 34, false, hovRow);
                emblem(ctx, cx + 18, ry + 5, 24, o.tag(), tagColor(o.tag()));
                int nameMax = ax - (cx + 50) - HarborLayout.GAP;
                ctx.drawText(textRenderer, ct(trim(o.clanName(), nameMax)), cx + 50, ry + 8, CREAM, false);
                ctx.drawText(textRenderer, ct(trim(tr("harbor.ui.clan.offer_info", o.members(), o.points()), nameMax)),
                        cx + 50, ry + 21, HarborLayout.PALE, false);
                HarborLayout.button(ctx, textRenderer, ax, ry + 6, 78, 22, tr("harbor.ui.clan.accept"),
                        HarborLayout.hit(mouseX, mouseY, ax, ry + 6, 78, 22), true, TEAL);
                zones.add(new int[]{ax, ry + 6, ax + 78, ry + 28, A_ACCEPT, i});
                HarborLayout.button(ctx, textRenderer, ax + 84, ry + 6, 70, 22, tr("harbor.ui.clan.refuse"),
                        HarborLayout.hit(mouseX, mouseY, ax + 84, ry + 6, 70, 22), true, RED);
                zones.add(new int[]{ax + 84, ry + 6, ax + 154, ry + 28, A_REFUSE, i});
                ry += 40;
            }
            return;
        }

        // capitaine : envoyer une invitation
        int formH = 104;
        HarborShaders.rrect(ctx, cx, cy, cw, formH, 12, HarborLayout.PANEL_BG);
        ctx.drawText(textRenderer, ct(tr("harbor.ui.clan.invite_header")), cx + 16, cy + 12, HarborLayout.PALE, false);

        if (!data.leader()) {
            ctx.drawText(textRenderer, ct(tr("harbor.ui.clan.captain_only")), cx + 16, cy + 36,
                    HarborLayout.GOLD, false);
        } else if (data.members().size() >= MAX_MEMBERS) {
            ctx.drawText(textRenderer, ct(tr("harbor.ui.clan.full")), cx + 16, cy + 36, HarborLayout.GOLD, false);
        } else {
            inviteField.setX(cx + 26);
            inviteField.setY(cy + 40);
            HarborShaders.rrect(ctx, cx + 16, cy + 32, 210, 28, 9, FIELD_BG);
            HarborShaders.embossInset(ctx, cx + 16, cy + 32, 210, 28, 9);   // champ creusé
            HarborShaders.outline(ctx, cx + 16, cy + 32, 210, 28, 9, 1.2f, FIELD_LINE);

            int bx = cx + 236, bw = 118;
            HarborLayout.button(ctx, textRenderer, bx, cy + 34, bw, 24, tr("harbor.ui.clan.invite_button"),
                    HarborLayout.hit(mouseX, mouseY, bx, cy + 34, bw, 24), true, TEAL);
            zones.add(new int[]{bx, cy + 34, bx + bw, cy + 58, A_INVITE, 0});

            // autocomplétion sur les joueurs en ligne
            refreshSuggestions();
            if (!suggestions.isEmpty()) {
                ctx.drawText(textRenderer, ct(tr("harbor.ui.clan.online_label")), cx + 16, cy + 68, HarborLayout.SUBTLE, false);
                int sx = cx + 74;
                for (int i = 0; i < suggestions.size(); i++) {
                    String s = suggestions.get(i);
                    int sw = textRenderer.getWidth(ct(s)) + 14;
                    if (sx + sw > cx + cw - 16) break;
                    boolean hov = HarborLayout.hit(mouseX, mouseY, sx, cy + 64, sw, 18);
                    HarborShaders.rrect(ctx, sx, cy + 64, sw, 18, 9, hov ? PILL_ON : HarborLayout.SLOT_BG);
                    HarborLayout.label(ctx, textRenderer, ct(s), sx, cy + 64, sw, 18,
                            hov ? CREAM : HarborLayout.PALE);
                    zones.add(new int[]{sx, cy + 64, sx + sw, cy + 82, A_SUGGEST, i});
                    sx += sw + 5;
                }
            }
        }

        // en attente
        int py2 = cy + formH + 12;
        HarborShaders.rrect(ctx, cx, py2, cw, H - 96 - formH - 12, 12, HarborLayout.PANEL_BG);
        ctx.drawText(textRenderer, ct(tr("harbor.ui.clan.pending_header")), cx + 16, py2 + 12, HarborLayout.PALE, false);
        var sent = data.sentInvites();
        if (sent.isEmpty()) {
            ctx.drawText(textRenderer, ct(tr("harbor.ui.clan.no_pending")), cx + 16, py2 + 34, HarborLayout.PALE, false);
        } else {
            for (int i = 0; i < sent.size() && i < 6; i++) {
                int ry = py2 + 30 + i * 24;
                HarborShaders.rrect(ctx, cx + 10, ry, cw - 20, 20, 8, HarborLayout.SLOT_BG);
                Text exp = ct(tr("harbor.ui.clan.expires"));
                int expW = textRenderer.getWidth(exp);
                HarborLayout.left(ctx, textRenderer,
                        ct(trim("⏳  " + sent.get(i), cw - 40 - expW - HarborLayout.GAP)),
                        cx + 20, ry, 20, CREAM);
                HarborLayout.right(ctx, textRenderer, exp, cx + cw - 20, ry, 20, HarborLayout.SUBTLE);
            }
        }
    }

    private void refreshSuggestions() {
        String q = inviteField.getText().trim().toLowerCase();
        if (q.equals(lastQuery)) return;
        lastQuery = q;
        suggestions.clear();
        if (client == null || client.getNetworkHandler() == null || client.player == null) return;
        String me = client.player.getGameProfile().getName();
        outer:
        for (var e : client.getNetworkHandler().getPlayerList()) {
            String n = e.getProfile().getName();
            if (n.equalsIgnoreCase(me)) continue;
            if (!q.isEmpty() && !n.toLowerCase().startsWith(q)) continue;
            for (var m : data.members()) if (m.name().equalsIgnoreCase(n)) continue outer;
            suggestions.add(n);
            if (suggestions.size() >= 6) break;
        }
    }

    // ── onglet 2 : CLASSEMENT ────────────────────────────────────────
    private void renderRanking(DrawContext ctx, int x, int bodyY, int mouseX, int mouseY, int alpha) {
        titleLine(ctx, x, bodyY, tr("harbor.ui.clan.ranking_headline"));
        int cx = x + HarborLayout.PAD, cy = HarborLayout.contentY(bodyY), cw = W - 2 * HarborLayout.PAD, ch = H - 96;
        HarborShaders.rrect(ctx, cx, cy, cw, ch, 12, HarborLayout.PANEL_BG);

        var list = data.ranking();
        if (list.isEmpty()) {
            ctx.drawText(textRenderer, ct(tr("harbor.ui.clan.ranking_empty")),
                    cx + 16, cy + 30, HarborLayout.PALE, false);
            return;
        }
        String[] medals = {"🥇", "🥈", "🥉"};
        int rowH = 28, visible = (ch - 24) / rowH;
        int start = (int) scroll;
        for (int i = start; i < Math.min(list.size(), start + visible); i++) {
            var r = list.get(i);
            int ry = cy + 12 + (i - start) * rowH;
            boolean podium = i < 3;
            int rh = rowH - 4;
            boolean hov = HarborLayout.hit(mouseX, mouseY, cx + 8, ry, cw - 16, rh);
            HarborLayout.rowBg(ctx, cx + 8, ry, cw - 16, rh, r.mine(), hov);
            if (podium && !r.mine()) HarborShaders.rrect(ctx, cx + 8, ry, cw - 16, rh, 9, PODIUM_BG);
            HarborLayout.label(ctx, textRenderer, ct(podium ? medals[i] : String.valueOf(i + 1)),
                    cx + 12, ry, 20, rh, podium ? HarborLayout.GOLD : CREAM_DIM);
            emblem(ctx, cx + 36, ry + 3, 18, r.tag(), tagColor(r.tag()));
            // colonnes fixes : nom (tronqué) | membres (droite) | points (droite)
            int memRight = cx + cw - 100, ptsRight = cx + cw - 24;
            HarborLayout.left(ctx, textRenderer, ct(trim(r.name(), memRight - 60 - (cx + 60))),
                    cx + 60, ry, rh, CREAM);
            HarborLayout.right(ctx, textRenderer, ct(r.members() + "/" + MAX_MEMBERS),
                    memRight, ry, rh, HarborLayout.SUBTLE);
            HarborLayout.right(ctx, textRenderer, ct("◆ " + r.points()), ptsRight, ry, rh,
                    podium ? HarborLayout.GOLD : POINTS);
        }
        // barre de défilement (primitive du kit)
        HarborLayout.scrollbar(ctx, cx + cw - 8, cy + 12, ch - 24, list.size(), visible, start);
    }

    // ── onglet 3 : ÉVÉNEMENTS ────────────────────────────────────────
    private void renderEvents(DrawContext ctx, int x, int bodyY, int mouseX, int mouseY, long now, int alpha) {
        titleLine(ctx, x, bodyY, tr("harbor.ui.clan.events_headline"));
        int cx = x + HarborLayout.PAD, cy = HarborLayout.contentY(bodyY), cw = W - 2 * HarborLayout.PAD;

        int liveH = 150;
        HarborShaders.rrect(ctx, cx, cy, cw, liveH, 12, HarborLayout.PANEL_BG);

        if (data.eventId() < 0) {
            ctx.drawText(textRenderer, ct(tr("harbor.ui.clan.no_event")), cx + 16, cy + 14, HarborLayout.PALE, false);
            ctx.drawText(textRenderer, ct(tr("harbor.ui.clan.event_hint1")),
                    cx + 16, cy + 38, HarborLayout.PALE, false);
            ctx.drawText(textRenderer, ct(tr("harbor.ui.clan.event_hint2")),
                    cx + 16, cy + 52, HarborLayout.SUBTLE, false);
        } else {
            ctx.drawText(textRenderer, ct(tr("harbor.ui.clan.event_live")), cx + 16, cy + 12, HarborLayout.GREEN, false);
            Text big = eventName(data.eventId(), true);
            int bw = textRenderer.getWidth(big);
            if (bw <= cw - 40) ctx.drawText(textRenderer, big, cx + 16, cy + 26, CREAM, false);
            else ctx.drawText(textRenderer, eventName(data.eventId(), false), cx + 16, cy + 30, CREAM, false);

            int left = data.eventSecondsLeft(), total = Math.max(1, data.eventTotal());
            float p = MathHelper.clamp(left / (float) total, 0f, 1f);
            float bw2 = cw - 32, bh = 8;
            HarborShaders.rrect(ctx, cx + 16, cy + 54, bw2, bh, bh / 2f, BAR_BG);
            HarborShaders.rrect(ctx, cx + 16, cy + 54, Math.max(bh, bw2 * p), bh, bh / 2f,
                    p < 0.2f ? ERROR_TEXT : HarborLayout.GREEN);
            Text time = ct("⏱ " + (left / 60) + " min " + String.format("%02d", left % 60) + " s");
            HarborLayout.right(ctx, textRenderer, time, cx + cw - 16, cy + 62, HarborLayout.TEXT_H + 4, HarborLayout.GOLD);
            ctx.drawText(textRenderer, ct(tr("harbor.ui.clan.event_score", data.myClanScore())),
                    cx + 16, cy + 68, POINTS, false);

            String[] medals = {"🥇", "🥈", "🥉"};
            var top = data.eventTop();
            for (int i = 0; i < top.size(); i++) {
                int ry = cy + 88 + i * 20;
                HarborShaders.rrect(ctx, cx + 16, ry, cw - 32, 18, 8, i == 0 ? PODIUM_BG : HarborLayout.SLOT_BG);
                Text sc = ct("◆ " + top.get(i).score());
                HarborLayout.left(ctx, textRenderer,
                        ct(trim(medals[i] + "  " + top.get(i).name(),
                                cw - 52 - textRenderer.getWidth(sc) - HarborLayout.GAP)),
                        cx + 26, ry, 18, i == 0 ? HarborLayout.GOLD : CREAM);
                HarborLayout.right(ctx, textRenderer, sc, cx + cw - 26, ry, 18, POINTS);
            }
        }

        // historique
        int hy = cy + liveH + 12, hh = H - 96 - liveH - 12;
        HarborShaders.rrect(ctx, cx, hy, cw, hh, 12, HarborLayout.PANEL_BG);
        ctx.drawText(textRenderer, ct(tr("harbor.ui.clan.history_header")), cx + 16, hy + 12, HarborLayout.PALE, false);
        var hist = data.history();
        if (hist.isEmpty()) {
            ctx.drawText(textRenderer, ct(tr("harbor.ui.clan.history_empty")),
                    cx + 16, hy + 34, HarborLayout.PALE, false);
        } else {
            for (int i = 0; i < hist.size() && i < 5; i++) {
                int ry = hy + 30 + i * 22;
                HarborShaders.rrect(ctx, cx + 10, ry, cw - 20, 19, 8, HarborLayout.SLOT_BG);
                Text who = ct(trim(hist.get(i).clanName(), 120));
                HarborLayout.left(ctx, textRenderer,
                        ct(trim("🏆  " + hist.get(i).eventName(),
                                cw - 40 - textRenderer.getWidth(who) - HarborLayout.GAP)),
                        cx + 20, ry, 19, CREAM);
                HarborLayout.right(ctx, textRenderer, who, cx + cw - 20, ry, 19, HarborLayout.GOLD);
            }
        }
    }

    // ── primitives ───────────────────────────────────────────────────
    /** titre de l'onglet : clamp anti-débordement délégué au kit. */
    private void titleLine(DrawContext ctx, int x, int bodyY, String label) {
        HarborLayout.title(ctx, textRenderer, x + HarborLayout.PAD, HarborLayout.titleY(bodyY),
                label, W - 2 * HarborLayout.PAD - 170, CREAM);
    }

    /** tronque un libellé à longueur variable + « … » (fonte smooth). */
    private String trim(String s, int maxW) {
        if (maxW <= 8 || textRenderer.getWidth(ct(s)) <= maxW) return s;
        return textRenderer.trimToWidth(s, maxW - 6) + "…";
    }

    /** emblème carré arrondi : disque teinté + tag centré. */
    private void emblem(DrawContext ctx, int x, int y, int size, String tag, int color) {
        HarborShaders.shadow(ctx, x, y + 2, size, size, size * 0.28f, 4f, EMBLEM_SHADOW);
        HarborShaders.rrect(ctx, x, y, size, size, size * 0.28f, color, 0, 0, 0.10f);
        HarborShaders.outline(ctx, x, y, size, size, size * 0.28f, 1.2f, EMBLEM_RING);
        HarborLayout.label(ctx, textRenderer, ct(tag), x, y, size, size, HarborLayout.NAVY);
    }

    /** couleur stable dérivée du tag (chaque équipage a sa teinte). */
    /**
     * Nom lisible d'un événement de clan, repris de la table serveur pour que
     * les deux ne divergent jamais. Forme longue = avec l'emoji ; forme courte
     * = sans, quand le cadre est trop étroit.
     */
    private static Text eventName(byte id, boolean longForm) {
        String s = gg.echelon.harbor.game.ClanEvents.plainName(id);
        if (s.isEmpty()) return ct(tr("harbor.ui.clan.event_generic"));
        if (!longForm) {
            int i = 0;
            while (i < s.length() && !Character.isLetter(s.charAt(i))) i++;
            if (i < s.length()) s = s.substring(i).trim();
        }
        return ct(s);
    }

    private static int tagColor(String tag) {
        int h = tag.hashCode();
        float hue = ((h % 360) + 360) % 360 / 360f;
        int rgb = java.awt.Color.HSBtoRGB(hue, 0.55f, 0.92f);
        return 0xFF000000 | (rgb & 0xFFFFFF);
    }

    private static String ago(long epochSec) {
        if (epochSec <= 0) return tr("harbor.ui.clan.ago.never");
        long d = Math.max(0, System.currentTimeMillis() / 1000L - epochSec);
        if (d < 60) return tr("harbor.ui.clan.ago.now");
        if (d < 3600) return tr("harbor.ui.clan.ago.min", d / 60);
        if (d < 86400) return tr("harbor.ui.clan.ago.hour", d / 3600);
        return tr("harbor.ui.clan.ago.day", d / 86400);
    }

    // ── interactions ─────────────────────────────────────────────────
    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (hoverTab >= 0 && hoverTab != tab) {
            tab = hoverTab;
            tabAt = Util.getMeasuringTimeMs();
            scroll = scrollTarget = 0;
            lastQuery = " ";
            sfx(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, 1.0f);
            return true;
        }
        for (int[] z : zones) {
            if (mx < z[0] || mx > z[2] || my < z[1] || my > z[3]) continue;
            fire(z[4], z[5]);
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    private void fire(int action, int idx) {
        switch (action) {
            case A_CREATE -> act((byte) 1, nameField.getText().trim(), tr("harbor.ui.clan.msg.founding"));
            case A_INVITE -> {
                String n = inviteField.getText().trim();
                if (n.isEmpty()) { error = tr("harbor.ui.clan.msg.enter_name"); msgAt = Util.getMeasuringTimeMs(); return; }
                act((byte) 2, n, tr("harbor.ui.clan.msg.invited", n));
                inviteField.setText("");
                lastQuery = " ";
            }
            case A_LEAVE -> act((byte) 7, "", tr("harbor.ui.clan.msg.leaving"));
            case A_KICK -> { if (idx < data.members().size()) act((byte) 5, data.members().get(idx).name(), tr("harbor.ui.clan.msg.kicked")); }
            case A_PROMOTE -> { if (idx < data.members().size()) act((byte) 6, data.members().get(idx).name(), tr("harbor.ui.clan.msg.promoted")); }
            case A_ACCEPT -> { if (idx < data.offers().size()) act((byte) 3, data.offers().get(idx).clanName(), tr("harbor.ui.clan.msg.welcome")); }
            case A_REFUSE -> { if (idx < data.offers().size()) act((byte) 4, data.offers().get(idx).clanName(), tr("harbor.ui.clan.msg.declined")); }
            case A_SUGGEST -> {
                if (idx < suggestions.size()) {
                    inviteField.setText(suggestions.get(idx));
                    lastQuery = " ";
                    sfx(gg.echelon.harbor.HarborSounds.UI_SELECT, 1.4f);
                }
            }
            default -> { }
        }
    }

    @Override
    public boolean keyPressed(int key, int scancode, int mods) {
        if (key == org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER || key == org.lwjgl.glfw.GLFW.GLFW_KEY_KP_ENTER) {
            if (nameField.visible && nameField.isFocused()) { fire(A_CREATE, 0); return true; }
            if (inviteField.visible && inviteField.isFocused()) { fire(A_INVITE, 0); return true; }
        }
        if (key == org.lwjgl.glfw.GLFW.GLFW_KEY_TAB && inviteField.visible && inviteField.isFocused()) {
            refreshSuggestions();
            if (!suggestions.isEmpty()) { inviteField.setText(suggestions.get(0)); lastQuery = " "; }
            return true;
        }
        return super.keyPressed(key, scancode, mods);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double hx, double vy) {
        if (tab == 2) {
            int visible = (H - 96 - 24) / 28;
            scrollTarget = MathHelper.clamp((float) (scrollTarget - Math.signum(vy)),
                    0f, Math.max(0, data.ranking().size() - visible));
        }
        return true;
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }
}
