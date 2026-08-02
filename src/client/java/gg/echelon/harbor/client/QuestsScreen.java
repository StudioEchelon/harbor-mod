package gg.echelon.harbor.client;

import gg.echelon.harbor.network.QuestsActionPayload;
import gg.echelon.harbor.network.QuestsDataPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.List;

import static gg.echelon.harbor.client.HarborUi.*;

/**
 * /quetes — OBJECTIFS DU JOUR, cadre métal {@link MachineSkin} (aucun asset
 * {@code HarborAsset} dédié aux quêtes).
 *
 * <p>Trois passes strictes, comme partout : formes → items → texte, avec un
 * {@code ctx.draw()} entre chacune (le rendu d'item casse l'état du shader
 * {@code harbor_rrect} : tout ce qui est vectoriel doit être vidé AVANT).
 * Chaque {@code rrect} réécrit ses uniformes — jamais de valeur héritée du
 * draw précédent.</p>
 *
 * <p>La liste est bornée et découpée ({@code enableScissor}) : cinq lignes
 * tiennent sans défilement, mais la molette reste active si la DA évolue.</p>
 */
public class QuestsScreen extends Screen {

    private static final int W = 420, H = 300;
    private static final int ROW_H = 44;

    private QuestsDataPayload data;
    /** instant local d'expiration du compteur (la durée reçue est figée ici). */
    private long resetAt;
    private long openedAt;
    private boolean captured;

    private int hoveredClaim = -1;
    private boolean hoveredBonus;
    private float scroll, maxScroll;
    private int[] listRect;

    public QuestsScreen(QuestsDataPayload p) {
        super(Text.literal("Objectifs du jour"));
        apply(p);
    }

    /** rafraîchissement serveur (réclamation, progression) sans rouvrir. */
    public void update(QuestsDataPayload p) { apply(p); }

    private void apply(QuestsDataPayload p) {
        this.data = p;
        this.resetAt = Util.getMeasuringTimeMs() + Math.max(0, p.resetInMs());
    }

    @Override
    protected void init() {
        openedAt = Util.getMeasuringTimeMs();
        if (!captured) {
            FrostedBackground.capture();
            captured = true;
            sfx(gg.echelon.harbor.HarborSounds.UI_FOLDER_OPEN, 1.0f);
        }
    }

    @Override
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        // NO-OP : le fond est peint en tête de render()
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        FrostedBackground.draw(ctx, width, height);
        long now = Util.getMeasuringTimeMs();
        float open = MathHelper.clamp((now - openedAt) / 260f, 0f, 1f);
        open = 1 - (1 - open) * (1 - open);

        int over = MachineSkin.wordOverhang(W);
        int x = width / 2 - W / 2;
        int y = Math.max(over + 2, height / 2 - H / 2 + over / 2) + (int) ((1 - open) * 26);

        MachineSkin.folder(ctx, textRenderer, x, y, W, H,
                new String[]{"OBJECTIFS DU JOUR"}, 0, mouseX, mouseY);
        int bodyY = HarborUi.bodyY(y);

        // ── en-tête : titre + pilule « reset dans … » ──────────────────
        int badgeW = HarborLayout.badge(ctx, textRenderer, "⌛ " + countdown(now),
                x + W - HarborLayout.PAD, HarborLayout.titleY(bodyY), 18, HarborLayout.GOLD);
        HarborLayout.title(ctx, textRenderer, x + HarborLayout.PAD, HarborLayout.titleY(bodyY),
                "QUÊTES DU JOUR", W - HarborLayout.PAD * 2 - badgeW - HarborLayout.GAP,
                MachineSkin.CREAM);

        int descY = HarborLayout.contentY(bodyY) - HarborLayout.GAP;
        ctx.drawText(textRenderer, t("Les 5 mêmes objectifs pour tout l'équipage. "
                        + Gold.symbol() + " " + fmt(data.balance()) + " Or"),
                x + HarborLayout.PAD, descY, MachineSkin.CREAM_DIM, false);

        // ── liste ──────────────────────────────────────────────────────
        int listTop = descY + HarborLayout.TEXT_H + HarborLayout.GAP + 2;
        int listX = x + HarborLayout.PAD;
        int listW = W - HarborLayout.PAD * 2;
        int bonusH = 34;
        int viewH = (y + H - HarborLayout.PAD - bonusH - HarborLayout.GAP) - listTop;
        listRect = new int[]{listX, listTop, listW, viewH};

        List<QuestsDataPayload.Row> rows = data.rows();
        int step = ROW_H + 6;
        maxScroll = Math.max(0, rows.size() * step - viewH);
        scroll = MathHelper.clamp(scroll, 0, maxScroll);

        hoveredClaim = -1;
        // récolte des items à dessiner en 2e passe (jamais mêlés aux formes)
        List<int[]> itemDraws = new ArrayList<>();
        List<ItemStack> itemStacks = new ArrayList<>();

        ctx.enableScissor(listX, listTop, listX + listW, listTop + viewH);

        // ── PASSE 1 : formes (rrect / shadow / barres) ─────────────────
        for (int i = 0; i < rows.size(); i++) {
            QuestsDataPayload.Row r = rows.get(i);
            float ease = MathHelper.clamp((now - openedAt - 45L * i) / 220f, 0f, 1f);
            ease = 1 - (1 - ease) * (1 - ease);
            int rx = listX - (int) ((1 - ease) * 26);
            int ry = listTop + i * step - (int) scroll;
            if (ry + ROW_H < listTop || ry > listTop + viewH) continue;

            boolean done = r.progress() >= r.goal();
            boolean claimed = (data.claimedMask() & (1 << i)) != 0;

            HarborShaders.shadow(ctx, rx + 1, ry + 2, listW, ROW_H, HarborLayout.RADIUS, 6f, 0x4A17242A);
            HarborShaders.rrect(ctx, rx, ry, listW, ROW_H, HarborLayout.RADIUS,
                    claimed ? 0x2E000000 : HarborLayout.PANEL_BG);
            HarborShaders.embossTop(ctx, rx, ry, listW, ROW_H, HarborLayout.RADIUS);
            if (done && !claimed)
                HarborShaders.outline(ctx, rx, ry, listW, ROW_H, HarborLayout.RADIUS, 1.2f, 0xAA5AE68C);
            // bande d'accent : état de la quête (badge visuel gauche)
            HarborShaders.rrect(ctx, rx, ry + 4, 4, ROW_H - 8, 2,
                    claimed ? 0xFF5AE68C : done ? HarborLayout.GOLD : HarborLayout.TEAL);

            // barre de progression
            int barX = rx + 12, barY = ry + ROW_H - 14, barW = listW - 24 - 96;
            HarborShaders.rrect(ctx, barX, barY, barW, 6, 3f, 0x33000000);
            float frac = r.goal() <= 0 ? 1f : MathHelper.clamp(r.progress() / (float) r.goal(), 0f, 1f);
            if (frac > 0.001f)
                HarborShaders.rrect(ctx, barX, barY, Math.max(4, barW * frac), 6, 3f,
                        done ? 0xFF5AE68C : 0xFF2AA88C);

            // bouton RÉCLAMER
            int bw = 84, bh = 22;
            int bx = rx + listW - bw - 12, by = ry + (ROW_H - bh) / 2;
            boolean hov = !claimed && done && HarborLayout.hit(mouseX, mouseY, bx, by, bw, bh);
            HarborLayout.button(ctx, textRenderer, bx, by, bw, bh,
                    claimed ? "RÉCLAMÉ" : done ? "RÉCLAMER" : "EN COURS",
                    hov, done && !claimed, done && !claimed ? HarborLayout.GREEN : HarborLayout.TEAL);
            if (hov) hoveredClaim = i;

            // item de récompense : différé en passe 2
            if (!r.item().isEmpty() && r.itemCount() > 0) {
                Identifier id = Identifier.tryParse(r.item());
                var item = id == null ? null : Registries.ITEM.get(id);
                if (item != null) {
                    itemDraws.add(new int[]{bx - 24, ry + (ROW_H - 16) / 2});
                    itemStacks.add(new ItemStack(item, r.itemCount()));
                }
            }
        }

        // ── PASSE 2 : items (vide l'état vectoriel avant/après) ────────
        ctx.draw();
        for (int i = 0; i < itemDraws.size(); i++)
            ctx.drawItem(itemStacks.get(i), itemDraws.get(i)[0], itemDraws.get(i)[1]);
        ctx.draw();

        // ── PASSE 3 : texte ───────────────────────────────────────────
        for (int i = 0; i < rows.size(); i++) {
            QuestsDataPayload.Row r = rows.get(i);
            float ease = MathHelper.clamp((now - openedAt - 45L * i) / 220f, 0f, 1f);
            ease = 1 - (1 - ease) * (1 - ease);
            int rx = listX - (int) ((1 - ease) * 26);
            int ry = listTop + i * step - (int) scroll;
            if (ry + ROW_H < listTop || ry > listTop + viewH) continue;

            boolean done = r.progress() >= r.goal();
            boolean claimed = (data.claimedMask() & (1 << i)) != 0;
            int nameW = listW - 24 - 96 - 28;

            ctx.drawText(textRenderer, bold(t(clip(r.icon() + " " + r.name(), nameW))),
                    rx + 12, ry + 7, claimed ? MachineSkin.CREAM_FAINT : MachineSkin.CREAM, false);
            ctx.drawText(textRenderer, t(clip(r.desc(), nameW)),
                    rx + 12, ry + 18, MachineSkin.CREAM_DIM, false);

            // progression chiffrée, alignée à droite de la barre
            int barX = rx + 12, barW = listW - 24 - 96;
            String prog = Math.min(r.progress(), r.goal()) + " / " + r.goal();
            HarborLayout.right(ctx, textRenderer, prog, barX + barW, ry + ROW_H - 16, 9,
                    done ? 0xFF5AE68C : MachineSkin.CREAM_FAINT);

            // récompense chiffrée, au-dessus du bouton
            String rew = Gold.symbol() + " " + fmt(r.gold()) + "   🎟 " + r.xp()
                    + (r.keys() > 0 ? "   📦 " + r.keys() : "");
            HarborLayout.right(ctx, textRenderer, rew, rx + listW - 12, ry + ROW_H - 15, 9,
                    HarborLayout.GOLD);
        }
        ctx.disableScissor();

        HarborLayout.scrollbar(ctx, listX + listW + 5, listTop, viewH,
                rows.size() * step, viewH, (int) scroll);

        // ── bandeau BONUS DE COMPLÉTION ────────────────────────────────
        int bY = y + H - HarborLayout.PAD - bonusH + 4;
        boolean ready = data.bonusReady() && !data.bonusClaimed();
        HarborShaders.rrect(ctx, listX, bY, listW, bonusH, HarborLayout.RADIUS,
                ready ? 0x552AA88C : HarborLayout.SLOT_BG);
        if (ready) HarborShaders.outline(ctx, listX, bY, listW, bonusH, HarborLayout.RADIUS, 1.2f, 0xAAF2B33D);

        int bw = 110, bh = 22;
        int bx = listX + listW - bw - 10, by = bY + (bonusH - bh) / 2;
        hoveredBonus = ready && HarborLayout.hit(mouseX, mouseY, bx, by, bw, bh);
        HarborLayout.button(ctx, textRenderer, bx, by, bw, bh,
                data.bonusClaimed() ? "RÉCLAMÉ" : "BONUS 5/5",
                hoveredBonus, ready, ready ? HarborLayout.GOLD : HarborLayout.TEAL);

        ctx.drawText(textRenderer, bold(t("🏆 Bonus de complétion")),
                listX + 12, bY + 7, data.bonusClaimed() ? MachineSkin.CREAM_FAINT : MachineSkin.CREAM, false);
        ctx.drawText(textRenderer, t(Gold.symbol() + " " + fmt(data.bonusGold())
                        + "   🎟 " + data.bonusXp() + " XP   📦 " + data.bonusKeys()
                        + " clés   ·   " + data.perfectDays() + " journée(s) parfaite(s)"),
                listX + 12, bY + 18, MachineSkin.CREAM_DIM, false);

        super.render(ctx, mouseX, mouseY, delta);

        // ── mot-symbole HARBOR : EN DERNIER (règle projet) ──
        MachineSkin.wordmark(ctx, x, y, W);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (hoveredClaim >= 0) {
            sfx(gg.echelon.harbor.HarborSounds.UI_REWARD, 1.1f);
            ClientPlayNetworking.send(new QuestsActionPayload(
                    QuestsActionPayload.OP_CLAIM, (byte) hoveredClaim));
            return true;
        }
        if (hoveredBonus) {
            sfx(gg.echelon.harbor.HarborSounds.UI_REWARD, 0.9f);
            ClientPlayNetworking.send(new QuestsActionPayload(
                    QuestsActionPayload.OP_CLAIM_BONUS, (byte) 0));
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double hAmount, double vAmount) {
        if (listRect != null && HarborLayout.hit(mx, my, listRect[0], listRect[1], listRect[2], listRect[3])) {
            scroll = MathHelper.clamp(scroll - (float) vAmount * 24f, 0, maxScroll);
            return true;
        }
        return super.mouseScrolled(mx, my, hAmount, vAmount);
    }

    /** « 6 h 42 » / « 12 min » restant avant la bascule du jour. */
    private String countdown(long now) {
        long ms = Math.max(0, resetAt - now);
        long min = ms / 60000L;
        long h = min / 60;
        return h > 0 ? (h + " h " + (min % 60)) : (min + " min");
    }

    private static String fmt(long n) {
        String s = Long.toString(Math.abs(n));
        StringBuilder b = new StringBuilder();
        int c = 0;
        for (int i = s.length() - 1; i >= 0; i--) {
            b.append(s.charAt(i));
            if (++c % 3 == 0 && i > 0) b.append(' ');
        }
        return (n < 0 ? "-" : "") + b.reverse();
    }

    /** symbole de l'Or, isolé pour ne pas tirer une classe serveur côté client. */
    private static final class Gold {
        static String symbol() { return "⛃"; }
    }

    private String clip(String s, int maxW) {
        if (maxW <= 0 || textRenderer.getWidth(t(s)) <= maxW) return s;
        StringBuilder sb = new StringBuilder(s);
        while (sb.length() > 1 && textRenderer.getWidth(t(sb + "…")) > maxW)
            sb.setLength(sb.length() - 1);
        return sb + "…";
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }
}
