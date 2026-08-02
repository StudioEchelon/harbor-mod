package gg.echelon.harbor.client;

import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.game.EmeraldAnvil;
import gg.echelon.harbor.network.EmeraldAnvilActionPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.enchantment.EnchantmentHelper;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static gg.echelon.harbor.client.HarborUi.t;
import static gg.echelon.harbor.client.HarborUi.tr;

/**
 * ENCLUME EN ÉMERAUDE — écran UTILITAIRE compact, 100 % kit vectoriel
 * (HarborUi/HarborShaders, zéro texture dédiée), teintes émeraude (verts
 * profonds + crème). Quatre onglets : FORGER · AMÉLIORER · RETIRER · RÉPARER.
 *
 * <p>Aucune donnée réseau : l'inventaire client est déjà synchronisé et le
 * registre des enchantements est dynamique, donc l'écran énumère tout LOCALEMENT
 * (mêmes fonctions de coût que le serveur, {@link EmeraldAnvil} — même JVM).
 * Chaque clic envoie un {@link EmeraldAnvilActionPayload}, le serveur revalide
 * tout et renvoie un « refresh » qui reconstruit les lignes.</p>
 *
 * <p>Discipline du kit : layer sombre en fondu ~150 ms, clipping strict de la
 * liste, passes jamais entrelacées (formes+textes → flush → items → flush),
 * caches reconstruits HORS rendu (à l'ouverture, au refresh, au changement
 * d'onglet — jamais par frame).</p>
 */
public class EmeraldAnvilScreen extends Screen {

    private static final int W = 420, H = 262;

    // ── teintes émeraude (fond SOMBRE → textes clairs, cf. note CYAN/folder) ──
    private static final int EMER = 0xFF135C3C;        // corps du dossier
    private static final int EMER_DARK = 0xFF0C4128;   // languettes inactives
    private static final int PALE = 0xCCD6EAD9;        // texte secondaire
    private static final int DIMMED = 0x88BFD9C6;      // texte tertiaire / désactivé
    private static final int EMERALD = 0xFF6BE8A2;     // valeurs / coûts payables
    private static final int TOO_PRICY = 0xFFE08A7E;   // coût au-dessus des moyens

    /** une ligne actionnable, entièrement pré-calculée (rendu zéro allocation). */
    private static final class Row {
        ItemStack icon = ItemStack.EMPTY;
        Text name, sub, btn, costText;
        int cost;
        byte op; int a, b = -1; String ench = "";
        boolean enabled;
    }

    private int tab;                       // 0 forger · 1 améliorer · 2 retirer · 3 réparer
    private final List<Row> rows = new ArrayList<>();
    /** FORGER : slots des livres révélés + sélection courante. */
    private final List<Integer> bookSlots = new ArrayList<>();
    private final List<ItemStack> bookIcons = new ArrayList<>();
    private int selBook;
    private int balance;
    private Text balanceText, emptyText, hintText;

    // ── zones cliquables recalculées par frame : {x, y, x2, y2, index} ──
    private final List<int[]> btnZones = new ArrayList<>();
    private final List<int[]> bookZones = new ArrayList<>();
    private int[] listRect;

    private long openedAt, lastRebuild;
    private boolean opened;
    private float scroll, maxScroll;
    private static final int ROW_H = 26, ROW_STEP = 30;

    /** libellés d'onglets, résolus une fois à la construction (jamais par frame). */
    private final String[] tabs = {
            tr("harbor.ui.eanvil.tab.forge"), tr("harbor.ui.eanvil.tab.upgrade"),
            tr("harbor.ui.eanvil.tab.remove"), tr("harbor.ui.eanvil.tab.repair")};

    public EmeraldAnvilScreen() {
        super(Text.translatable("harbor.ui.eanvil.title"));
    }

    /** le serveur vient d'agir : l'inventaire a changé, on reconstruit. */
    public void refresh() {
        rebuild();
    }

    // ══ CACHES (jamais pendant le rendu) ═════════════════════════════════════

    private void rebuild() {
        lastRebuild = Util.getMeasuringTimeMs();
        rows.clear();
        bookSlots.clear();
        bookIcons.clear();
        if (client == null || client.player == null || client.world == null) return;
        PlayerInventory inv = client.player.getInventory();
        balance = EmeraldAnvil.countEmeralds(inv);
        balanceText = HarborUi.bold(t("◆ " + balance));
        emptyText = t(tr("harbor.ui.eanvil.empty." + tab));
        hintText = null;

        switch (tab) {
            case 0 -> buildForge(inv);
            case 1 -> buildUpgrade(inv);
            case 2 -> buildRemove(inv);
            case 3 -> buildRepair(inv);
        }
    }

    private void buildForge(PlayerInventory inv) {
        for (int i = 0; i < inv.size(); i++) {
            if (EmeraldAnvil.isRevealedBook(inv.getStack(i))) {
                bookSlots.add(i);
                bookIcons.add(inv.getStack(i));
            }
        }
        if (bookSlots.isEmpty()) return;
        selBook = MathHelper.clamp(selBook, 0, bookSlots.size() - 1);
        int bs = bookSlots.get(selBook);
        ItemStack book = inv.getStack(bs);
        RegistryEntry<Enchantment> e = EmeraldAnvil.bookEnchant(book);
        if (e == null) return;
        int lvl = book.get(net.minecraft.component.DataComponentTypes.STORED_ENCHANTMENTS).getLevel(e);
        hintText = t(clipRaw(tr("harbor.ui.eanvil.forge_with",
                Enchantment.getName(e, lvl).getString()), W - 48));
        for (int i = 0; i < inv.size(); i++) {
            ItemStack st = inv.getStack(i);
            if (st.isEmpty() || st.getItem() == HarborBlocks.EMERALD_BOOK) continue;
            if (!e.value().isAcceptableItem(st)) continue;
            if (EnchantmentHelper.getLevel(e, st) > 0) continue;
            Row r = new Row();
            r.icon = st;
            r.name = t(clipRaw(st.getName().getString(), 150));
            r.sub = t(clipRaw(Enchantment.getName(e, lvl).getString(), 150));
            r.op = 1; r.a = bs; r.b = i;
            r.cost = EmeraldAnvil.costApply(lvl);
            finish(r, tr("harbor.ui.eanvil.btn.forge"));
        }
    }

    private void buildUpgrade(PlayerInventory inv) {
        // (a) paires de livres identiques → COMBINER
        Map<String, int[]> pairs = new HashMap<>();   // "id:lvl" → {slot1, slot2}
        for (int i = 0; i < inv.size(); i++) {
            ItemStack st = inv.getStack(i);
            if (!EmeraldAnvil.isRevealedBook(st)) continue;
            RegistryEntry<Enchantment> e = EmeraldAnvil.bookEnchant(st);
            if (e == null) continue;
            int lvl = st.get(net.minecraft.component.DataComponentTypes.STORED_ENCHANTMENTS).getLevel(e);
            if (lvl >= e.value().getMaxLevel()) continue;
            String key = idOf(e) + ":" + lvl;
            int[] p = pairs.computeIfAbsent(key, k -> new int[]{-1, -1});
            if (p[0] < 0) p[0] = i;
            else if (p[1] < 0) {
                p[1] = i;
                Row r = new Row();
                r.icon = st;
                r.name = t(clipRaw(Enchantment.getName(e, lvl).getString() + " ×2", 150));
                r.sub = t(tr("harbor.ui.eanvil.to_level", lvl + 1));
                r.op = 3; r.a = p[0]; r.b = p[1];
                r.cost = EmeraldAnvil.COST_COMBINE;
                finish(r, tr("harbor.ui.eanvil.btn.combine"));
            }
        }
        // (b) équipement portant un enchant émeraude sous son niveau max → +1
        for (int i = 0; i < inv.size(); i++) {
            ItemStack st = inv.getStack(i);
            if (st.isEmpty() || st.getItem() == HarborBlocks.EMERALD_BOOK) continue;
            for (RegistryEntry<Enchantment> e : EnchantmentHelper.getEnchantments(st).getEnchantments()) {
                if (!EmeraldAnvil.isEmerald(e)) continue;
                int lvl = EnchantmentHelper.getLevel(e, st);
                if (lvl >= e.value().getMaxLevel()) continue;
                Row r = new Row();
                r.icon = st;
                r.name = t(clipRaw(st.getName().getString(), 150));
                r.sub = t(clipRaw(Enchantment.getName(e, lvl).getString() + " → " + (lvl + 1), 150));
                r.op = 2; r.a = i; r.ench = idOf(e);
                r.cost = EmeraldAnvil.costUpgrade(lvl + 1);
                finish(r, tr("harbor.ui.eanvil.btn.upgrade"));
            }
        }
    }

    private void buildRemove(PlayerInventory inv) {
        boolean blank = false;
        for (int i = 0; i < inv.size(); i++) {
            if (EmeraldAnvil.isBlankBook(inv.getStack(i))) { blank = true; break; }
        }
        if (!blank) hintText = t(tr("harbor.ui.eanvil.need_blank"));
        for (int i = 0; i < inv.size(); i++) {
            ItemStack st = inv.getStack(i);
            if (st.isEmpty() || st.getItem() == HarborBlocks.EMERALD_BOOK) continue;
            for (RegistryEntry<Enchantment> e : EnchantmentHelper.getEnchantments(st).getEnchantments()) {
                if (!EmeraldAnvil.isEmerald(e)) continue;
                int lvl = EnchantmentHelper.getLevel(e, st);
                Row r = new Row();
                r.icon = st;
                r.name = t(clipRaw(st.getName().getString(), 150));
                r.sub = t(clipRaw(Enchantment.getName(e, lvl).getString(), 150));
                r.op = 4; r.a = i; r.ench = idOf(e);
                r.cost = EmeraldAnvil.COST_REMOVE;
                finish(r, tr("harbor.ui.eanvil.btn.remove"));
                if (!blank) r.enabled = false;
            }
        }
    }

    private void buildRepair(PlayerInventory inv) {
        for (int i = 0; i < inv.size(); i++) {
            ItemStack st = inv.getStack(i);
            if (st.isEmpty() || !st.isDamageable() || !st.isDamaged()) continue;
            Row r = new Row();
            r.icon = st;
            r.name = t(clipRaw(st.getName().getString(), 150));
            r.sub = t(tr("harbor.ui.eanvil.durability",
                    st.getMaxDamage() - st.getDamage(), st.getMaxDamage()));
            r.op = 5; r.a = i;
            r.cost = EmeraldAnvil.costRepair(st.getDamage());
            finish(r, tr("harbor.ui.eanvil.btn.repair"));
        }
    }

    /** complète coût/état/libellé et range la ligne. */
    private void finish(Row r, String btnLabel) {
        r.enabled = r.cost <= balance;
        r.costText = t(r.cost + " ◆");
        r.btn = t(btnLabel);
        rows.add(r);
    }

    private static String idOf(RegistryEntry<Enchantment> e) {
        return e.getKey().map(k -> k.getValue().toString()).orElse("");
    }

    // ══ CYCLE DE VIE ═════════════════════════════════════════════════════════

    @Override
    protected void init() {
        if (openedAt == 0) openedAt = Util.getMeasuringTimeMs();
        if (!opened) {
            opened = true;
            sfx(gg.echelon.harbor.HarborSounds.UI_FOLDER_OPEN, 1.0f);
        }
        rebuild();
    }

    @Override
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        // NO-OP : layer sombre peint en tête de render() (fade-in ~150 ms)
    }

    // ══ RENDU ════════════════════════════════════════════════════════════════

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        long now = Util.getMeasuringTimeMs();
        // filet de sécurité : l'inventaire peut bouger sans action (drop, pickup)
        if (now - lastRebuild > 750) rebuild();

        // layer sombre progressif au-dessus du jeu (~150 ms)
        float fade = MathHelper.clamp((now - openedAt) / 150f, 0f, 1f);
        ctx.fill(0, 0, width, height, ((int) (fade * 0xB4) << 24));

        float open = MathHelper.clamp((now - openedAt) / 260f, 0f, 1f);
        open = 1 - (1 - open) * (1 - open);
        int x = width / 2 - W / 2, y = panelY() + (int) ((1 - open) * 26);

        // DA MÉTAL commune aux écrans de bloc (cf. MachineSkin) : cadre
        // machine_back en structure, languettes métal, plaques d'ombre.
        MachineSkin.folder(ctx, textRenderer, x, y, W, H, tabs, tab, mouseX, mouseY);
        int bodyY = HarborUi.bodyY(y);

        // solde d'émeraudes, pilule en haut à droite du corps
        int badgeW = HarborLayout.badge(ctx, textRenderer, balanceText == null ? t("◆ 0") : balanceText,
                x + W - HarborLayout.PAD, HarborLayout.titleY(bodyY), 18, HarborLayout.GREEN);
        HarborLayout.title(ctx, textRenderer, x + HarborLayout.PAD, HarborLayout.titleY(bodyY),
                tr("harbor.ui.eanvil.headline." + tab),
                W - HarborLayout.PAD * 2 - badgeW - HarborLayout.GAP, HarborUi.CREAM);
        int descY = HarborLayout.contentY(bodyY) - HarborLayout.GAP;
        ctx.drawText(textRenderer, t(tr("harbor.ui.eanvil.desc." + tab)),
                x + HarborLayout.PAD, descY, PALE, false);

        int top = descY + HarborLayout.TEXT_H + HarborLayout.GAP;
        int lx = x + HarborLayout.PAD, lw = W - HarborLayout.PAD * 2;

        btnZones.clear();
        bookZones.clear();

        // ── FORGER : bande de livres sélectionnables au-dessus de la liste ──
        if (tab == 0 && !bookSlots.isEmpty()) {
            int cell = 20, gap = 4;
            // PASSE formes
            for (int i = 0; i < bookIcons.size(); i++) {
                int cx = lx + i * (cell + gap);
                if (cx + cell > lx + lw) break;
                HarborUi.slot(ctx, cx, top, cell);
                if (i == selBook) HarborShaders.outline(ctx, cx, top, cell, cell, 5, 1.4f, EMERALD);
                bookZones.add(new int[]{cx, top, cx + cell, top + cell, i});
            }
            // PASSE items (flush entre passes, jamais entrelacé)
            ctx.draw();
            for (int i = 0; i < bookIcons.size(); i++) {
                int cx = lx + i * (cell + gap);
                if (cx + cell > lx + lw) break;
                ctx.drawItem(bookIcons.get(i), cx + 2, top + 2);
            }
            ctx.draw();
            top += cell + 4;
            if (hintText != null) {
                ctx.drawText(textRenderer, hintText, lx, top, DIMMED, false);
                top += HarborLayout.TEXT_H + 3;
            }
        } else if (hintText != null) {
            ctx.drawText(textRenderer, hintText, lx, top, TOO_PRICY, false);
            top += HarborLayout.TEXT_H + 3;
        }

        int listBot = y + H - 12;
        int viewH = Math.max(0, listBot - top);
        listRect = new int[]{lx, top, lw, viewH};

        if (rows.isEmpty()) {
            HarborLayout.label(ctx, textRenderer, emptyText == null ? t("") : emptyText,
                    lx, top, lw, viewH, DIMMED);
            super.render(ctx, mouseX, mouseY, delta);
            MachineSkin.wordmark(ctx, x, y, W);   // EN DERNIER (règle projet)
            return;
        }

        int total = rows.size() * ROW_STEP - (ROW_STEP - ROW_H);
        maxScroll = Math.max(0, total - viewH);
        scroll = MathHelper.clamp(scroll, 0, maxScroll);
        boolean bar = maxScroll > 0;
        int rowW = lw - (bar ? 8 : 0);

        // ══ CLIPPING STRICT de la liste ══
        ctx.enableScissor(lx, top, lx + lw, top + viewH);
        int first = MathHelper.clamp((int) (scroll / ROW_STEP), 0, rows.size() - 1);
        int last = MathHelper.clamp((int) ((scroll + viewH) / ROW_STEP), 0, rows.size() - 1);

        // ── PASSE 1 : formes + textes ──
        for (int i = first; i <= last; i++) {
            Row r = rows.get(i);
            int ry = top - (int) scroll + i * ROW_STEP;
            HarborLayout.rowBg(ctx, lx, ry, rowW, ROW_H, false,
                    HarborLayout.hit(mouseX, mouseY, lx, ry, rowW, ROW_H));

            int bw = 84, bh = 18, bx = lx + rowW - bw - HarborLayout.GAP, by = ry + (ROW_H - bh) / 2;
            boolean bhov = r.enabled && HarborLayout.hit(mouseX, mouseY, bx, by, bw, bh);
            HarborLayout.button(ctx, textRenderer, bx, by, bw, bh,
                    r.btn.getString(), bhov, r.enabled, HarborLayout.GREEN);
            btnZones.add(new int[]{bx, by, bx + bw, by + bh, r.enabled ? i : -1});

            // coût, aligné à droite du texte (juste avant le bouton)
            int cw = textRenderer.getWidth(r.costText);
            int costX = bx - HarborLayout.GAP - cw;
            ctx.drawText(textRenderer, r.costText, costX, ry + (ROW_H - 8) / 2,
                    r.enabled ? EMERALD : TOO_PRICY, false);

            int nameX = lx + 28;
            ctx.drawText(textRenderer, r.name, nameX, ry + 4, HarborUi.CREAM, false);
            if (r.sub != null) ctx.drawText(textRenderer, r.sub, nameX, ry + 14, PALE, false);
        }
        // ── PASSE 2 : items (flush obligatoire de part et d'autre) ──
        ctx.draw();
        for (int i = first; i <= last; i++) {
            Row r = rows.get(i);
            if (r.icon.isEmpty()) continue;
            int ry = top - (int) scroll + i * ROW_STEP;
            ctx.drawItem(r.icon, lx + HarborLayout.GAP, ry + (ROW_H - 16) / 2);
        }
        ctx.draw();
        ctx.disableScissor();

        if (bar) {
            HarborLayout.scrollbar(ctx, lx + lw - 4, top, viewH, total, viewH, (int) scroll);
        }

        super.render(ctx, mouseX, mouseY, delta);
        MachineSkin.wordmark(ctx, x, y, W);   // EN DERNIER (règle projet)
    }

    /** haut du dossier : décalé du demi-débord réservé au mot-symbole Harbor.
     *  UNIQUE source de vérité — le hit-test des onglets s'y réfère aussi. */
    private int panelY() {
        int over = MachineSkin.wordOverhang(W);
        return Math.max(over + 2, height / 2 - H / 2 + over / 2);
    }

    // ══ ENTRÉES ══════════════════════════════════════════════════════════════

    @Override
    public boolean mouseScrolled(double mx, double my, double h, double v) {
        if (listRect != null && HarborLayout.hit(mx, my, listRect[0], listRect[1], listRect[2], listRect[3])) {
            scroll = MathHelper.clamp(scroll - (float) v * ROW_STEP * 0.7f, 0, maxScroll);
            return true;
        }
        return super.mouseScrolled(mx, my, h, v);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        // onglets du dossier
        int x = width / 2 - W / 2, y = panelY();
        int hovered = folderTabAt(mx, my, x, y);
        if (hovered >= 0 && hovered != tab) {
            tab = hovered;
            scroll = 0;
            sfx(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, 1.0f);
            rebuild();
            return true;
        }
        for (int[] z : bookZones) {
            if (in(z, mx, my)) {
                if (selBook != z[4]) {
                    selBook = z[4];
                    sfx(gg.echelon.harbor.HarborSounds.UI_SELECT, 1.2f);
                    rebuild();
                }
                return true;
            }
        }
        for (int[] z : btnZones) {
            if (in(z, mx, my)) {
                if (z[4] < 0) { sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 0.7f); return true; }
                Row r = rows.get(z[4]);
                sfx(gg.echelon.harbor.HarborSounds.UI_REWARD, 1.1f);
                ClientPlayNetworking.send(new EmeraldAnvilActionPayload(r.op, r.a, r.b, r.ench));
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    /** hit-test des languettes, MÊME géométrie que {@link HarborUi#folder}. */
    private int folderTabAt(double mx, double my, int x, int y) {
        if (my < y || my > HarborUi.bodyY(y)) return -1;
        int tx = x + 14;
        for (int i = 0; i < tabs.length; i++) {
            int tw = 26 + textRenderer.getWidth(t(tabs[i]));
            if (mx >= tx && mx <= tx + tw) return i;
            tx += tw + 6;
        }
        return -1;
    }

    private static boolean in(int[] z, double mx, double my) {
        return z != null && mx >= z[0] && mx <= z[2] && my >= z[1] && my <= z[3];
    }

    /** tronque une String à {@code maxW} px avec « … » (fonte smooth). */
    private String clipRaw(String s, int maxW) {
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
