package gg.echelon.harbor.client;

import gg.echelon.harbor.screen.HarborMachineScreenHandler;
import gg.echelon.harbor.screen.MachineKind;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.screen.slot.Slot;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;

import java.util.ArrayList;
import java.util.List;

/**
 * ÉCRAN GÉNÉRIQUE DES MACHINES HARBOR — DA maison 100 % vectorielle (SDF) :
 * panneau nuit arrondi, cases dessinées au shader, barre de progression
 * vivante, et surtout un SLOT FANTÔME qui montre ce qu'on peut mettre dedans.
 * Plus besoin de wiki : on ouvre, on voit.
 *
 * Rendu 1.21.1 : super.render() rappelle renderBackground en fin de frame et
 * repeindrait par-dessus (piège connu du projet) → renderBackground est un
 * NO-OP, tout le fond est peint en tête de render().
 *
 * Perf : aucune allocation par frame (piles fantômes construites à l'init).
 */
public class HarborMachineScreen extends HandledScreen<HarborMachineScreenHandler> {

    // ── tokens du kit (plus d'hex libres) ────────────────────────────────
    /** panneau nuit Harbor : token NAVY, légèrement translucide. */
    private static final int NAVY = (HarborLayout.NAVY & 0xFFFFFF) | 0xE0000000;
    private static final int CELL = HarborLayout.PANEL_BG;   // case creusée
    private static final int GREEN = HarborLayout.GREEN;     // accent Harbor
    private static final int CREAM = HarborLayout.CREAM;
    private static final int DIMTXT = HarborLayout.PALE;     // texte secondaire
    /** anneaux d'état d'un slot d'entrée (accepté / refusé / plein / vide). */
    private static final int RING_OK = (GREEN & 0xFFFFFF) | 0xAA000000;
    private static final int RING_BAD = (HarborUi.RED & 0xFFFFFF) | 0xAA000000;
    private static final int RING_FULL = (GREEN & 0xFFFFFF) | 0x77000000;
    private static final int RING_IDLE = 0x33FFFFFF;
    private static final int RING_OUT = (HarborUi.GOLD & 0xFFFFFF) | 0x22000000;
    private static final int VEIL = 0x900A1118;              // voile sur le monde
    private static final int RIM = 0x22FFFFFF;
    private static final int HAIRLINE = 0x14FFFFFF;
    /** piste creusée de la barre de progression. */
    private static final int TRACK = (HarborLayout.NAVY & 0xFFFFFF) | 0x80000000;

    private final List<ItemStack> hints = new ArrayList<>();
    /** fantômes du slot CARBURANT (planches / charbon), machines à feu. */
    private final List<ItemStack> fuelHints = new ArrayList<>();
    private Text help = Text.empty();

    // ── GRUE : textes mis en CACHE (zéro allocation par frame) ───────────
    /** valeurs à l'origine du cache : on ne reconstruit que si elles bougent. */
    private int cSeen = -1, cEta = -1, cFuel = -1;
    private boolean cZone, cFull, cCacheReady;
    private Text zoneLabel = Text.empty();
    private Text driftsLabel = Text.empty();
    private Text stateLabel = Text.empty();
    private Text etaLabel = Text.empty();

    public HarborMachineScreen(HarborMachineScreenHandler handler, PlayerInventory inventory, Text title) {
        super(handler, inventory, title);
        this.backgroundWidth = handler.bgWidth();
        this.backgroundHeight = handler.bgHeight();
        this.titleX = HarborMachineScreenHandler.PAD;
        this.titleY = HarborMachineScreenHandler.TITLE_Y;
    }

    @Override
    protected void init() {
        super.init();
        if (hints.isEmpty()) {
            MachineKind kind = handler.kind;
            for (String id : kind.hints()) {
                var item = Registries.ITEM.get(Identifier.of(id));
                if (item != net.minecraft.item.Items.AIR) hints.add(new ItemStack(item));
            }
            help = Text.translatable(kind.helpKey()).setStyle(HarborUi.FONT);
            if (kind == MachineKind.ALEMBIC) {
                fuelHints.add(new ItemStack(net.minecraft.item.Items.BLAZE_POWDER));
            } else if (kind.fuelSlot() >= 0) {
                fuelHints.add(new ItemStack(net.minecraft.item.Items.OAK_PLANKS));
                fuelHints.add(new ItemStack(net.minecraft.item.Items.COAL));
            }
        }
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        if (handler.kind == MachineKind.CRANE) refreshCrane();
        paintPanel(ctx, mouseX, mouseY);   // AVANT super : renderBackground est neutralisé
        super.render(ctx, mouseX, mouseY, delta);
        this.drawMouseoverTooltip(ctx, mouseX, mouseY);
    }

    /**
     * GRUE — reconstruit les libellés SEULEMENT quand une valeur change.
     * Un {@code Text.translatable} par frame et par ligne, c'est 3 allocations
     * ×60 fps sur un écran qui reste ouvert : interdit par les conventions du
     * projet.
     */
    private void refreshCrane() {
        boolean zone = handler.craneZone();
        int seen = handler.craneSeen();
        int eta = handler.craneEta();
        int fuel = handler.craneFuel();
        boolean full = handler.craneFull();
        if (cCacheReady && zone == cZone && seen == cSeen && eta == cEta
                && fuel == cFuel && full == cFull) return;
        cCacheReady = true;
        cZone = zone; cSeen = seen; cEta = eta; cFuel = fuel; cFull = full;

        zoneLabel = Text.translatable(zone ? "harbor.crane.zone.on" : "harbor.crane.zone.off")
                .setStyle(HarborUi.FONT);
        driftsLabel = Text.translatable("harbor.crane.drifts", seen).setStyle(HarborUi.FONT);
        etaLabel = Text.translatable("harbor.crane.eta", eta).setStyle(HarborUi.FONT);
        stateLabel = full
                ? Text.translatable("harbor.crane.full").setStyle(HarborUi.FONT)
                : Text.translatable("harbor.crane.state", fuel, handler.craneFuelMax(),
                        Text.translatable(fuel > 0 ? "harbor.crane.fed" : "harbor.crane.idle"))
                        .setStyle(HarborUi.FONT);
    }

    /** clic sur le bouton « Zone » : c'est le SERVEUR qui tranche (le BE
     *  persiste le réglage et le repousse au client, qui dessine l'anneau). */
    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (handler.kind == MachineKind.CRANE && button == 0
                && HarborLayout.hit(mouseX, mouseY, x + handler.zoneButtonX(),
                        y + handler.zoneButtonY(),
                        HarborMachineScreenHandler.BTN_W, HarborMachineScreenHandler.BTN_H)) {
            if (this.client != null && this.client.interactionManager != null) {
                this.client.interactionManager.clickButton(handler.syncId,
                        HarborMachineScreenHandler.BTN_ZONE);
                this.client.getSoundManager().play(PositionedSoundInstance.master(
                        SoundEvents.UI_BUTTON_CLICK, 1.0f));
            }
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    /** NO-OP — cf. commentaire de classe. */
    @Override
    public void renderBackground(DrawContext ctx, int mouseX, int mouseY, float delta) {}

    @Override
    protected void drawBackground(DrawContext ctx, float delta, int mouseX, int mouseY) {}

    // ── fond : panneau, cases, barre ─────────────────────────────────
    private void paintPanel(DrawContext ctx, int mouseX, int mouseY) {
        // voile nuit en forme SDF grainée (plus de ctx.fill dur)
        HarborShaders.rrect(ctx, -8, -8, this.width + 16, this.height + 16, 0, VEIL, 0, 0, 0.05f);

        HarborShaders.shadow(ctx, x + 2, y + 8, backgroundWidth, backgroundHeight, 14, 9f, 0x8804070C);
        HarborShaders.rrect(ctx, x, y, backgroundWidth, backgroundHeight, 12, NAVY);
        HarborShaders.embossTop(ctx, x, y, backgroundWidth, backgroundHeight, 12); // relief bombé
        HarborShaders.outline(ctx, x, y, backgroundWidth, backgroundHeight, 12, 1.1f, RIM);

        // séparation machine / inventaire joueur
        float divY = y + handler.playerInvY() - HarborMachineScreenHandler.GAP / 2f - 1;
        HarborShaders.rrect(ctx, x + HarborMachineScreenHandler.PAD, divY,
                HarborMachineScreenHandler.CONTENT_W, 1.4f, 0.7f, HAIRLINE);

        // une case arrondie derrière CHAQUE slot
        ItemStack cursor = handler.getCursorStack();
        int machineSize = handler.machineSize();
        int inputs = handler.kind.inputs();
        for (int i = 0; i < handler.slots.size(); i++) {
            Slot s = handler.slots.get(i);
            HarborShaders.rrect(ctx, x + s.x - 0.5f, y + s.y - 0.5f, 17f, 17f, 4f, CELL);
            HarborShaders.embossInset(ctx, x + s.x - 0.5f, y + s.y - 0.5f, 17f, 17f, 4f);
            if (i < inputs) {
                // état du slot d'entrée : valide (vert), refusé (rouge), vide (discret)
                int ring = RING_IDLE;
                if (!cursor.isEmpty()) ring = handler.kind.acceptsAt(i, cursor) ? RING_OK : RING_BAD;
                else if (s.hasStack()) ring = RING_FULL;
                HarborShaders.outline(ctx, x + s.x - 1.5f, y + s.y - 1.5f, 19f, 19f, 5f, 1.1f, ring);
            } else if (i < machineSize) {
                HarborShaders.outline(ctx, x + s.x - 1f, y + s.y - 1f, 18f, 18f, 4.5f, 0.9f, RING_OUT);
            }
        }

        // ── barre de progression ────────────────────────────────────
        float bw = HarborMachineScreenHandler.CONTENT_W;
        float bx = x + HarborMachineScreenHandler.PAD;
        float by = y + handler.barY();
        float bh = HarborMachineScreenHandler.BAR_H;
        HarborShaders.rrect(ctx, bx, by, bw, bh, bh / 2f, TRACK);
        HarborShaders.embossInset(ctx, bx, by, bw, bh, bh / 2f); // barre creusée
        float p = handler.progressRatio();
        if (p > 0f) {
            float fill = Math.max(bh, bw * p);
            HarborShaders.rrect(ctx, bx, by, fill, bh, bh / 2f, GREEN, 0, 0, 0.06f);
            // tête lumineuse qui respire (pas d'allocation, juste un sin)
            float gl = 0.35f + 0.35f * (float) Math.sin(Util.getMeasuringTimeMs() * 0.005);
            HarborShaders.rrect(ctx, bx + fill - 6f, by + 1.5f, 6f, bh - 3f, (bh - 3f) / 2f,
                    ((int) (0xFF * gl) << 24) | (CREAM & 0xFFFFFF));
        }

        // ── GRUE : bouton « Zone » (formes ; le libellé passe en drawForeground) ──
        if (handler.kind == MachineKind.CRANE) {
            float zx = x + handler.zoneButtonX(), zy = y + handler.zoneButtonY();
            float zw = HarborMachineScreenHandler.BTN_W, zh = HarborMachineScreenHandler.BTN_H;
            boolean on = handler.craneZone();
            boolean hover = HarborLayout.hit(mouseX, mouseY, (int) zx, (int) zy, (int) zw, (int) zh);
            int face = on ? (GREEN & 0xFFFFFF) | (hover ? 0x66000000 : 0x44000000)
                          : (hover ? 0x33FFFFFF : 0x22000000);
            HarborShaders.rrect(ctx, zx, zy, zw, zh, zh / 2f, face);
            HarborShaders.outline(ctx, zx, zy, zw, zh, zh / 2f, 1.1f,
                    on ? (GREEN & 0xFFFFFF) | 0xCC000000 : RIM);
            // témoin rond à gauche : l'état se lit AVANT même de lire le texte
            float dotR = 4f, dcx = zx + 8f, dcy = zy + zh / 2f;
            HarborShaders.rrect(ctx, dcx - dotR, dcy - dotR, dotR * 2, dotR * 2, dotR,
                    on ? (GREEN & 0xFFFFFF) | 0xFF000000 : 0x55FFFFFF);
        }

        // ── jauge de CARBURANT (grill, purificateur) : fine ligne ambrée ──
        if (handler.hasFuelGauge()) {
            float fy = by + bh + 3f;
            HarborShaders.rrect(ctx, bx, fy, bw, 3.5f, 1.75f, TRACK);
            float f = handler.fuelRatio();
            if (f > 0f) {
                HarborShaders.rrect(ctx, bx, fy, Math.max(3.5f, bw * f), 3.5f, 1.75f,
                        (HarborUi.GOLD & 0xFFFFFF) | 0xE0000000);
            } else {
                // à sec : la ligne pulse doucement en rouge — « nourris le feu »
                float gl = 0.25f + 0.25f * (float) Math.sin(Util.getMeasuringTimeMs() * 0.004);
                HarborShaders.rrect(ctx, bx, fy, bw, 3.5f, 1.75f,
                        ((int) (0xFF * gl) << 24) | (HarborUi.RED & 0xFFFFFF));
            }
        }
    }

    // ── premier plan : titre, aide, %, fantômes (coords locales) ─────
    @Override
    protected void drawForeground(DrawContext ctx, int mouseX, int mouseY) {
        // titre : display AVEC clamp (bascule en fonte lisible s'il déborde)
        HarborLayout.title(ctx, textRenderer, titleX, titleY, this.title.getString(),
                HarborMachineScreenHandler.CONTENT_W, CREAM);
        HarborLayout.left(ctx, textRenderer, help, HarborMachineScreenHandler.PAD,
                HarborMachineScreenHandler.HELP_Y, HarborLayout.TEXT_H, DIMTXT);

        // pourcentage au-dessus de la barre, aligné à droite
        int pct = Math.round(handler.progressRatio() * 100f);
        Text label = Text.translatable(handler.kind.progressKey(), pct).setStyle(HarborUi.FONT);
        HarborLayout.right(ctx, textRenderer, label,
                HarborMachineScreenHandler.PAD + HarborMachineScreenHandler.CONTENT_W,
                handler.barY() - 11, HarborLayout.TEXT_H, pct >= 100 ? GREEN : DIMTXT);

        if (handler.kind == MachineKind.CRANE) drawCrane(ctx);
        drawGhosts(ctx);
    }

    /**
     * GRUE — libellé du bouton « Zone » + panneau d'état (débris repérés,
     * prochaine tentative, carburant / mode, alerte inventaire plein). Tous
     * les Text viennent du cache de {@link #refreshCrane()}.
     */
    private void drawCrane(DrawContext ctx) {
        int bx = handler.zoneButtonX();
        int by = handler.zoneButtonY();
        int bh = HarborMachineScreenHandler.BTN_H;
        // texte décalé à droite du témoin rond
        HarborLayout.left(ctx, textRenderer, zoneLabel, bx + 18, by, bh,
                handler.craneZone() ? GREEN : DIMTXT);

        // hors bouton, à droite : ETA de la prochaine tentative
        HarborLayout.right(ctx, textRenderer, etaLabel,
                HarborMachineScreenHandler.PAD + HarborMachineScreenHandler.CONTENT_W, by, bh, DIMTXT);

        // deux lignes d'état sous la rangée de slots
        int iy = handler.infoY();
        HarborLayout.left(ctx, textRenderer, driftsLabel, HarborMachineScreenHandler.PAD, iy,
                HarborLayout.TEXT_H, cSeen > 0 ? GREEN : DIMTXT);
        HarborLayout.left(ctx, textRenderer, stateLabel, HarborMachineScreenHandler.PAD, iy + 11,
                HarborLayout.TEXT_H, cFull ? HarborUi.RED : (cFuel > 0 ? HarborLayout.GOLD : DIMTXT));
    }

    /** slot fantôme : l'item attendu en semi-transparent quand l'entrée est vide. */
    private void drawGhosts(DrawContext ctx) {
        if (hints.isEmpty() && fuelHints.isEmpty()) return;
        int inputs = handler.kind.inputs();
        int fuelSlot = handler.kind.fuelSlot();
        int cycle = (int) (Util.getMeasuringTimeMs() / 1400L);
        for (int i = 0; i < inputs; i++) {
            Slot s = handler.slots.get(i);
            if (s.hasStack()) continue;
            List<ItemStack> pool = i == fuelSlot ? fuelHints : hints;
            if (pool.isEmpty()) continue;
            ItemStack ghost = pool.get(Math.floorMod(cycle + i, pool.size()));
            ctx.drawItem(ghost, s.x, s.y);
            // voile de la couleur du panneau : l'item passe en « fantôme »
            HarborShaders.rrect(ctx, s.x - 0.5f, s.y - 0.5f, 17f, 17f, 4f,
                    (HarborLayout.NAVY & 0xFFFFFF) | 0xB0000000);
        }
    }
}
