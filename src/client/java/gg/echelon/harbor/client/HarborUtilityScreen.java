package gg.echelon.harbor.client;

import gg.echelon.harbor.screen.HarborUtilityScreenHandler;
import gg.echelon.harbor.screen.UtilityKind;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;
import net.minecraft.util.Util;

import java.util.ArrayList;
import java.util.List;

/**
 * ÉCRAN DES MACHINES À ÉTAT (spawner, écloserie, phares, totem, épouvantail) —
 * même DA métal que {@link HarborMachineScreen} (cadre {@code machine_back}
 * en 9-tranches, plaques d'ombre, mot-symbole à cheval), mais SANS slot :
 * un bandeau d'identité, une plaque d'état (lignes label/valeur + jauge
 * verticale), la rangée de boutons de réglage du spawner, et l'encart d'aide.
 *
 * <p>Discipline de rendu du projet : formes → {@code ctx.draw()} → texte.
 * Zéro allocation par frame : toutes les lignes sont en cache et ne sont
 * reconstruites qu'au changement d'une propriété synchronisée.
 */
public class HarborUtilityScreen extends HandledScreen<HarborUtilityScreenHandler> {

    // tokens partagés avec l'écran machine (palette du patron + charte)
    private static final int CREAM = HarborUi.CREAM;
    private static final int CREAM_DIM = 0xC0F2E9DA;
    private static final int CREAM_FAINT = 0x8CF2E9DA;
    private static final int OK = HarborUi.TEAL;
    private static final int AMBER = HarborUi.YELLOW;
    private static final int ALERT = HarborUi.RED;
    private static final int VEIL = 0x901A1512;

    // ── caches (zéro allocation par frame) ────────────────────────────────
    private final int[] snap = new int[UtilityKind.PROPS];
    private boolean snapReady;
    private Text nameLabel = Text.empty();
    private List<OrderedText> helpLines = List.of();
    private final List<Text> rowLines = new ArrayList<>();
    private Text stateLine = Text.empty();
    private int stateColor = CREAM_DIM;
    private final Text[] btnLabels = new Text[3];

    public HarborUtilityScreen(HarborUtilityScreenHandler handler, PlayerInventory inventory, Text title) {
        super(handler, inventory, title);
        this.backgroundWidth = handler.bgWidth();
        this.backgroundHeight = handler.bgHeight();
    }

    @Override
    protected void init() {
        super.init();
        // même réservation du débord du mot-symbole que l'écran machine
        int over = handler.wordOverhang();
        this.y = Math.max(over + 2, (this.height - this.backgroundHeight - over) / 2 + over);
        if (this.y + this.backgroundHeight > this.height) {
            this.y = Math.max(0, this.height - this.backgroundHeight);
        }
        nameLabel = HarborUi.bold(this.title.copy().setStyle(HarborUi.FONT));
        helpLines = textRenderer.wrapLines(
                Text.translatable(handler.kind.helpKey()).setStyle(HarborUi.FONT),
                HarborUtilityScreenHandler.CONTENT_W - 12);
    }

    // ══ CYCLE DE RENDU ════════════════════════════════════════════════════

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        refresh();
        paintBackdrop(ctx, mouseX, mouseY);
        ctx.draw();                                  // fin de la passe FORMES
        super.render(ctx, mouseX, mouseY, delta);    // drawForeground (texte)
        paintWordmark(ctx);                          // EN DERNIER (règle projet)
        this.drawMouseoverTooltip(ctx, mouseX, mouseY);
    }

    /** NO-OP — le fond est peint en tête de render() (piège 1.21.1 connu). */
    @Override
    public void renderBackground(DrawContext ctx, int mouseX, int mouseY, float delta) {}

    @Override
    protected void drawBackground(DrawContext ctx, float delta, int mouseX, int mouseY) {}

    // ══ PASSE 1 — FORMES ══════════════════════════════════════════════════

    private void paintBackdrop(DrawContext ctx, int mouseX, int mouseY) {
        HarborShaders.rrect(ctx, -8, -8, this.width + 16, this.height + 16, 0, VEIL, 0, 0, 0.05f);

        HarborMachineScreen.shadowPlate(ctx, x - 6, y - 2, backgroundWidth + 12, backgroundHeight + 14);
        HarborMachineScreen.nineSlice(ctx, HarborMachineScreen.TEX_BACK, x, y,
                backgroundWidth, backgroundHeight,
                HarborMachineScreen.BACK_U, HarborMachineScreen.BACK_V,
                HarborMachineScreen.BACK_RW, HarborMachineScreen.BACK_RH,
                HarborMachineScreen.BACK_SLICE, HarborMachineScreen.BACK_CORNER);

        // bandeau d'identité
        int bx = x + HarborUtilityScreenHandler.INSET, by = y + handler.bandY();
        int bw = HarborUtilityScreenHandler.CONTENT_W, bh = HarborUtilityScreenHandler.BAND_H;
        HarborMachineScreen.shadowPlate(ctx, bx - 3, by - 1, bw + 6, bh + 7);
        HarborMachineScreen.plate(ctx, bx, by, bw, bh, 5f, HarborMachineScreen.PLATE);

        // plaque d'état
        int sy = y + handler.statsY(), sh = handler.statsH();
        HarborMachineScreen.shadowPlate(ctx, bx - 3, sy - 1, bw + 6, sh + 7);
        HarborMachineScreen.plate(ctx, bx, sy, bw, sh, 5f, HarborMachineScreen.PLATE);
        paintGauge(ctx);

        // boutons de réglage (spawner)
        if (handler.kind.hasButtons()) {
            int byn = y + handler.btnY();
            for (int i = 0; i < 3; i++) {
                int bxn = x + handler.btnX(i);
                boolean hover = HarborLayout.hit(mouseX, mouseY, bxn, byn,
                        handler.btnW(), HarborUtilityScreenHandler.BTN_H);
                HarborMachineScreen.metalKey(ctx, bxn, byn, handler.btnW(),
                        HarborUtilityScreenHandler.BTN_H, hover);
            }
        }

        // encart d'aide
        int hy = y + handler.helpY();
        HarborMachineScreen.shadowPlate(ctx, bx - 3, hy - 1, bw + 6,
                HarborUtilityScreenHandler.HELP_H + 7);
        HarborMachineScreen.plate(ctx, bx, hy, bw, HarborUtilityScreenHandler.HELP_H,
                5f, HarborMachineScreen.PLATE);
    }

    /** jauge VERTICALE (appâts / combustible ambré, durabilité verte). */
    private void paintGauge(DrawContext ctx) {
        if (!handler.kind.hasGauge()) return;
        float gx = x + handler.gaugeX(), gy = y + handler.gaugeY();
        float gw = HarborUtilityScreenHandler.GAUGE_W, gh = handler.gaugeH();
        HarborShaders.rrect(ctx, gx - 1, gy - 1, gw + 2, gh + 2, 3f, HarborMachineScreen.BORDER);
        HarborShaders.rrect(ctx, gx, gy, gw, gh, 2f, HarborMachineScreen.DEEP);
        int val = handler.prop(0), max = Math.max(1, handler.prop(1));
        float f = Math.min(1f, Math.max(0f, val / (float) max));
        if (f > 0f) {
            int fill = handler.kind.gaugeIsDurability()
                    ? (val * 3 <= max ? ALERT : HarborUi.GREEN) : AMBER;
            float fh = Math.max(2f, gh * f);
            HarborShaders.rrect(ctx, gx, gy + gh - fh, gw, fh, 2f, fill, 0, 0, 0.06f);
            HarborShaders.rrect(ctx, gx + 1, gy + gh - fh + 1, 1.5f, fh - 2, 0.75f, 0x55FFFFFF);
        } else {
            float gl = 0.30f + 0.30f * (float) Math.sin(Util.getMeasuringTimeMs() * 0.004);
            HarborShaders.rrect(ctx, gx, gy, gw, gh, 2f,
                    ((int) (0xFF * gl) << 24) | (ALERT & 0xFFFFFF));
        }
    }

    // ══ PASSE 2 — TEXTE (coordonnées LOCALES au panneau) ══════════════════

    @Override
    protected void drawForeground(DrawContext ctx, int mouseX, int mouseY) {
        int bx = HarborUtilityScreenHandler.INSET + 7, by = handler.bandY();
        int nameMax = HarborUtilityScreenHandler.CONTENT_W - 14;
        ctx.enableScissor(x + bx, y + by, x + bx + nameMax, y + by + HarborUtilityScreenHandler.BAND_H);
        ctx.drawText(textRenderer, nameLabel, bx, by + 6, CREAM, false);
        ctx.disableScissor();
        ctx.drawText(textRenderer, stateLine, bx, by + 18, stateColor, false);

        // lignes d'état
        int ry = handler.statsY() + 6;
        for (Text row : rowLines) {
            ctx.drawText(textRenderer, row, bx, ry, CREAM_DIM, false);
            ry += HarborUtilityScreenHandler.ROW_H;
        }

        // libellés des boutons (encre sombre : la face est le métal clair)
        if (handler.kind.hasButtons()) {
            int byn = handler.btnY();
            for (int i = 0; i < 3; i++) {
                if (btnLabels[i] == null) continue;
                HarborLayout.left(ctx, textRenderer, btnLabels[i], handler.btnX(i) + 6, byn,
                        HarborUtilityScreenHandler.BTN_H, HarborMachineScreen.WORD_INK);
            }
        }

        // encart d'aide
        int hy = handler.helpY() + 5;
        ctx.enableScissor(x + HarborUtilityScreenHandler.INSET, y + handler.helpY(),
                x + HarborUtilityScreenHandler.INSET + HarborUtilityScreenHandler.CONTENT_W,
                y + handler.helpY() + HarborUtilityScreenHandler.HELP_H);
        for (OrderedText line : helpLines) {
            if (hy + 9 > handler.helpY() + HarborUtilityScreenHandler.HELP_H) break;
            ctx.drawText(textRenderer, line, bx - 1, hy, CREAM_FAINT, false);
            hy += 10;
        }
        ctx.disableScissor();
    }

    // ══ MOT-SYMBOLE, TOUT EN HAUT DE LA PILE ══════════════════════════════

    private void paintWordmark(DrawContext ctx) {
        int over = handler.wordOverhang();
        if (over <= 0) return;
        float k = Math.min(1f, Math.max(0f, y - 2) / (float) over);
        if (k <= 0.05f) return;
        int ww = Math.round(handler.wordW() * k);
        int wh = Math.round(handler.wordH() * k);
        int wx = x + (backgroundWidth - ww) / 2;
        int wy = y - wh / 2;
        ctx.drawTexture(HarborMachineScreen.TEX_WORD, wx, wy, ww, wh,
                HarborMachineScreen.WORD_U, HarborMachineScreen.WORD_V,
                HarborMachineScreen.WORD_RW, HarborMachineScreen.WORD_RH,
                HarborMachineScreen.TEX_W, HarborMachineScreen.TEX_H);
    }

    // ══ CACHES ════════════════════════════════════════════════════════════

    /** reconstruit les lignes SEULEMENT quand une propriété change. */
    private void refresh() {
        boolean dirty = !snapReady;
        for (int i = 0; i < UtilityKind.PROPS; i++) {
            int v = handler.prop(i);
            if (v != snap[i]) { snap[i] = v; dirty = true; }
        }
        if (!dirty) return;
        snapReady = true;

        rowLines.clear();
        switch (handler.kind) {
            case STACK_SPAWNER -> {
                row("harbor.util.row.cap", snap[2]);
                row("harbor.util.row.activate", snap[4]);
                stateLine = t("harbor.util.state.spawner", secs(snap[0]));
                stateColor = OK;
                btnLabels[0] = HarborUi.bold(t("harbor.util.btn.maintain", snap[3]));
                btnLabels[1] = HarborUi.bold(t("harbor.util.btn.interval", secs(snap[0])));
                btnLabels[2] = HarborUi.bold(t("harbor.util.btn.radius", snap[1]));
            }
            case HATCHERY -> {
                row("harbor.util.row.fuel", snap[0], snap[1]);
                row("harbor.util.row.eta", snap[2]);
                row("harbor.util.row.radius", snap[3]);
                if (snap[0] > 0) { stateLine = t("harbor.util.state.fed", snap[2]); stateColor = OK; }
                else { stateLine = t("harbor.machine.state.nofuel"); stateColor = AMBER; }
            }
            case LIGHTHOUSE, DARK_BEACON -> {
                row("harbor.util.row.fuel", snap[0], snap[1]);
                row("harbor.util.row.range", snap[4]);
                rowLines.add(t(snap[3] != 0 ? "harbor.util.row.target.lock"
                        : "harbor.util.row.target.none"));
                if (snap[0] <= 0) { stateLine = t("harbor.machine.state.nofuel"); stateColor = AMBER; }
                else if (snap[3] != 0) { stateLine = t("harbor.util.state.locked"); stateColor = ALERT; }
                else { stateLine = t("harbor.util.state.watch"); stateColor = OK; }
            }
            case GROWTH_TOTEM -> {
                row("harbor.util.row.radius", snap[0]);
                row("harbor.util.row.grown", snap[1]);
                stateLine = t("harbor.util.state.totem");
                stateColor = OK;
            }
            case SCARECROW -> {
                row("harbor.util.row.durability", snap[0], snap[1]);
                row("harbor.util.row.radius", snap[2]);
                row("harbor.util.row.scared", snap[3]);
                if (snap[0] * 3 <= snap[1]) { stateLine = t("harbor.util.state.worn"); stateColor = ALERT; }
                else { stateLine = t("harbor.util.state.guard"); stateColor = OK; }
            }
        }
    }

    private static Text t(String key, Object... args) {
        return Text.translatable(key, args).setStyle(HarborUi.FONT);
    }

    private void row(String key, Object... args) { rowLines.add(t(key, args)); }

    /** ticks → secondes lisibles (40 → « 2 »). */
    private static int secs(int ticks) { return Math.max(1, ticks / 20); }

    // ══ INTERACTION ═══════════════════════════════════════════════════════

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (handler.kind.hasButtons() && button == 0) {
            int byn = y + handler.btnY();
            for (int i = 0; i < 3; i++) {
                if (!HarborLayout.hit(mouseX, mouseY, x + handler.btnX(i), byn,
                        handler.btnW(), HarborUtilityScreenHandler.BTN_H)) continue;
                if (this.client != null && this.client.interactionManager != null) {
                    this.client.interactionManager.clickButton(handler.syncId, i);
                    this.client.getSoundManager().play(PositionedSoundInstance.master(
                            SoundEvents.UI_BUTTON_CLICK, 1.0f));
                }
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }
}
