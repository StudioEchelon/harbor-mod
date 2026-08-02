package gg.echelon.harbor.client;

import gg.echelon.harbor.network.AccessoriesDataPayload;
import gg.echelon.harbor.network.AccessoryActionPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import static gg.echelon.harbor.client.HarborUi.CREAM;
import static gg.echelon.harbor.client.HarborUi.t;

/**
 * /accessoires, /curios — ÉQUIPEMENT D'ACCESSOIRES (Baubles/Curios) : les 5
 * emplacements à gauche (amulette, gants, anneau, ceinture, cape), la réserve
 * — les accessoires trouvés dans l'inventaire — à droite.
 *
 * <p>Deux gestes, un seul aboutissement : <b>clic</b> sur un item de la réserve
 * (il va tout seul dans SON emplacement) ou <b>glisser-déposer</b> vers la case
 * voulue. Clic sur un emplacement occupé = retrait. Le serveur revérifie tout ;
 * l'écran ne fait que proposer et se rafraîchit sur le payload de retour.</p>
 *
 * <p>DA MÉTAL commune aux écrans de bloc ({@link MachineSkin}) : cadre
 * générique (le seul asset dédié proche, {@code coffreUi/coffre.png}, porte le
 * wordmark « COFFRE » cuit dans le PNG — un stockage nommé, pas un
 * équipement ; le plaquer ici afficherait un titre faux, donc cadre générique
 * plutôt qu'une correspondance douteuse). Cases creusées {@link MachineSkin#slot}.</p>
 */
public class AccessoriesScreen extends Screen {

    private static final int W = 420, H = 262;
    private static final int SLOTS = 5;
    private static final String[] SLOT_LABELS = {"Amulette", "Gants", "Anneau", "Ceinture", "Cape"};

    private static final int ROW_H = 30, BOX = 24, BAG_ROW_H = 22, BAG_VISIBLE = 7;
    private static final int EMPTY_INK = MachineSkin.CREAM_FAINT;

    private AccessoriesDataPayload data;

    /** stacks résolus une fois à la réception (jamais dans la boucle de rendu). */
    private ItemStack[] eqStacks = new ItemStack[SLOTS];
    private Text[] eqNames = new Text[SLOTS];
    private ItemStack[] bagStacks = new ItemStack[0];
    private Text[] bagNames = new Text[0];

    private long openedAt;
    private boolean captured;
    private float scroll;

    /** index de réserve en cours de glissement, -1 sinon. */
    private int dragging = -1;
    /** géométrie recalculée à chaque frame (aucune allocation). */
    private final int[] slotBoxX = new int[SLOTS], slotBoxY = new int[SLOTS];
    private int bagX, bagY, bagW;
    private int hoverSlot = -1, hoverBag = -1;
    private ItemStack tooltipStack;

    public AccessoriesScreen(AccessoriesDataPayload d) {
        super(Text.literal("Accessoires"));
        apply(d);
    }

    public void update(AccessoriesDataPayload d) { apply(d); }

    // ══ CACHES ═══════════════════════════════════════════════════════════

    private void apply(AccessoriesDataPayload d) {
        this.data = d;
        for (int i = 0; i < SLOTS; i++) {
            String id = i < d.equipped().length ? d.equipped()[i] : "";
            eqStacks[i] = stackOf(id);
            eqNames[i] = eqStacks[i].isEmpty() ? null : t(eqStacks[i].getName().getString());
        }
        int n = d.bagIds().length;
        bagStacks = new ItemStack[n];
        bagNames = new Text[n];
        for (int i = 0; i < n; i++) {
            bagStacks[i] = stackOf(d.bagIds()[i]);
            bagNames[i] = t(bagStacks[i].isEmpty() ? "?" : bagStacks[i].getName().getString());
        }
        scroll = MathHelper.clamp(scroll, 0, Math.max(0, n - BAG_VISIBLE));
        dragging = -1;
    }

    private static ItemStack stackOf(String id) {
        if (id == null || id.isEmpty()) return ItemStack.EMPTY;
        Item item = Registries.ITEM.get(Identifier.of("harbor", id));
        return item == Items.AIR ? ItemStack.EMPTY : new ItemStack(item);
    }

    // ══ RENDU ════════════════════════════════════════════════════════════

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
                new String[]{"ACCESSOIRES"}, 0, mouseX, mouseY);
        int bodyY = HarborUi.bodyY(y);
        int top = HarborLayout.contentY(bodyY);

        int worn = 0;
        for (ItemStack s : eqStacks) if (s != null && !s.isEmpty()) worn++;
        int badgeW = HarborLayout.badge(ctx, textRenderer, worn + "/" + SLOTS + " portés",
                x + W - HarborLayout.PAD, HarborLayout.titleY(bodyY), 18, HarborLayout.GOLD);
        HarborLayout.title(ctx, textRenderer, x + HarborLayout.PAD, HarborLayout.titleY(bodyY),
                "ÉQUIPEMENT", W - HarborLayout.PAD * 2 - badgeW - HarborLayout.GAP, CREAM);

        int innerW = W - HarborLayout.PAD * 2;
        int leftW = 214, rightW = innerW - leftW - HarborLayout.GAP;
        int leftX = x + HarborLayout.PAD, rightX = leftX + leftW + HarborLayout.GAP;

        tooltipStack = null;
        hoverSlot = -1;
        hoverBag = -1;

        renderSlots(ctx, leftX, top, leftW, mouseX, mouseY);
        renderBag(ctx, rightX, top, rightW, mouseX, mouseY);

        // item en cours de glissement : collé au curseur, dessiné par-dessus tout
        if (dragging >= 0 && dragging < bagStacks.length)
            ctx.drawItem(bagStacks[dragging], mouseX - 8, mouseY - 8);

        super.render(ctx, mouseX, mouseY, delta);
        MachineSkin.wordmark(ctx, x, y, W);   // EN DERNIER (règle projet)
        if (tooltipStack != null && dragging < 0)
            ctx.drawItemTooltip(textRenderer, tooltipStack, mouseX, mouseY);
    }

    private void renderSlots(DrawContext ctx, int x, int y, int w, int mx, int my) {
        HarborLayout.sectionHeader(ctx, textRenderer, x, y - 12, "Emplacements");
        for (int i = 0; i < SLOTS; i++) {
            int ry = y + i * ROW_H;
            boolean hov = HarborLayout.hit(mx, my, x, ry, w, ROW_H - 4);
            if (hov) hoverSlot = i;

            HarborLayout.rowBg(ctx, x, ry, w, ROW_H - 4, dragging >= 0 && hov, hov);
            int bx = x + 5, by = ry + (ROW_H - 4 - BOX) / 2;
            slotBoxX[i] = bx; slotBoxY[i] = by;
            MachineSkin.slot(ctx, bx, by, BOX);

            ItemStack st = eqStacks[i];
            if (st != null && !st.isEmpty()) {
                ctx.drawItem(st, bx + 4, by + 4);
                ctx.drawText(textRenderer, HarborUi.bold(t(SLOT_LABELS[i])), bx + BOX + 10, ry + 4,
                        HarborLayout.GOLD, false);
                ctx.drawText(textRenderer, eqNames[i], bx + BOX + 10, ry + 14, CREAM, false);
                HarborLayout.right(ctx, textRenderer, t("✕"), x + w - 8, ry, ROW_H - 4,
                        hov ? 0xFFD64538 : MachineSkin.CREAM_DIM);
                if (hov) tooltipStack = st;
            } else {
                ctx.drawText(textRenderer, HarborUi.bold(t(SLOT_LABELS[i])), bx + BOX + 10, ry + 4,
                        MachineSkin.CREAM_DIM, false);
                ctx.drawText(textRenderer, t("vide"), bx + BOX + 10, ry + 14, EMPTY_INK, false);
            }
        }
    }

    private void renderBag(DrawContext ctx, int x, int y, int w, int mx, int my) {
        bagX = x; bagY = y; bagW = w;
        HarborLayout.sectionHeader(ctx, textRenderer, x, y - 12, "Réserve");
        int n = bagStacks.length;
        if (n > 0) {
            String cnt = String.valueOf(n);
            HarborLayout.right(ctx, textRenderer, cnt, x + w, y - 12, 9, MachineSkin.CREAM_FAINT);
        }
        if (n == 0) {
            ctx.drawText(textRenderer, t("Aucun accessoire"), x + 4, y + 6, EMPTY_INK, false);
            ctx.drawText(textRenderer, t("dans l'inventaire."), x + 4, y + 18, EMPTY_INK, false);
            return;
        }
        int start = (int) scroll;
        int shown = Math.min(BAG_VISIBLE, n - start);
        for (int k = 0; k < shown; k++) {
            int i = start + k;
            int ry = y + k * BAG_ROW_H;
            boolean hov = HarborLayout.hit(mx, my, x, ry, w, BAG_ROW_H - 3);
            if (hov && dragging < 0) hoverBag = i;

            HarborLayout.rowBg(ctx, x, ry, w, BAG_ROW_H - 3, false, hov);
            ctx.drawItem(bagStacks[i], x + 3, ry + 1);
            ctx.drawText(textRenderer, t(clip(bagNames[i].getString(), w - 28)),
                    x + 22, ry + 5, CREAM, false);
            if (hov && dragging < 0) tooltipStack = bagStacks[i];
        }
        HarborLayout.scrollbar(ctx, x + w + 2, y, BAG_VISIBLE * BAG_ROW_H, n, BAG_VISIBLE, start);
    }

    // ══ INTERACTION ══════════════════════════════════════════════════════

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button == 0) {
            if (hoverBag >= 0) { dragging = hoverBag; return true; }
            if (hoverSlot >= 0 && !eqStacks[hoverSlot].isEmpty()) {
                send(AccessoryActionPayload.OP_UNEQUIP, hoverSlot);
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (button == 0 && dragging >= 0) {
            int idx = dragging;
            dragging = -1;
            // relâché sur une case OU simple clic dans la réserve : même issue,
            // le serveur range l'accessoire dans SON emplacement.
            boolean onSlot = false;
            for (int i = 0; i < SLOTS; i++)
                if (HarborLayout.hit(mx, my, slotBoxX[i] - 5, slotBoxY[i] - 3, 214, BOX + 6)) onSlot = true;
            boolean onBag = mx >= bagX && mx <= bagX + bagW && my >= bagY
                    && my <= bagY + BAG_VISIBLE * BAG_ROW_H;
            if ((onSlot || onBag) && idx < data.bagSlots().length)
                send(AccessoryActionPayload.OP_EQUIP, data.bagSlots()[idx]);
            return true;
        }
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double hAmount, double vAmount) {
        int n = bagStacks.length;
        if (n > BAG_VISIBLE) {
            scroll = MathHelper.clamp(scroll - (float) vAmount, 0, n - BAG_VISIBLE);
            return true;
        }
        return super.mouseScrolled(mx, my, hAmount, vAmount);
    }

    private void send(byte op, int index) {
        sfx(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, op == AccessoryActionPayload.OP_EQUIP ? 1.2f : 0.9f);
        ClientPlayNetworking.send(new AccessoryActionPayload(op, index));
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
