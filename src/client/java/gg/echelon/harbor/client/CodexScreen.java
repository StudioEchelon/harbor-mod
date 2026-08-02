package gg.echelon.harbor.client;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.item.ToolItem;
import net.minecraft.recipe.AbstractCookingRecipe;
import net.minecraft.recipe.CraftingRecipe;
import net.minecraft.recipe.Ingredient;
import net.minecraft.recipe.Recipe;
import net.minecraft.recipe.RecipeEntry;
import net.minecraft.recipe.ShapedRecipe;
import net.minecraft.recipe.SmokingRecipe;
import net.minecraft.recipe.StonecuttingRecipe;
import net.minecraft.registry.Registries;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Locale;

import static gg.echelon.harbor.client.HarborUi.*;

/**
 * CODEX DU MARIN — DA MÉTAL commune aux écrans de bloc ({@link MachineSkin}),
 * cadre générique posé sur le monde flouté ({@code wiki.png} de la direction
 * est déjà pris par {@link WikiScreen} — un autre écran, un autre sujet ; le
 * dupliquer ici créerait deux écrans à l'identité visuelle indiscernable).
 * Onglets = catégories, recherche en pilule, grille à scroll fluide. Clic
 * gauche = recette (établi 3×3 + four/fumage avec temps & xp), clic droit =
 * usages ; chaque ingrédient est cliquable, bouton ‹ + pile d'historique pour
 * revenir. R / U depuis n'importe quel inventaire.
 */
public class CodexScreen extends Screen {

    private enum Mode { BROWSE, RECIPES, USES }

    private static final int W = 500, H = 316, CELL = 18;

    // ── couleurs PROPRES à cet écran ────────────────────────────────────────
    private static final int PILL_SHADOW = 0xE617242A; // ombre encre des pilules crème
    private static final int CELL_HOVER = 0x59FFFFFF;  // case de grille survolée
    private static final int CELL_HARBOR = 0x26F2B33D; // case d'un item Harbor (teinte or)
    private static final int SLOT_DEEP = 0x660F2168;   // case creusée d'une recette
    private static final int SLOT_EDGE = 0x22FFFFFF;   // liseré de case
    private static final int CARD_BG = 0x40FFFFFF;     // fond de carte de recette
    private static final int SKY = 0xFFA8D4EE;         // nom de station
    private static final int FLAME = 0xFFFF9A54;       // flèche de cuisson
    private static final String[] TAB_KEYS = {"harbor.ui.codex.tab.all", "harbor.ui.codex.tab.harbor", "harbor.ui.codex.tab.tools", "harbor.ui.codex.tab.blocks", "harbor.ui.codex.tab.food"};

    private static List<ItemStack> ALL;   // cache global, construit une fois

    private final boolean reopenInventory;
    private Mode mode = Mode.BROWSE;
    private ItemStack target = ItemStack.EMPTY;
    private List<RecipeEntry<?>> shown = List.of();
    private final Deque<Object[]> history = new ArrayDeque<>();

    private TextFieldWidget search;
    private String query = "";
    private int tab = 0;
    private List<ItemStack> filtered = List.of();
    private float scrollF = 0, scrollTarget = 0;         // scroll de la grille (en px)
    private float rScrollF = 0, rScrollTarget = 0;       // scroll des recettes
    private long openedAt;
    private boolean captured;

    private record Hot(int x, int y, ItemStack stack) {}
    private final List<Hot> hot = new ArrayList<>();

    public CodexScreen(boolean reopenInventory) {
        super(Text.translatable("harbor.ui.codex.title"));
        this.reopenInventory = reopenInventory;
    }

    /** ouvre directement sur la recette (R) ou les usages (U) d'un item. */
    public CodexScreen(boolean reopenInventory, ItemStack stack, boolean uses) {
        this(reopenInventory);
        mode = uses ? Mode.USES : Mode.RECIPES;
        target = stack.copy();
    }

    private String[] tabLabels() {
        String[] out = new String[TAB_KEYS.length];
        for (int i = 0; i < out.length; i++) out[i] = tr(TAB_KEYS[i]);
        return out;
    }

    private int px() { return width / 2 - W / 2; }
    /** le dossier descend du demi-débord réservé au mot-symbole Harbor. */
    private int py() {
        int over = MachineSkin.wordOverhang(W);
        return Math.max(over + 2, height / 2 - H / 2 + over / 2);
    }

    @Override
    protected void init() {
        openedAt = Util.getMeasuringTimeMs();
        // capture UNE fois par ouverture : init() est rappelé à chaque resize
        if (!captured) {
            FrostedBackground.capture();
            captured = true;
            sfx(gg.echelon.harbor.HarborSounds.UI_FOLDER_OPEN, 1.0f);
        }
        if (ALL == null) {
            ALL = new ArrayList<>();
            for (var item : Registries.ITEM) {
                if (item != Items.AIR) ALL.add(new ItemStack(item));
            }
            ALL.sort(Comparator.comparingInt(s ->
                    Registries.ITEM.getId(s.getItem()).getNamespace().equals("harbor") ? 0 : 1));
        }
        search = new TextFieldWidget(textRenderer, px() + W - 160, py() + 46, 132, 12, Text.literal(""));
        search.setPlaceholder(t(tr("harbor.ui.codex.search_placeholder")).copy().withColor(0x6B8299));
        search.setText(query);
        search.setDrawsBackground(false);
        search.setEditableColor(0x17242A);
        search.setMaxLength(28);
        search.setChangedListener(q -> { query = q; scrollF = scrollTarget = 0; refilter(); });
        addDrawableChild(search);
        refilter();
        if (mode != Mode.BROWSE) refreshRecipes();
    }

    // ── filtres ───────────────────────────────────────────────────────
    private boolean inTab(Item item) {
        return switch (tab) {
            case 1 -> Registries.ITEM.getId(item).getNamespace().equals("harbor");
            case 2 -> item instanceof ToolItem || item.getDefaultStack().isDamageable();
            case 3 -> item instanceof BlockItem;
            case 4 -> item.getComponents().contains(net.minecraft.component.DataComponentTypes.FOOD);
            default -> true;
        };
    }

    private void refilter() {
        String q = query.toLowerCase(Locale.ROOT).trim();
        List<ItemStack> out = new ArrayList<>();
        for (ItemStack s : ALL) {
            if (!inTab(s.getItem())) continue;
            if (!q.isEmpty()
                    && !s.getName().getString().toLowerCase(Locale.ROOT).contains(q)
                    && !Registries.ITEM.getId(s.getItem()).getPath().contains(q)) continue;
            out.add(s);
        }
        filtered = out;
    }

    private void refreshRecipes() {
        shown = recipesFor(target, mode == Mode.USES);
        rScrollF = rScrollTarget = 0;
    }

    private List<RecipeEntry<?>> recipesFor(ItemStack stack, boolean uses) {
        List<RecipeEntry<?>> out = new ArrayList<>();
        if (client == null || client.world == null) return out;
        var regs = client.world.getRegistryManager();
        for (RecipeEntry<?> e : client.world.getRecipeManager().values()) {
            Recipe<?> r = e.value();
            if (!(r instanceof CraftingRecipe) && !(r instanceof AbstractCookingRecipe)
                    && !(r instanceof StonecuttingRecipe)) continue;
            if (!uses) {
                if (r.getResult(regs).getItem() == stack.getItem()) out.add(e);
            } else {
                outer:
                for (Ingredient ing : r.getIngredients()) {
                    for (ItemStack s : ing.getMatchingStacks()) {
                        if (s.getItem() == stack.getItem()) { out.add(e); break outer; }
                    }
                }
            }
        }
        // l'établi d'abord, puis cuisson, puis tailleur — lecture naturelle
        out.sort(Comparator.comparingInt(e -> e.value() instanceof CraftingRecipe ? 0
                : e.value() instanceof AbstractCookingRecipe ? 1 : 2));
        return out;
    }

    // ── navigation ────────────────────────────────────────────────────
    private void open(ItemStack stack, boolean uses) {
        history.push(new Object[]{mode, target, scrollTarget});
        mode = uses ? Mode.USES : Mode.RECIPES;
        target = stack.copyWithCount(1);
        refreshRecipes();
        sfx(gg.echelon.harbor.HarborSounds.UI_SELECT, 1.2f);
    }

    private void back() {
        if (history.isEmpty()) return;
        Object[] st = history.pop();
        mode = (Mode) st[0];
        target = (ItemStack) st[1];
        scrollF = scrollTarget = (Float) st[2];
        if (mode != Mode.BROWSE) refreshRecipes();
        sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 0.9f);
    }

    @Override
    public void close() {
        if (mode != Mode.BROWSE || !history.isEmpty()) {
            if (history.isEmpty()) { mode = Mode.BROWSE; sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 0.9f); }
            else back();
            return;
        }
        if (client == null) return;
        if (reopenInventory && client.player != null) client.setScreen(new InventoryScreen(client.player));
        else client.setScreen(null);
    }

    private void exitAll() {
        history.clear();
        mode = Mode.BROWSE;
        if (client == null) return;
        if (reopenInventory && client.player != null) client.setScreen(new InventoryScreen(client.player));
        else client.setScreen(null);
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    // ── rendu ─────────────────────────────────────────────────────────
    @Override
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        // NO-OP : fond peint en tête de render(). En 1.21.1 super.render()
        // rappelle renderBackground() — s'il peignait ici il couvrirait le dossier.
    }

    private int _hoverTab = -1;
    private int[] _backZone;

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        FrostedBackground.draw(ctx, width, height);
        hot.clear();
        _backZone = null;
        long now = Util.getMeasuringTimeMs();
        float open = MathHelper.clamp((now - openedAt) / 260f, 0f, 1f);
        open = 1 - (1 - open) * (1 - open);
        int x = px(), y = py() + (int) ((1 - open) * 26);

        _hoverTab = MachineSkin.folder(ctx, textRenderer, x, y, W, H, tabLabels(), tab, mouseX, mouseY);
        int bodyY = HarborUi.bodyY(y);

        if (mode == Mode.BROWSE) {
            renderBrowse(ctx, x, y, bodyY, mouseX, mouseY);
        } else {
            if (search != null) search.visible = false;
            renderRecipes(ctx, x, bodyY, mouseX, mouseY);
        }
        super.render(ctx, mouseX, mouseY, delta);

        Hot h = hoveredHot(mouseX, mouseY);
        if (h != null && !h.stack.isEmpty()) HarborTooltip.render(ctx, mouseX, mouseY, h.stack);

        MachineSkin.wordmark(ctx, x, y, W);   // EN DERNIER (règle projet)
    }

    private void renderBrowse(DrawContext ctx, int x, int y, int bodyY, int mouseX, int mouseY) {
        // pilule de recherche crème (loupe + champ) — posée d'abord : elle borne le titre
        final int searchW = 168;
        int sx = x + W - HarborLayout.PAD - searchW, sy = HarborLayout.titleY(bodyY);
        HarborLayout.title(ctx, textRenderer, x + HarborLayout.PAD, sy,
                tr("harbor.ui.codex.headline"),
                sx - HarborLayout.GAP - (x + HarborLayout.PAD), CREAM);

        HarborShaders.rrect(ctx, sx + 1, sy + 2, searchW, 19, 9.5f, PILL_SHADOW);
        HarborShaders.rrect(ctx, sx, sy, searchW, 19, 9.5f, CREAM, 0, 0, 0.05f);
        HarborShaders.embossInset(ctx, sx, sy, searchW, 19, 9.5f); // champ creusé
        ctx.drawText(textRenderer, t("🔍"), sx + 8, sy + 6, INK, false);
        search.visible = true;
        search.setX(sx + 24);
        search.setY(sy + 6);

        // grille scrollable — logement creusé dans le métal
        int gx = x + HarborLayout.PAD, gy = HarborLayout.contentY(bodyY);
        int cols = (W - HarborLayout.PAD * 2) / CELL, viewH = H - 110;
        MachineSkin.well(ctx, gx - 6, gy - 6, cols * CELL + 12, viewH + 12, HarborLayout.RADIUS);
        int totalRows = (filtered.size() + cols - 1) / cols;
        int maxScroll = Math.max(0, totalRows * CELL - viewH);
        scrollTarget = MathHelper.clamp(scrollTarget, 0, maxScroll);
        scrollF = MathHelper.lerp(0.35f, scrollF, scrollTarget);

        ctx.enableScissor(gx, gy, gx + cols * CELL, gy + viewH);
        int first = Math.max(0, (int) scrollF / CELL * cols);
        int last = Math.min(filtered.size(), first + cols * (viewH / CELL + 2));
        for (int i = first; i < last; i++) {
            int c = i % cols, r = i / cols;
            int ix = gx + c * CELL, iy = gy + r * CELL - (int) scrollF;
            boolean hover = mouseX >= ix && mouseX < ix + CELL && mouseY >= iy && mouseY < iy + CELL
                    && mouseY >= gy && mouseY < gy + viewH;
            if (hover) {
                HarborShaders.rrect(ctx, ix, iy, CELL, CELL, 4, CELL_HOVER);
            } else if (Registries.ITEM.getId(filtered.get(i).getItem()).getNamespace().equals("harbor")) {
                HarborShaders.rrect(ctx, ix, iy, CELL, CELL, 4, CELL_HARBOR);   // items Harbor teintés or
            }
            ctx.drawItem(filtered.get(i), ix + 1, iy + 1);
            if (iy + CELL > gy && iy < gy + viewH) hot.add(new Hot(ix, iy, filtered.get(i)));
        }
        ctx.disableScissor();

        // barre de défilement : celle DU KIT
        HarborLayout.scrollbar(ctx, gx + cols * CELL + 8, gy, viewH,
                totalRows * CELL, viewH, (int) scrollF);

        ctx.drawText(textRenderer, t(tr("harbor.ui.codex.hint_click")),
                x + HarborLayout.PAD, y + H - 20, MachineSkin.CREAM_DIM, false);
        String n = tr("harbor.ui.codex.item_count", filtered.size());
        HarborLayout.right(ctx, textRenderer, n, x + W - HarborLayout.PAD, y + H - 20,
                HarborLayout.TEXT_H, HarborLayout.GOLD);
    }

    private void renderRecipes(DrawContext ctx, int x, int bodyY, int mouseX, int mouseY) {
        // bouton retour ‹ : bouton STANDARD du kit
        int bx = x + HarborLayout.PAD, by = HarborLayout.titleY(bodyY);
        boolean bHov = HarborLayout.hit(mouseX, mouseY, bx, by, 24, 20);
        HarborLayout.button(ctx, textRenderer, bx, by, 24, 20, "‹", bHov, true, CREAM);
        _backZone = new int[]{bx, by, bx + 24, by + 20};

        // bloc titre : icône + nom (clampé) puis sous-titre, contenu bien en dessous
        int descY = HarborLayout.contentY(bodyY) - HarborLayout.GAP;
        ctx.drawItem(target, bx + 34, by + 2);
        HarborLayout.title(ctx, textRenderer, bx + 56, by, target.getName().getString(),
                W - HarborLayout.PAD * 2 - 56, CREAM);
        ctx.drawText(textRenderer, t(mode == Mode.RECIPES ? tr("harbor.ui.codex.how_to_get") : tr("harbor.ui.codex.what_for")),
                bx + 56, descY, MachineSkin.CREAM_DIM, false);

        int lx = x + HarborLayout.PAD, ly = descY + HarborLayout.TEXT_H + HarborLayout.GAP;
        int lw = W - HarborLayout.PAD * 2, lh = H - 116;
        MachineSkin.well(ctx, lx - 6, ly - 6, lw + 12, lh + 12, HarborLayout.RADIUS);
        if (shown.isEmpty()) {
            ctx.drawText(textRenderer, t(mode == Mode.RECIPES
                    ? tr("harbor.ui.codex.no_recipe")
                    : tr("harbor.ui.codex.no_uses")), lx + 8, ly + 14, MachineSkin.CREAM_DIM, false);
        }

        int total = 0;
        for (RecipeEntry<?> e : shown) total += cardHeight(e.value()) + 8;
        rScrollTarget = MathHelper.clamp(rScrollTarget, 0, Math.max(0, total - lh));
        rScrollF = MathHelper.lerp(0.35f, rScrollF, rScrollTarget);

        ctx.enableScissor(lx, ly, lx + lw, ly + lh);
        int cy = ly + 2 - (int) rScrollF;
        for (RecipeEntry<?> e : shown) {
            int ch = cardHeight(e.value());
            if (cy + ch >= ly && cy <= ly + lh) renderCard(ctx, e.value(), lx + 4, cy, lw - 8);
            cy += ch + 8;
        }
        ctx.disableScissor();

        // barre de défilement : celle DU KIT
        HarborLayout.scrollbar(ctx, lx + lw + 8, ly, lh, total, lh, (int) rScrollF);
        ctx.drawText(textRenderer, t(tr("harbor.ui.codex.hint_back")),
                x + HarborLayout.PAD, py() + H - 20, MachineSkin.CREAM_DIM, false);
    }

    private int cardHeight(Recipe<?> r) {
        return r instanceof CraftingRecipe ? 74 : 46;
    }

    private ItemStack cycled(Ingredient ing) {
        ItemStack[] s = ing.getMatchingStacks();
        if (s.length == 0) return ItemStack.EMPTY;
        return s[(int) ((Util.getMeasuringTimeMs() / 900) % s.length)];
    }

    /**
     * Case creusée sur le dossier bleu.
     *
     * <p>PERF : {@code embossInset} émet <b>8</b> {@code rrect} (donc 8 draw
     * calls, chacun flushant le batch vanilla) — sa javadoc annonce « 2 quads »,
     * c'est faux. Sur une carte de craft de 9 cases + la case résultat, ça
     * faisait ~80 draw calls pour du modelé <b>invisible sur 18 px</b>. Avec 4 à
     * 6 cartes visibles, cet écran dépassait 450 draw calls par frame. Les deux
     * liserés (fond creusé + contour) suffisent à cette taille.</p>
     */
    private void slot(DrawContext ctx, int sx, int sy) {
        HarborShaders.rrect(ctx, sx, sy, CELL, CELL, 4, SLOT_DEEP);
        HarborShaders.outline(ctx, sx, sy, CELL, CELL, 4, 1f, SLOT_EDGE);
    }

    private void put(DrawContext ctx, ItemStack s, int sx, int sy) {
        if (s.isEmpty()) return;
        ctx.drawItem(s, sx + 1, sy + 1);
        if (s.getCount() > 1) ctx.drawItemInSlot(textRenderer, s, sx + 1, sy + 1);
        hot.add(new Hot(sx, sy, s));
    }

    private void renderCard(DrawContext ctx, Recipe<?> r, int lx, int cy, int lw) {
        var regs = client.world.getRegistryManager();
        int ch = cardHeight(r);
        HarborShaders.shadow(ctx, lx + 1, cy + 2, lw, ch, 8, 6f, 0x4A17242A);
        HarborShaders.rrect(ctx, lx, cy, lw, ch, 8, CARD_BG);
        HarborShaders.embossTop(ctx, lx, cy, lw, ch, 8); // carte bombée
        HarborShaders.rrect(ctx, lx, cy, 3, ch, 1.5f, HarborLayout.GOLD);
        ItemStack result = r.getResult(regs);

        if (r instanceof CraftingRecipe) {
            ctx.drawText(textRenderer, t(tr("harbor.ui.codex.station.crafting")), lx + 10, cy + 5, SKY, false);
            var ings = r.getIngredients();
            int gx = lx + 10, gy = cy + 16;
            int rw = 3;
            if (r instanceof ShapedRecipe sr) rw = sr.getWidth();
            for (int i = 0; i < 9; i++) slot(ctx, gx + (i % 3) * CELL, gy + (i / 3) * CELL);
            for (int i = 0; i < ings.size(); i++) {
                int col = r instanceof ShapedRecipe ? i % rw : i % 3;
                int row = r instanceof ShapedRecipe ? i / rw : i / 3;
                put(ctx, cycled(ings.get(i)), gx + col * CELL, gy + row * CELL);
            }
            ctx.drawText(textRenderer, t("➜"), gx + 64, gy + 23, CREAM, false);
            slot(ctx, gx + 82, gy + 18);
            put(ctx, result, gx + 82, gy + 18);
        } else if (r instanceof AbstractCookingRecipe cook) {
            boolean smoke = r instanceof SmokingRecipe;
            ctx.drawText(textRenderer, t(smoke ? tr("harbor.ui.codex.station.smoker") : tr("harbor.ui.codex.station.furnace")), lx + 10, cy + 5, SKY, false);
            int gx = lx + 10, gy = cy + 18;
            slot(ctx, gx, gy);
            if (!r.getIngredients().isEmpty()) put(ctx, cycled(r.getIngredients().get(0)), gx, gy);
            ctx.drawText(textRenderer, t("🔥 ➜"), gx + 26, gy + 5, FLAME, false);
            slot(ctx, gx + 56, gy);
            put(ctx, result, gx + 56, gy);
            String info = (cook.getCookingTime() / 20f) + " s   ✦ " + cook.getExperience() + " xp";
            ctx.drawText(textRenderer, t(info), gx + 86, gy + 5, MachineSkin.CREAM_DIM, false);
        } else {
            ctx.drawText(textRenderer, t(tr("harbor.ui.codex.station.stonecutter")), lx + 10, cy + 5, SKY, false);
            int gx = lx + 10, gy = cy + 18;
            slot(ctx, gx, gy);
            if (!r.getIngredients().isEmpty()) put(ctx, cycled(r.getIngredients().get(0)), gx, gy);
            ctx.drawText(textRenderer, t("⛏ ➜"), gx + 26, gy + 5, CREAM, false);
            slot(ctx, gx + 56, gy);
            put(ctx, result, gx + 56, gy);
        }
    }

    private Hot hoveredHot(int mouseX, int mouseY) {
        for (Hot h : hot) {
            if (mouseX >= h.x && mouseX < h.x + CELL && mouseY >= h.y && mouseY < h.y + CELL) return h;
        }
        return null;
    }

    // ── entrées ───────────────────────────────────────────────────────
    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (mode == Mode.BROWSE && _hoverTab >= 0 && _hoverTab != tab) {
            tab = _hoverTab;
            scrollF = scrollTarget = 0;
            refilter();
            sfx(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, 1.0f);
            return true;
        }
        if (_backZone != null && mx >= _backZone[0] && mx <= _backZone[2]
                && my >= _backZone[1] && my <= _backZone[3]) {
            close();   // dépile l'historique, ou retourne au browse
            return true;
        }
        Hot h = hoveredHot((int) mx, (int) my);
        if (h != null && !h.stack.isEmpty()) {
            open(h.stack, button == 1);
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double hx, double vy) {
        if (mode == Mode.BROWSE) scrollTarget -= (float) vy * CELL * 1.5f;
        else rScrollTarget -= (float) vy * 24;
        return true;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (mode == Mode.BROWSE && search.isFocused()
                && keyCode != org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE) {
            return search.keyPressed(keyCode, scanCode, modifiers) || search.isActive()
                    || super.keyPressed(keyCode, scanCode, modifiers);
        }
        // R / U sur un item survolé : rebond direct
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_R || keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_U) {
            var c = client;
            if (c != null) {
                double mx = c.mouse.getX() * width / (double) c.getWindow().getWidth();
                double my = c.mouse.getY() * height / (double) c.getWindow().getHeight();
                Hot h = hoveredHot((int) mx, (int) my);
                if (h != null) {
                    open(h.stack, keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_U);
                    return true;
                }
            }
        }
        // BACKSPACE hors recherche = retour historique
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_BACKSPACE && mode != Mode.BROWSE) {
            close();
            return true;
        }
        if (client != null && client.options.inventoryKey.matchesKey(keyCode, scanCode)) {
            exitAll();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override public boolean shouldPause() { return false; }
}
