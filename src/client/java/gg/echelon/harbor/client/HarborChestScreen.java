package gg.echelon.harbor.client;

import gg.echelon.harbor.screen.HarborChestScreenHandler;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.screen.slot.Slot;
import net.minecraft.text.Text;

/**
 * Écran des coffres progressifs — MÊME DA MÉTAL que {@link HarborMachineScreen}
 * et {@link HarborUtilityScreen} : cadre {@code machine_back} en structure
 * (9-tranches, assets de la direction), plaques d'ombre, cases creusées dans la
 * palette du cadre, mot-symbole Harbor à cheval sur le bord haut. La taille
 * suit le palier (le 16×13 mange presque tout l'écran).
 *
 * IMPORTANT rendu 1.21.1 : super.render() rappelle renderBackground en fin de
 * frame et repeindrait par-dessus (bug connu du projet) → renderBackground est
 * un NO-OP et le fond est peint en tête de render().
 */
public class HarborChestScreen extends HandledScreen<HarborChestScreenHandler> {

    private static final int CREAM = MachineSkin.CREAM;
    private static final int HAIRLINE = (MachineSkin.BORDER & 0xFFFFFF) | 0x88000000;

    public HarborChestScreen(HarborChestScreenHandler handler, PlayerInventory inventory, Text title) {
        super(handler, inventory, title);
        this.backgroundWidth = handler.bgWidth();
        this.backgroundHeight = handler.bgHeight();
        this.titleX = HarborChestScreenHandler.PAD;
        this.titleY = 20;   // sous le plongeon du mot-symbole
    }

    @Override
    protected void init() {
        super.init();
        // même réservation du débord du mot-symbole que les écrans de machine
        int over = MachineSkin.wordOverhang(backgroundWidth);
        this.y = Math.max(over + 2, (this.height - this.backgroundHeight - over) / 2 + over);
        if (this.y + this.backgroundHeight > this.height) {
            this.y = Math.max(0, this.height - this.backgroundHeight);
        }
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        paintPanel(ctx);   // AVANT super : renderBackground est neutralisé
        ctx.draw();        // fin de la passe FORMES / TEXTURES
        super.render(ctx, mouseX, mouseY, delta);
        MachineSkin.wordmark(ctx, x, y, backgroundWidth);   // EN DERNIER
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
        MachineSkin.veil(ctx, this.width, this.height);

        // cadre EN STRUCTURE (asset machine_back) + sa plaque d'ombre
        MachineSkin.frame(ctx, x, y, backgroundWidth, backgroundHeight);

        // bandeau d'identité : le titre ne se pose JAMAIS sur l'aplat clair
        // du cadre (contraste), toujours sur une plaque, comme l'écran machine.
        int bandW = handler.gridWidth();
        MachineSkin.shadowPlate(ctx, x + HarborChestScreenHandler.PAD - 4, y + 13, bandW + 8, 21);
        MachineSkin.plate(ctx, x + HarborChestScreenHandler.PAD - 1, y + 14, bandW + 2, 16, 5f);

        // plaque d'ombre sous la grille du coffre : le socle du patron
        int gridTop = HarborChestScreenHandler.TITLE_H;
        int gridH = handler.playerInvY() - HarborChestScreenHandler.GAP - gridTop;
        MachineSkin.shadowPlate(ctx, x + HarborChestScreenHandler.PAD - 4,
                y + gridTop - 3, handler.gridWidth() + 8, gridH + 9);

        // fine ligne de séparation coffre / inventaire joueur
        float divY = y + handler.playerInvY() - HarborChestScreenHandler.GAP / 2f - 1;
        HarborShaders.rrect(ctx, x + HarborChestScreenHandler.PAD, divY,
                handler.gridWidth(), 1.4f, 0.7f, HAIRLINE);

        // une case CREUSÉE derrière chaque slot (coffre + joueur), DANS la palette
        // du cadre. /!\ position dictée par le ScreenHandler : ne JAMAIS la décaler.
        for (Slot s : handler.slots) MachineSkin.slot(ctx, x + s.x, y + s.y, 16f);
    }

    @Override
    protected void drawForeground(DrawContext ctx, int mouseX, int mouseY) {
        // titre DA (police harbor:smooth), pas de "Inventaire" vanilla gris
        HarborLayout.title(ctx, textRenderer, titleX, titleY, this.title.getString(),
                handler.gridWidth(), CREAM);
    }
}
