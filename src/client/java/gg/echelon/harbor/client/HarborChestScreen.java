package gg.echelon.harbor.client;

import gg.echelon.harbor.screen.HarborChestScreenHandler;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.screen.slot.Slot;
import net.minecraft.text.Text;

/**
 * Écran des coffres progressifs — DA Harbor 100 % vectorielle : panneau nuit
 * arrondi (SDF), une petite case arrondie derrière CHAQUE slot, zéro texture
 * vanilla. La taille suit le palier (le 16×13 mange presque tout l'écran).
 *
 * IMPORTANT rendu 1.21.1 : super.render() rappelle renderBackground en fin de
 * frame et repeindrait par-dessus (bug connu du projet) → renderBackground est
 * un NO-OP et le fond est peint en tête de render().
 */
public class HarborChestScreen extends HandledScreen<HarborChestScreenHandler> {

    /** panneau nuit : token NAVY du kit, légèrement translucide. */
    private static final int PANEL = (HarborLayout.NAVY & 0xFFFFFF) | 0xE0000000;
    /** petite case de slot : token du kit. */
    private static final int CELL = HarborLayout.PANEL_BG;
    private static final int CREAM = HarborLayout.CREAM;
    /** voile nuit posé sur le monde. */
    private static final int VEIL = 0x900A1118;
    private static final int RIM = 0x22FFFFFF;
    private static final int HAIRLINE = 0x14FFFFFF;

    public HarborChestScreen(HarborChestScreenHandler handler, PlayerInventory inventory, Text title) {
        super(handler, inventory, title);
        this.backgroundWidth = handler.bgWidth();
        this.backgroundHeight = handler.bgHeight();
        this.titleX = HarborChestScreenHandler.PAD;
        this.titleY = 8;
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        paintPanel(ctx);   // AVANT super : renderBackground est neutralisé
        super.render(ctx, mouseX, mouseY, delta);
        this.drawMouseoverTooltip(ctx, mouseX, mouseY);
    }

    /** NO-OP — super.render() le rappelle en fin de frame (1.21.1) et
     *  repeindrait le voile vanilla par-dessus notre fond. */
    @Override
    public void renderBackground(DrawContext ctx, int mouseX, int mouseY, float delta) {}

    /** no-op : tout le fond est peint en tête de render(). */
    @Override
    protected void drawBackground(DrawContext ctx, float delta, int mouseX, int mouseY) {}

    private void paintPanel(DrawContext ctx) {
        // voile nuit sur le monde, en forme SDF grainée (plus de ctx.fill dur)
        HarborShaders.rrect(ctx, -8, -8, this.width + 16, this.height + 16, 0, VEIL, 0, 0, 0.05f);

        // panneau : ombre douce + case nuit arrondie + liseré discret
        HarborShaders.shadow(ctx, x + 2, y + 8, backgroundWidth, backgroundHeight, 14, 9f, 0x8804070C);
        HarborShaders.rrect(ctx, x, y, backgroundWidth, backgroundHeight, 12, PANEL);
        HarborShaders.embossTop(ctx, x, y, backgroundWidth, backgroundHeight, 12); // relief bombé
        HarborShaders.outline(ctx, x, y, backgroundWidth, backgroundHeight, 12, 1.1f, RIM);

        // fine ligne de séparation coffre / inventaire joueur
        float divY = y + handler.playerInvY() - HarborChestScreenHandler.GAP / 2f - 1;
        HarborShaders.rrect(ctx, x + HarborChestScreenHandler.PAD, divY,
                handler.gridWidth(), 1.4f, 0.7f, HAIRLINE);

        // une case CREUSÉE derrière chaque slot (coffre + joueur) — géométrie identique à
        // HarborUi.slot(), teintée nuit pour rester lisible sur le panneau NAVY.
        // /!\ position dictée par le ScreenHandler : ne JAMAIS la décaler.
        for (Slot s : handler.slots) slotBg(ctx, x + s.x, y + s.y);
    }

    /** habillage d'un slot (17×17 centré sur la case vanilla de 16×16). */
    private static void slotBg(DrawContext ctx, float sx, float sy) {
        HarborShaders.rrect(ctx, sx - 0.5f, sy - 0.5f, 17f, 17f, 4f, CELL);
        HarborShaders.embossInset(ctx, sx - 0.5f, sy - 0.5f, 17f, 17f, 4f);
    }

    @Override
    protected void drawForeground(DrawContext ctx, int mouseX, int mouseY) {
        // titre DA (police harbor:smooth), pas de "Inventaire" vanilla gris
        HarborLayout.title(ctx, textRenderer, titleX, titleY, this.title.getString(),
                handler.gridWidth(), CREAM);
    }
}
