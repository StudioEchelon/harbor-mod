package gg.echelon.harbor.client;

import gg.echelon.harbor.game.BuildTool;
import gg.echelon.harbor.network.BuildActionPayload;
import gg.echelon.harbor.network.BuildUiPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.block.Block;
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
 * GUI DE L'OUTIL DE BUILD (WorldEdit staff) — DA MÉTAL commune aux écrans de
 * bloc ({@link MachineSkin}), cadre générique : ce n'est pas le panneau
 * {@code staff.png} (déjà pris par {@link StaffScreen}, la modération des
 * joueurs) — l'outil de build est un autre sujet. Trois zones :
 * <ol>
 *   <li>OPÉRATIONS : set / walls / outline / fill / copy / paste / undo / redo ;</li>
 *   <li>BLOC COURANT : grille de blocs (aperçu {@code drawItem}) ;</li>
 *   <li>PINCEAU + MASQUE/MOTIF : type + rayon, cycle de masque, motif.</li>
 * </ol>
 * Chaque bouton envoie un {@link BuildActionPayload} ; le serveur re-vérifie la
 * permission et exécute, puis renvoie l'état frais ({@link BuildUiPayload}).
 */
public class BuildToolScreen extends Screen {

    private static final int W = 470, H = 300;

    /** palette de blocs proposée dans la grille (tous ont un item). */
    private static final String[] PALETTE = {
            "minecraft:stone", "minecraft:cobblestone", "minecraft:dirt", "minecraft:grass_block",
            "minecraft:oak_planks", "minecraft:oak_log", "minecraft:sand", "minecraft:sandstone",
            "minecraft:glass", "minecraft:white_wool", "minecraft:bricks", "minecraft:stone_bricks",
            "minecraft:spruce_planks", "minecraft:deepslate", "minecraft:quartz_block", "minecraft:sea_lantern"
    };

    private BuildUiPayload data;
    private long openedAt;
    private boolean captured;

    /** zones cliquables reconstruites à chaque frame. */
    private final List<Zone> zones = new ArrayList<>();
    private record Zone(int x, int y, int w, int h, Runnable action) {}

    public BuildToolScreen(BuildUiPayload data) {
        super(Text.translatable("harbor.ui.build.title"));
        this.data = data;
    }

    public void update(BuildUiPayload d) { this.data = d; }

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
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) { /* peint dans render() */ }

    private void send(byte op, String arg, int num) {
        if (client != null && client.getNetworkHandler() != null) {
            ClientPlayNetworking.send(new BuildActionPayload(op, arg == null ? "" : arg, num));
            sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.1f);
        }
    }

    private int px() { return width / 2 - W / 2; }
    /** le dossier descend du demi-débord réservé au mot-symbole Harbor. */
    private int py() {
        int over = MachineSkin.wordOverhang(W);
        return Math.max(over + 2, height / 2 - H / 2 + over / 2);
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        FrostedBackground.draw(ctx, width, height);
        zones.clear();
        long now = Util.getMeasuringTimeMs();
        float open = MathHelper.clamp((now - openedAt) / 260f, 0f, 1f);
        open = 1 - (1 - open) * (1 - open);
        int x = px(), y = py() + (int) ((1 - open) * 26);

        MachineSkin.folder(ctx, textRenderer, x, y, W, H,
                new String[]{tr("harbor.ui.build.tab")}, 0, mouseX, mouseY);
        int bodyY = HarborUi.bodyY(y);
        // pas de titre display ici : deux colonnes de sections, contenu sous l'en-tête
        int top = bodyY + HarborLayout.GAP;

        // séparateur vertical entre les deux colonnes (détail : le cadre est
        // maintenant assez riche pour porter cette ligne, cf. HarborMachineScreen)
        HarborShaders.rrect(ctx, x + 228, top, 1, y + H - 16 - top, 0.5f, 0x33FFFFFF);

        // ══ colonne gauche : OPÉRATIONS ════════════════════════════════
        int lx = x + HarborLayout.PAD, lw = 200;
        HarborLayout.sectionHeader(ctx, textRenderer, lx, top, tr("harbor.ui.build.ops"));
        int oy = top + 14;
        String[][] ops = {
                {tr("harbor.ui.build.op.set"), String.valueOf(BuildTool.OP_SET)},
                {tr("harbor.ui.build.op.walls"), String.valueOf(BuildTool.OP_WALLS)},
                {tr("harbor.ui.build.op.outline"), String.valueOf(BuildTool.OP_OUTLINE)},
                {tr("harbor.ui.build.op.fill"), String.valueOf(BuildTool.OP_FILL)},
                {tr("harbor.ui.build.op.copy"), String.valueOf(BuildTool.OP_COPY)},
                {tr("harbor.ui.build.op.paste"), String.valueOf(BuildTool.OP_PASTE)},
                {tr("harbor.ui.build.op.undo"), String.valueOf(BuildTool.OP_UNDO)},
                {tr("harbor.ui.build.op.redo"), String.valueOf(BuildTool.OP_REDO)},
        };
        int bw = HarborLayout.colW(lw, HarborLayout.GAP, 2), bh = HarborLayout.BTN_H;
        for (int i = 0; i < ops.length; i++) {
            int bx = HarborLayout.colX(lx, lw, HarborLayout.GAP, 2, i % 2);
            int byy = oy + (i / 2) * (bh + 6);
            byte op = Byte.parseByte(ops[i][1]);
            // undo/redo sont DÉSACTIVÉS visuellement quand l'historique est vide
            boolean on = op == BuildTool.OP_UNDO ? data.undo() > 0
                    : op == BuildTool.OP_REDO ? data.redo() > 0 : true;
            HarborLayout.button(ctx, textRenderer, bx, byy, bw, bh, clip(ops[i][0], bw - 12),
                    HarborLayout.hit(mouseX, mouseY, bx, byy, bw, bh), on, TEAL);
            zones.add(new Zone(bx, byy, bw, bh, () -> send(op, "", 0)));
        }

        // sélection courante (dimensions + volume) — fiche creusée dans le métal
        int selY = oy + 4 * (bh + 6) + 6;
        String dims = data.dx() > 0 ? data.dx() + "×" + data.dy() + "×" + data.dz() : "—";
        MachineSkin.well(ctx, lx, selY, lw, 30, 8);
        ctx.drawText(textRenderer, t(clip(tr("harbor.ui.build.selection", dims, data.volume()), lw - 16)),
                lx + HarborLayout.GAP, selY + 5, CREAM, false);
        ctx.drawText(textRenderer, t(clip(tr("harbor.ui.build.history", data.undo(), data.redo()), lw - 16)),
                lx + HarborLayout.GAP, selY + 17, MachineSkin.CREAM_DIM, false);

        // mode vol (build)
        int flyY = selY + 38;
        HarborLayout.button(ctx, textRenderer, lx, flyY, lw, bh, tr("harbor.ui.build.fly"),
                HarborLayout.hit(mouseX, mouseY, lx, flyY, lw, bh), true, YELLOW);
        zones.add(new Zone(lx, flyY, lw, bh, () -> send(BuildTool.OP_FLY, "", 0)));

        // ══ colonne droite : BLOC / PINCEAU / MASQUE ═══════════════════
        int rx = x + 236, rw = W - (rx - x) - HarborLayout.PAD;
        HarborLayout.sectionHeader(ctx, textRenderer, rx, top, tr("harbor.ui.build.block"));
        int gy = top + 14, cell = 20, cols = 8;
        for (int i = 0; i < PALETTE.length; i++) {
            int sx = rx + (i % cols) * (cell + 2);
            int sy = gy + (i / cols) * (cell + 2);
            MachineSkin.slot(ctx, sx, sy, cell);
            String id = PALETTE[i];
            if (id.equals(data.block()))
                HarborShaders.outline(ctx, sx, sy, cell, cell, 4, 1.5f, HarborLayout.TEAL);
            final String bid = id;
            zones.add(new Zone(sx, sy, cell, cell, () -> send(BuildTool.OP_SET_BLOCK, bid, 0)));
        }
        // items par-dessus (passe séparée, comme KitsScreen)
        for (int i = 0; i < PALETTE.length; i++) {
            int sx = rx + (i % cols) * (cell + 2), sy = gy + (i / cols) * (cell + 2);
            Block b = Registries.BLOCK.getOrEmpty(Identifier.of(PALETTE[i])).orElse(null);
            if (b != null) ctx.drawItem(new ItemStack(b), sx + 2, sy + 2);
        }
        int curY = gy + 2 * (cell + 2) + 4;
        Block cur = Registries.BLOCK.getOrEmpty(Identifier.of(data.block())).orElse(null);
        String curName = cur == null ? data.block() : Registries.BLOCK.getId(cur).getPath();
        ctx.drawText(textRenderer, t(clip(tr("harbor.ui.build.current", curName), rw)), rx, curY, MachineSkin.CREAM_DIM, false);

        // ── pinceau
        int brY = curY + 16;
        HarborLayout.sectionHeader(ctx, textRenderer, rx, brY, tr("harbor.ui.build.brush"));
        int brBw = HarborLayout.colW(rw, 4, 4), brBh = 20, brBy = brY + 12;
        String[] brushes = {tr("harbor.ui.build.brush.none"), tr("harbor.ui.build.brush.sphere"),
                tr("harbor.ui.build.brush.cyl"), tr("harbor.ui.build.brush.smooth")};
        for (int i = 0; i < 4; i++) {
            int bx = HarborLayout.colX(rx, rw, 4, 4, i);
            int accent = data.brush() == i ? ORANGE : TEAL;
            HarborLayout.button(ctx, textRenderer, bx, brBy, brBw, brBh, clip(brushes[i], brBw - 8),
                    HarborLayout.hit(mouseX, mouseY, bx, brBy, brBw, brBh), true, accent);
            final int bt = i;
            zones.add(new Zone(bx, brBy, brBw, brBh, () -> send(BuildTool.OP_SET_BRUSH, "", bt)));
        }
        // rayon - / valeur / +
        int rdY = brBy + 28;
        ctx.drawText(textRenderer, t(tr("harbor.ui.build.radius", data.radius())), rx, rdY + 5, CREAM, false);
        int mx2 = rx + 120;
        // − / + désactivés aux bornes du rayon (états du kit, plus de gris bricolé)
        boolean canDec = data.radius() > 1, canInc = data.radius() < BuildTool.MAX_RADIUS;
        HarborLayout.button(ctx, textRenderer, mx2, rdY, 24, 20, "-",
                HarborLayout.hit(mouseX, mouseY, mx2, rdY, 24, 20), canDec, LILAC);
        zones.add(new Zone(mx2, rdY, 24, 20, () -> send(BuildTool.OP_SET_RADIUS, "", Math.max(1, data.radius() - 1))));
        HarborLayout.button(ctx, textRenderer, mx2 + 30, rdY, 24, 20, "+",
                HarborLayout.hit(mouseX, mouseY, mx2 + 30, rdY, 24, 20), canInc, LILAC);
        zones.add(new Zone(mx2 + 30, rdY, 24, 20, () -> send(BuildTool.OP_SET_RADIUS, "", Math.min(BuildTool.MAX_RADIUS, data.radius() + 1))));

        // ── masque + motif
        int mkY = rdY + 30;
        HarborLayout.sectionHeader(ctx, textRenderer, rx, mkY, tr("harbor.ui.build.mask"));
        String maskLabel = switch (data.mask()) {
            case "air" -> tr("harbor.ui.build.mask.air");
            case "solid" -> tr("harbor.ui.build.mask.solid");
            default -> tr("harbor.ui.build.mask.none");
        };
        int nextMask = switch (data.mask()) { case "none" -> 1; case "air" -> 2; default -> 0; };
        HarborLayout.button(ctx, textRenderer, rx + 90, mkY - 4, rw - 90, 20, clip(maskLabel, rw - 102),
                HarborLayout.hit(mouseX, mouseY, rx + 90, mkY - 4, rw - 90, 20), true, TEAL);
        zones.add(new Zone(rx + 90, mkY - 4, rw - 90, 20, () -> send(BuildTool.OP_SET_MASK, "", nextMask)));

        int paY = mkY + 24;
        ctx.drawText(textRenderer, t(clip(tr("harbor.ui.build.pattern",
                data.pattern().isEmpty() ? "—" : data.pattern()), rw)), rx, paY, CREAM, false);
        int pbw = HarborLayout.colW(rw, HarborLayout.GAP, 2);
        int px2 = HarborLayout.colX(rx, rw, HarborLayout.GAP, 2, 1);
        HarborLayout.button(ctx, textRenderer, rx, paY + 12, pbw, 20, clip(tr("harbor.ui.build.pattern.use"), pbw - 10),
                HarborLayout.hit(mouseX, mouseY, rx, paY + 12, pbw, 20), true, ORANGE);
        zones.add(new Zone(rx, paY + 12, pbw, 20, () -> send(BuildTool.OP_SET_PATTERN, data.block(), 0)));
        // « effacer » désactivé quand il n'y a pas de motif
        HarborLayout.button(ctx, textRenderer, px2, paY + 12, pbw, 20, clip(tr("harbor.ui.build.pattern.clear"), pbw - 10),
                HarborLayout.hit(mouseX, mouseY, px2, paY + 12, pbw, 20), !data.pattern().isEmpty(), RED);
        zones.add(new Zone(px2, paY + 12, pbw, 20, () -> send(BuildTool.OP_SET_PATTERN, "", 0)));

        super.render(ctx, mouseX, mouseY, delta);
        MachineSkin.wordmark(ctx, x, y, W);   // EN DERNIER (règle projet)
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        for (Zone z : zones) {
            if (mx >= z.x && mx <= z.x + z.w && my >= z.y && my <= z.y + z.h) {
                z.action.run();
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    /** tronque un libellé variable à {@code maxW} px avec « … » (fonte smooth). */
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
