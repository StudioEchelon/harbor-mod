package gg.echelon.harbor.client;

import gg.echelon.harbor.network.KitSavePayload;
import gg.echelon.harbor.screen.HarborChestScreenHandler;
import gg.echelon.harbor.screen.KitEditScreenHandler;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.screen.slot.Slot;
import net.minecraft.text.Text;

/**
 * ÉDITEUR DE KIT (staff) — DA Harbor sobre, calquée sur {@link HarborChestScreen}
 * (panneau nuit SDF, une case arrondie derrière chaque slot). En haut, un bandeau
 * de méta : champ NOM, champ DESCRIPTION, champ COOLDOWN (secondes), un toggle
 * « permission requise », et un bouton ENREGISTRER. Dessous, la GRILLE TAMPON 9×3
 * que le staff remplit par drag&amp;drop, puis l'inventaire joueur.
 *
 * <p>À l'enregistrement, seule la méta est envoyée (C2S) : les ITEMS sont lus
 * côté serveur dans le tampon du ScreenHandler (source de vérité, re-vérif perm).
 */
public class KitEditScreen extends HandledScreen<KitEditScreenHandler> {

    // ── tokens du kit (plus d'hex libres) ────────────────────────────────
    private static final int PANEL = (HarborLayout.NAVY & 0xFFFFFF) | 0xE0000000;
    private static final int CELL = HarborLayout.PANEL_BG;
    private static final int CREAM = HarborLayout.CREAM;
    private static final int VEIL = 0x900A1118;
    private static final int RIM = 0x22FFFFFF;
    private static final int HAIRLINE = 0x14FFFFFF;
    /** anneau de focus d'un champ de saisie. */
    private static final int FOCUS = (HarborLayout.TEAL & 0xFFFFFF) | 0xCC000000;

    private TextFieldWidget nameField, descField, cooldownField;
    private boolean requirePerm;

    // rectangles immédiats (toggle perm + enregistrer), hit-testés dans mouseClicked
    private int permX, permY, permW, permH;
    private int saveX, saveY, saveW, saveH;

    public KitEditScreen(KitEditScreenHandler handler, PlayerInventory inventory, Text title) {
        super(handler, inventory, title);
        this.backgroundWidth = handler.bgWidth();
        this.backgroundHeight = handler.bgHeight();
        this.titleX = HarborChestScreenHandler.PAD;
        this.titleY = 8;
        this.requirePerm = handler.initRequirePerm;
    }

    @Override
    protected void init() {
        super.init();
        int fx = x + HarborChestScreenHandler.PAD + 4;
        int fw = handler.gridWidth() - 8;   // la cuve du champ ajoute 4 px de chaque côté

        nameField = field(fx, y + 24, fw, tr("harbor.ui.kitedit.name"), 24);
        nameField.setText(handler.initName);
        descField = field(fx, y + 44, fw, tr("harbor.ui.kitedit.desc"), 64);
        descField.setText(handler.initDesc);
        cooldownField = field(fx, y + 66, 66, tr("harbor.ui.kitedit.cooldown"), 9);
        cooldownField.setText(String.valueOf(handler.initCooldown));

        addDrawableChild(nameField);
        addDrawableChild(descField);
        addDrawableChild(cooldownField);
    }

    private TextFieldWidget field(int fx, int fy, int fw, String placeholder, int max) {
        TextFieldWidget f = new TextFieldWidget(textRenderer, fx, fy, fw, 14, Text.literal(""));
        f.setPlaceholder(HarborUi.t(placeholder).copy().withColor(HarborUi.CYAN_PALE & 0xFFFFFF));
        f.setDrawsBackground(false);
        f.setMaxLength(max);
        f.setEditableColor(0xF2E9DA);
        return f;
    }

    private static String tr(String k) { return HarborUi.tr(k); }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        paintPanel(ctx);
        super.render(ctx, mouseX, mouseY, delta);

        // fonds arrondis derrière les champs de texte (lisibilité)
        underField(ctx, nameField);
        underField(ctx, descField);
        underField(ctx, cooldownField);
        // (les widgets sont déjà dessinés par super.render ; on repasse leur texte)
        nameField.render(ctx, mouseX, mouseY, delta);
        descField.render(ctx, mouseX, mouseY, delta);
        cooldownField.render(ctx, mouseX, mouseY, delta);

        // toggle « permission requise »
        permW = 86; permH = 16; permX = x + HarborChestScreenHandler.PAD + 78; permY = y + 65;
        boolean phov = HarborLayout.hit(mouseX, mouseY, permX, permY, permW, permH);
        HarborLayout.button(ctx, textRenderer, permX, permY, permW, permH,
                requirePerm ? tr("harbor.ui.kitedit.perm_on") : tr("harbor.ui.kitedit.perm_off"),
                phov, true, requirePerm ? HarborUi.GOLD : HarborUi.DIM);

        // bouton ENREGISTRER (pleine largeur)
        saveW = handler.gridWidth(); saveH = 18;
        saveX = x + HarborChestScreenHandler.PAD; saveY = y + 86;
        boolean shov = HarborLayout.hit(mouseX, mouseY, saveX, saveY, saveW, saveH);
        HarborLayout.button(ctx, textRenderer, saveX, saveY, saveW, saveH,
                tr("harbor.ui.kitedit.save"), shov, true, HarborUi.GREEN);

        this.drawMouseoverTooltip(ctx, mouseX, mouseY);
    }

    private void underField(DrawContext ctx, TextFieldWidget f) {
        // cuve CREUSÉE + ANNEAU DE FOCUS visible quand le champ a le focus
        float bx = f.getX() - 4, by = f.getY() - 3, bw = f.getWidth() + 8, bh = 18;
        HarborShaders.rrect(ctx, bx, by, bw, bh, 5, CELL);
        HarborShaders.embossInset(ctx, bx, by, bw, bh, 5);
        if (f.isFocused()) HarborShaders.outline(ctx, bx, by, bw, bh, 5, 1.4f, FOCUS);
    }

    @Override
    public void renderBackground(DrawContext ctx, int mouseX, int mouseY, float delta) {}

    @Override
    protected void drawBackground(DrawContext ctx, float delta, int mouseX, int mouseY) {}

    private void paintPanel(DrawContext ctx) {
        // voile nuit en forme SDF grainée (plus de ctx.fill dur)
        HarborShaders.rrect(ctx, -8, -8, this.width + 16, this.height + 16, 0, VEIL, 0, 0, 0.05f);
        HarborShaders.shadow(ctx, x + 2, y + 8, backgroundWidth, backgroundHeight, 14, 9f, 0x8804070C);
        HarborShaders.rrect(ctx, x, y, backgroundWidth, backgroundHeight, 12, PANEL);
        HarborShaders.embossTop(ctx, x, y, backgroundWidth, backgroundHeight, 12);
        HarborShaders.outline(ctx, x, y, backgroundWidth, backgroundHeight, 12, 1.1f, RIM);

        // séparateur méta / grille tampon
        float sepY = y + KitEditScreenHandler.META_H - 6;
        HarborShaders.rrect(ctx, x + HarborChestScreenHandler.PAD, sepY,
                handler.gridWidth(), 1.4f, 0.7f, HAIRLINE);
        // séparateur grille / inventaire joueur
        float divY = y + handler.playerInvY() - HarborChestScreenHandler.GAP / 2f - 1;
        HarborShaders.rrect(ctx, x + HarborChestScreenHandler.PAD, divY,
                handler.gridWidth(), 1.4f, 0.7f, HAIRLINE);

        // case CREUSÉE derrière chaque slot — /!\ position dictée par le
        // ScreenHandler (tampon + inventaire) : ne JAMAIS la décaler.
        for (Slot s : handler.slots) {
            HarborShaders.rrect(ctx, x + s.x - 0.5f, y + s.y - 0.5f, 17f, 17f, 4f, CELL);
            HarborShaders.embossInset(ctx, x + s.x - 0.5f, y + s.y - 0.5f, 17f, 17f, 4f);
        }
    }

    @Override
    protected void drawForeground(DrawContext ctx, int mouseX, int mouseY) {
        // titre : display AVEC clamp (bascule en fonte lisible s'il déborde)
        HarborLayout.title(ctx, textRenderer, titleX, titleY,
                tr("harbor.ui.kitedit.header"), handler.gridWidth(), CREAM);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (HarborLayout.hit((int) mx, (int) my, permX, permY, permW, permH)) {
            requirePerm = !requirePerm;
            sfx(1.1f);
            return true;
        }
        if (HarborLayout.hit((int) mx, (int) my, saveX, saveY, saveW, saveH)) {
            long cd;
            try { cd = Math.max(0, Long.parseLong(cooldownField.getText().trim())); }
            catch (NumberFormatException e) { cd = 0; }
            ClientPlayNetworking.send(new KitSavePayload(
                    nameField.getText().trim(), descField.getText().trim(), cd, requirePerm));
            sfx(1.3f);
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    private void sfx(float pitch) {
        if (client != null && client.player != null)
            client.player.playSound(gg.echelon.harbor.HarborSounds.UI_CLICK, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }
}
