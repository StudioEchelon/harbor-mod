package gg.echelon.harbor.client;

import gg.echelon.harbor.network.RaftCrewPayload;
import gg.echelon.harbor.network.RaftPreviewPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.List;

import static gg.echelon.harbor.client.HarborUi.*;

/**
 * ÉCRAN /RAFT — dossier DA donjons. Pièce centrale : la MINIATURE 3D du vrai
 * radeau du joueur (blocs réels de sa parcelle, ou de son raft-entité s'il
 * navigue), qui se met à jour toute seule quand le radeau est modifié.
 * À droite : équipage (inviter/kicker) et radeaux amis (visiter).
 */
public class RaftScreen extends Screen {

    private static final int W = 470, H = 300;
    /** cadre de la vue 3D. */
    private static final int VIEW_W = 250, VIEW_H = 152;

    // ── couleurs PROPRES à cet écran (NAVY/GREEN viennent désormais du kit) ──
    private static final int SKY_HALO = 0x2653C8FF;      // halo de ciel de la vitrine
    private static final int GROUND_SHADOW = 0x4D000000; // ombre au sol de la maquette
    private static final int HINT = 0x66DCE6FF;          // « clic-glisser pour tourner »
    private static final int SAILING_BG = 0xCC1E8A6E;    // pastille « en mer »
    private static final int TRACK = 0x400F2168;         // piste de la jauge de blocs
    private static final int SKY = 0xFFA8D4EE;           // intitulés de section
    private static final int KICK_IDLE = 0x66D64538;     // bouton ✖ au repos
    private static final int ARROW = 0xFF9BE8A7;         // chevron « visiter »
    private static final int TEAL_DEEP = 0xFF123D30;     // jade profond — vitrine + badge au repos

    private RaftCrewPayload data;
    private TextFieldWidget inviteField;
    private long openedAt;
    private boolean captured;

    // ── miniature 3D
    private RaftMiniature.View view;
    private float yaw = RaftMiniature.START_YAW, pitch = RaftMiniature.START_PITCH, zoom = 1f;
    private boolean dragging;
    private long lastFrameMs;
    private int refreshTicks;

    public RaftScreen(RaftCrewPayload data) {
        super(Text.translatable("harbor.ui.raft.title"));
        this.data = data;
    }

    public void update(RaftCrewPayload d) { this.data = d; }

    /** sync vivante : nouvelle structure de radeau reçue du serveur. */
    public void updatePreview(RaftPreviewPayload p) {
        // on passe la vue précédente : le bake ne refait que les sections
        // dont le contenu a changé, et la VRAM de l'ancienne est libérée.
        this.view = RaftMiniature.build(p.status(), p.total(), p.rel(), p.stateIds(), this.view);
    }

    @Override
    public void removed() {
        super.removed();
        if (view != null) { view.close(); view = null; }   // libère la VRAM du maillage
    }

    /** texte traduit à la fonte Harbor (harbor:smooth). */
    private static Text tk(String key, Object... args) {
        return Text.translatable(key, args).setStyle(FONT);
    }

    private int px() { return width / 2 - W / 2; }
    private int py() { return height / 2 - H / 2; }

    @Override
    protected void init() {
        openedAt = Util.getMeasuringTimeMs();
        lastFrameMs = openedAt;
        if (!captured) {
            FrostedBackground.capture();
            captured = true;
            sfx(gg.echelon.harbor.HarborSounds.UI_FOLDER_OPEN, 1.0f);
            requestPreview();
        }
        inviteField = new TextFieldWidget(textRenderer, px() + 300, py() + 150, 78, 14, Text.literal(""));
        // blanc ~45 % pré-mélangé sur le fond navy (les styles de texte n'ont pas d'alpha)
        inviteField.setPlaceholder(Text.translatable("harbor.ui.raft.invite_placeholder").setStyle(FONT.withColor(0x99A6BD)));
        inviteField.setDrawsBackground(false);
        inviteField.setMaxLength(16);
        inviteField.setEditableColor(0xF2E9DA);
        addDrawableChild(inviteField);
    }

    private void requestPreview() {
        if (client != null && client.getNetworkHandler() != null) {
            ClientPlayNetworking.send(gg.echelon.harbor.network.RaftPreviewRequestPayload.INSTANCE);
        }
    }

    /** re-scan léger toutes les ~2 s TANT QUE l'écran est ouvert. */
    @Override
    public void tick() {
        super.tick();
        if (++refreshTicks >= 40) {
            refreshTicks = 0;
            requestPreview();
        }
    }

    private void command(String cmd) {
        if (client != null && client.getNetworkHandler() != null) {
            client.getNetworkHandler().sendChatCommand(cmd);
        }
    }

    @Override
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        // NO-OP : fond peint en tête de render(), sinon super.render() le repeindrait par-dessus l'UI
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        FrostedBackground.draw(ctx, width, height);
        long now = Util.getMeasuringTimeMs();
        float open = MathHelper.clamp((now - openedAt) / 260f, 0f, 1f);
        open = 1 - (1 - open) * (1 - open);
        int x = px(), y = py() + (int) ((1 - open) * 26);

        // rotation lente automatique (suspendue pendant un clic-glisser)
        long dt = Math.min(80, now - lastFrameMs);
        lastFrameMs = now;
        if (!dragging) yaw = MathHelper.wrapDegrees(yaw + dt * 0.012f);

        HarborUi.folder(ctx, textRenderer, x, y, W, H,
                new String[]{tr("harbor.ui.raft.tab")}, 0, mouseX, mouseY, TEAL, GREEN);
        int bodyY = HarborUi.bodyY(y);
        // (pas de gros titre display : l'onglet « MON RADEAU » du dossier suffit,
        //  le contenu démarre donc à une simple gouttière du haut du corps)
        int top = bodyY + HarborLayout.GAP;

        // ══ colonne gauche : la vue 3D ═════════════════════════════════
        int vx = x + 14, vy = top;
        HarborShaders.stamp(ctx, vx, vy, VIEW_W, VIEW_H, TEAL_DEEP);                // DA timbre : la vitrine aussi
        HarborShaders.rrect(ctx, vx, vy, VIEW_W, VIEW_H * 0.55f, 12, SKY_HALO);      // halo de ciel
        HarborShaders.embossInset(ctx, vx, vy, VIEW_W, VIEW_H, 12);                 // vitrine creusée
        // ombre au sol : ancre la maquette (large et feutrée, jamais un « sticker »)
        HarborShaders.rrect(ctx, vx + VIEW_W / 2f - 62, vy + VIEW_H - 46, 124, 22, 11, GROUND_SHADOW, 8f, 0);

        byte st = view == null ? RaftPreviewPayload.LOADING : view.status;
        if (view != null && !view.isEmpty()) {
            RaftMiniature.render(ctx, vx, vy, VIEW_W, VIEW_H, view, yaw, pitch, zoom);
        } else {
            Text mt = tk(switch (st) {
                case RaftPreviewPayload.NONE -> "harbor.raft.empty.none";
                case RaftPreviewPayload.LOADING -> "harbor.raft.empty.loading";
                default -> "harbor.raft.empty.scan";
            });
            HarborLayout.label(ctx, textRenderer, mt, vx, vy, VIEW_W, VIEW_H, HarborLayout.PALE);
        }
        // (pas d'outline : l'embossInset dessine déjà le bord de la vitrine — éviter le double liseré)
        ctx.drawText(textRenderer, tk("harbor.raft.hint"),
                vx + 8, vy + VIEW_H - 12, HINT, false);

        // ── état + stats sous la miniature
        int sy = vy + VIEW_H + 10;
        Text badge = tk(switch (st) {
            case RaftPreviewPayload.SAILING -> "harbor.raft.status.sailing";
            case RaftPreviewPayload.DOCKED -> "harbor.raft.status.docked";
            case RaftPreviewPayload.NONE -> "harbor.raft.status.none";
            default -> "harbor.raft.status.loading";
        });
        int bw = textRenderer.getWidth(badge) + 18;
        boolean sailing = st == RaftPreviewPayload.SAILING;
        // toon() : en mer = pastille SAILLANTE (active), à quai = LOGEMENT (au repos) —
        // le même material, juste up=true/false, porte la distinction sans nouvelle couleur.
        HarborShaders.toon(ctx, vx, sy, bw, 15, 7.5f, sailing ? SAILING_BG : TEAL_DEEP, sailing);
        HarborLayout.label(ctx, textRenderer, badge, vx, sy, bw, 15,
                sailing ? CREAM : HarborLayout.GREEN);

        int blocks = view == null ? 0 : view.total;
        final int max = gg.echelon.harbor.game.Rafts.MAX_RAFT_BLOCKS;
        HarborLayout.left(ctx, textRenderer, tk("harbor.raft.blocks", blocks),
                vx + bw + 10, sy, 15, HarborLayout.CREAM);
        // jauge d'occupation : remplissage EN RETRAIT de 1 px dans sa piste
        // (arrondi cohérent, le vert ne colle plus au bord gauche)
        HarborShaders.rrect(ctx, vx, sy + 20, VIEW_W, 5, 2.5f, TRACK);
        float frac = MathHelper.clamp(blocks / (float) max, 0f, 1f);
        if (frac > 0f) HarborShaders.rrect(ctx, vx + 1, sy + 21,
                Math.max(3f, (VIEW_W - 2) * frac), 3, 1.5f,
                blocks > max * 0.9f ? RED : HarborLayout.GREEN);

        String dims = view == null || view.isEmpty()
                ? "—" : view.dimX + " × " + view.dimY + " × " + view.dimZ;
        ctx.drawText(textRenderer, tk("harbor.raft.stats", dims, view == null ? 0 : view.chests),
                vx, sy + 31, SKY, false);

        // bouton TP
        this._goZone = new int[]{vx, sy + 46, vx + VIEW_W, sy + 46 + 26};
        HarborLayout.button(ctx, textRenderer, vx, sy + 46, VIEW_W, 26,
                data.hasRaft() ? tr("harbor.ui.raft.go") : tr("harbor.ui.raft.create"),
                HarborLayout.hit(mouseX, mouseY, vx, sy + 46, VIEW_W, 26), true, TEAL);

        // ══ colonne droite : équipage + radeaux amis ════════════════════
        int rx = x + 280, rw = W - (rx - x) - 18;

        ctx.drawText(textRenderer, t(tr("harbor.ui.raft.crew", data.members().size())),
                rx, top, SKY, false);
        int listY = top + 12;
        int lh = Math.max(40, Math.min(data.members().size(), 4) * 18 + 10);
        // DA timbre : coins chanfreinés + hachure gravée + poinçon (matériau STAMP)
        HarborShaders.stamp(ctx, rx - 4, listY, rw + 8, lh, GREEN);
        this._kickZones = new ArrayList<>();
        if (data.members().isEmpty()) {
            ctx.drawText(textRenderer, t(tr("harbor.ui.raft.crew_empty")), rx + 4, listY + 12,
                    HarborLayout.PALE, false);
        } else {
            for (int i = 0; i < data.members().size() && i < 4; i++) {
                int ry = listY + 6 + i * 18;
                boolean hov = HarborLayout.hit(mouseX, mouseY, rx + rw - 32, ry, 32, 14);
                HarborLayout.left(ctx, textRenderer,
                        t(clip("• " + data.members().get(i), rw - 40)), rx + 4, ry, 14,
                        HarborLayout.CREAM);
                HarborShaders.rrect(ctx, rx + rw - 32, ry, 32, 14, 7, hov ? RED : KICK_IDLE);
                HarborLayout.label(ctx, textRenderer, t("✖"), rx + rw - 32, ry, 32, 14, CREAM);
                _kickZones.add(new int[]{rx + rw - 32, ry, rx + rw, ry + 14, i});
            }
        }

        // champ d'invitation (le TextFieldWidget est posé par init)
        int fy = listY + lh + HarborLayout.GAP;
        inviteField.setX(rx + 18);
        inviteField.setY(fy + 5);
        // champ = LOGEMENT toon (creusé, up=false) : cohérent avec la pastille de statut
        HarborShaders.toon(ctx, rx - 4, fy, rw - 58, 22, 11, TEAL_DEEP, false);
        HarborLayout.left(ctx, textRenderer, t("👤"), rx + 2, fy, 22, SKY);
        this._inviteZone = new int[]{rx + rw - 62, fy, rx + rw, fy + 22};
        HarborLayout.button(ctx, textRenderer, rx + rw - 62, fy, 62, 22, tr("harbor.ui.raft.invite"),
                HarborLayout.hit(mouseX, mouseY, rx + rw - 62, fy, 62, 22), true, YELLOW);

        // ── radeaux amis
        int gy = fy + 32;
        ctx.drawText(textRenderer, t(tr("harbor.ui.raft.guest_of", data.friendRafts().size())),
                rx, gy, SKY, false);
        int gListY = gy + 12;
        int gh = Math.max(30, y + H - 14 - gListY);
        HarborShaders.stamp(ctx, rx - 4, gListY, rw + 8, gh, GREEN);
        this._visitZones = new ArrayList<>();
        if (data.friendRafts().isEmpty()) {
            ctx.drawText(textRenderer, t(tr("harbor.ui.raft.guest_empty")), rx + 4, gListY + 12,
                    HarborLayout.PALE, false);
        } else {
            for (int i = 0; i < data.friendRafts().size() && i < 5; i++) {
                int ry = gListY + 6 + i * 20;
                if (ry + 17 > gListY + gh) break;
                String name = data.friendRafts().get(i);
                boolean hov = HarborLayout.hit(mouseX, mouseY, rx - 4, ry, rw + 8, 17);
                HarborLayout.rowBg(ctx, rx - 4, ry, rw + 8, 17, false, hov);
                HarborLayout.left(ctx, textRenderer, t(clip("⛵ " + name, rw - 24)), rx + 4, ry, 17,
                        HarborLayout.CREAM);
                if (hov) HarborLayout.right(ctx, textRenderer, t("→"), rx + rw - 4, ry, 17, ARROW);
                _visitZones.add(new int[]{rx - 4, ry, rx + rw, ry + 17, i});
            }
        }

        this._viewZone = new int[]{vx, vy, vx + VIEW_W, vy + VIEW_H};
        super.render(ctx, mouseX, mouseY, delta);
    }

    private int[] _goZone, _inviteZone, _viewZone;
    private List<int[]> _kickZones = new ArrayList<>();
    private List<int[]> _visitZones = new ArrayList<>();

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (in(_viewZone, mx, my)) {
            dragging = true;
            return true;
        }
        if (in(_goZone, mx, my)) {
            close();
            command("raft go");
            sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.2f);
            return true;
        }
        if (in(_inviteZone, mx, my)) {
            String name = inviteField.getText().trim();
            if (!name.isEmpty()) {
                command("raft inviter " + name);
                inviteField.setText("");
                sfx(gg.echelon.harbor.HarborSounds.UI_REWARD, 1.3f);
            }
            return true;
        }
        for (int[] z : _kickZones) {
            if (in(z, mx, my)) {
                command("raft kick " + data.members().get(z[4]));
                sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 0.9f);
                return true;
            }
        }
        for (int[] z : _visitZones) {
            if (in(z, mx, my)) {
                close();
                command("raft visiter " + data.friendRafts().get(z[4]));
                sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.4f);
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (dragging) {
            yaw = MathHelper.wrapDegrees(yaw + (float) dx * 0.9f);
            pitch = MathHelper.clamp(pitch + (float) dy * 0.5f, -10f, 78f);
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        dragging = false;
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double hAmount, double vAmount) {
        if (in(_viewZone, mx, my)) {
            zoom = MathHelper.clamp(zoom * (float) Math.pow(1.12, vAmount), 0.45f, 3.2f);
            return true;
        }
        return super.mouseScrolled(mx, my, hAmount, vAmount);
    }

    /** tronque un libellé variable à {@code maxW} px avec « … » (fonte smooth). */
    private String clip(String s, int maxW) {
        if (maxW <= 0 || textRenderer.getWidth(t(s)) <= maxW) return s;
        StringBuilder sb = new StringBuilder(s);
        while (sb.length() > 1 && textRenderer.getWidth(t(sb + "…")) > maxW)
            sb.setLength(sb.length() - 1);
        return sb + "…";
    }

    private static boolean in(int[] z, double mx, double my) {
        return z != null && mx >= z[0] && mx <= z[2] && my >= z[1] && my <= z[3];
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }
}
