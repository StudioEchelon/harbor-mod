package gg.echelon.harbor.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.item.ItemStack;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Style;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.List;

/**
 * Tooltip d'item Harbor : icône de l'item dans le panneau, titre centré en
 * Zalando, rareté, stats en symboles (⚔ dégâts, ⚡ vitesse, ⛨ armure,
 * ✦ robustesse), lore, barre de durabilité. Panneau navy + liseré océan.
 */
public final class HarborTooltip {

    private static final Identifier SMOOTH = Identifier.of("harbor", "smooth");
    private static final Style FONT = Style.EMPTY.withFont(SMOOTH);
    // ── DA « carte » des nouveaux écrans (staff/shop/jobs) : panneau crème,
    // liseré brun, encres chaudes — fini le navy/vert de la première époque.
    private static final int CARD = 0xF8F2E3C8;      // corps crème
    private static final int RIM = 0xFF3D2317;       // liseré brun foncé
    private static final int SEP = 0x593D2317;       // filet de séparation
    private static final int INK = 0xFF3D2A1C;       // encre principale (titre, stats)
    private static final int INK_SOFT = 0xFF6B5B48;  // encre secondaire (lore)
    private static final int INK_FAINT = 0xFF8A7A62; // encre tertiaire (compteurs)
    /** hauteur réservée à un liseré de séparation de section. */
    private static final int SEP_H = 6;

    private record Stat(Text txt, int color) {}

    /**
     * Tout ce qui ne dépend QUE de l'item : lignes vanilla, stats, rareté, infos
     * Harbor, et les mesures de largeur/hauteur qui en découlent.
     */
    private record Model(Text title, int titleW, List<OrderedText> lines, List<Stat> stats, int statsW,
                         Text rarity, int rColor, boolean dura, List<HarborTooltipInfo.Line> info,
                         int ficheH, boolean showPreview, int previewH, int w, int h) {}

    // PERF : ce tooltip est reconstruit à CHAQUE frame de survol — Screen
    // .getTooltipFromItem() reconstruit tout le tooltip vanilla (traductions,
    // enchantements, lore, allocations de listes), puis on remesure chaque ligne
    // au TextRenderer. Or rien de tout ça ne change tant que la souris reste sur
    // le même item. Cache à une entrée : survoler un item le calcule une fois au
    // lieu de 60 fois par seconde.
    private static ItemStack cacheKey;
    private static Model cacheVal;

    private HarborTooltip() {}

    public static void render(DrawContext ctx, int mouseX, int mouseY, ItemStack stack) {
        MinecraftClient client = MinecraftClient.getInstance();
        TextRenderer tr = client.textRenderer;

        Model m0 = (cacheVal != null && cacheKey != null
                && ItemStack.areItemsAndComponentsEqual(cacheKey, stack))
                ? cacheVal
                : (cacheVal = build(client, tr, stack));
        if (m0 == cacheVal) cacheKey = stack.copy();

        Text title = m0.title();
        int titleW = m0.titleW();
        List<OrderedText> lines = m0.lines();
        List<Stat> stats = m0.stats();
        int statsW = m0.statsW();
        Text rarity = m0.rarity();
        int rColor = m0.rColor();
        boolean dura = m0.dura();
        List<HarborTooltipInfo.Line> info = m0.info();
        int ficheH = m0.ficheH();
        boolean showPreview = m0.showPreview();
        int previewH = m0.previewH();
        int w = m0.w();
        int h = m0.h();

        // ces deux-là restent recalculés : simples lookups, et l'anim doit vivre
        var fiche = gg.echelon.harbor.client.tooltip.TooltipActions.get(stack.getItem());
        var previewAnim = showPreview
                ? gg.echelon.harbor.client.tooltip.TooltipPreview3D.animFor(stack) : null;

        renderModel(ctx, mouseX, mouseY, stack, tr, title, titleW, lines, stats, statsW,
                rarity, rColor, dura, info, fiche, ficheH, showPreview, previewAnim, previewH, w, h);
    }

    /** partie coûteuse et purement fonction de l'item : mise en cache par {@link #render}. */
    private static Model build(MinecraftClient client, TextRenderer tr, ItemStack stack) {
        // lignes vanilla SANS le bloc d'attributs (on les affiche nous-mêmes en symboles)
        ItemStack disp = stack.copy();
        var am = stack.get(DataComponentTypes.ATTRIBUTE_MODIFIERS);
        if (am != null) disp.set(DataComponentTypes.ATTRIBUTE_MODIFIERS, am.withShowInTooltip(false));
        List<Text> raw = Screen.getTooltipFromItem(client, disp);
        Text title = restyle(raw.isEmpty() ? stack.getName() : raw.get(0));
        List<OrderedText> lines = new ArrayList<>();
        for (int i = 1; i < raw.size(); i++) lines.add(restyle(raw.get(i)).asOrderedText());

        // stats depuis les composants
        double dmg = 0, spd = 0, armor = 0, tough = 0;
        if (am != null) {
            for (var e : am.modifiers()) {
                double v = e.modifier().value();
                if (e.attribute() == EntityAttributes.GENERIC_ATTACK_DAMAGE) dmg += v;
                else if (e.attribute() == EntityAttributes.GENERIC_ATTACK_SPEED) spd += v;
                else if (e.attribute() == EntityAttributes.GENERIC_ARMOR) armor += v;
                else if (e.attribute() == EntityAttributes.GENERIC_ARMOR_TOUGHNESS) tough += v;
            }
        }
        List<Stat> stats = new ArrayList<>();
        if (dmg != 0) stats.add(new Stat(st("⚔ " + fmt(1 + dmg)), 0x3D2A1C));
        if (spd != 0) stats.add(new Stat(st("⚡ " + fmt(4 + spd)), 0x3D2A1C));
        if (armor != 0) stats.add(new Stat(st("⛨ " + fmt(armor)), 0x3D2A1C));
        if (tough != 0) stats.add(new Stat(st("✦ " + fmt(tough)), 0x3D2A1C));

        // rareté
        String rLabel;
        int rColor;
        switch (stack.getRarity()) {
            case EPIC -> { rLabel = "ÉPIQUE"; rColor = 0x8A4EC0; }
            case RARE -> { rLabel = "RARE"; rColor = 0x2E6BA8; }
            case UNCOMMON -> { rLabel = "PEU COMMUN"; rColor = 0x3E8A55; }
            default -> { rLabel = "COMMUN"; rColor = 0x8A7A62; }
        }
        Text rarity = st(rLabel);

        boolean dura = stack.isDamageable() && stack.getDamage() > 0;

        // ── lignes d'info Harbor (cachées par stack, cf. HarborTooltipInfo)
        List<HarborTooltipInfo.Line> info = HarborTooltipInfo.get(stack);

        // ── fiche d'action visuelle (séquence souris/touches/flèches animées)
        var fiche = gg.echelon.harbor.client.tooltip.TooltipActions.get(stack.getItem());
        int ficheH = fiche == null ? 0
                : gg.echelon.harbor.client.tooltip.ActionTooltipComponent.height(fiche) + 5;

        // ── vitrine 3D : tout item/bloc du namespace harbor la reçoit
        boolean showPreview = gg.echelon.harbor.client.tooltip.TooltipPreview3D.eligible(stack);
        int previewH = showPreview
                ? gg.echelon.harbor.client.tooltip.TooltipPreview3D.SIZE + 7 : 0;

        // ── mesures
        int titleW = tr.getWidth(title);
        int statsW = 0;
        for (Stat s : stats) statsW += tr.getWidth(s.txt) + 12;
        if (statsW > 0) statsW -= 12;
        int w = Math.max(Math.max(titleW + 26, statsW), Math.max(tr.getWidth(rarity), 84));
        for (OrderedText l : lines) w = Math.max(w, tr.getWidth(l));
        int infoH = 0;
        for (HarborTooltipInfo.Line l : info) {
            if (l.text() == null) { infoH += SEP_H; continue; }
            infoH += 11;
            w = Math.max(w, tr.getWidth(l.text()));
        }
        if (fiche != null) {
            w = Math.max(w, gg.echelon.harbor.client.tooltip.ActionTooltipComponent.width(tr, fiche));
        }
        if (showPreview) {
            w = Math.max(w, gg.echelon.harbor.client.tooltip.TooltipPreview3D.SIZE + 8);
        }
        w += 20;

        int h = 6 + 26 + 3 + (stats.isEmpty() ? 0 : 14) + lines.size() * 11
                + (lines.isEmpty() ? 0 : 3) + infoH + previewH + ficheH + (dura ? 13 : 0) + 6;

        return new Model(title, titleW, lines, stats, statsW, rarity, rColor, dura, info,
                ficheH, showPreview, previewH, w, h);
    }

    /** partie purement graphique : dépend de la souris, donc refaite chaque frame. */
    private static void renderModel(DrawContext ctx, int mouseX, int mouseY, ItemStack stack,
                                    TextRenderer tr, Text title, int titleW, List<OrderedText> lines,
                                    List<Stat> stats, int statsW, Text rarity, int rColor, boolean dura,
                                    List<HarborTooltipInfo.Line> info,
                                    gg.echelon.harbor.client.tooltip.TooltipActions.Fiche fiche, int ficheH,
                                    boolean showPreview,
                                    gg.echelon.harbor.client.tooltip.TooltipPreview3D.Anim previewAnim,
                                    int previewH, int w, int h) {
        // ── position (clamp écran)
        int sw = ctx.getScaledWindowWidth(), sh = ctx.getScaledWindowHeight();
        int x = mouseX + 14;
        if (x + w > sw - 4) x = Math.max(4, mouseX - w - 14);
        int y = MathHelper.clamp(mouseY - 14, 4, Math.max(4, sh - h - 4));

        var m = ctx.getMatrices();
        m.push();
        m.translate(0, 0, 400);

        panel(ctx, x, y, w, h);

        // ── header : icône + titre centré + rareté centrée
        ctx.drawItem(stack, x + 7, y + 9);
        int cx = x + 13 + (w - 13) / 2;   // centré dans la zone à droite de l'icône
        ctx.drawText(tr, title, cx - titleW / 2, y + 7, INK, false);
        ctx.drawText(tr, rarity, cx - tr.getWidth(rarity) / 2, y + 19, 0xFF000000 | rColor, false);

        // ── filet de séparation brun (une seule teinte : sobre, comme les cartes)
        int sy = y + 32;
        ctx.fill(x + 10, sy, x + w - 10, sy + 1, SEP);

        int cy = sy + 5;

        // ── stats en symboles, centrées
        if (!stats.isEmpty()) {
            int sx = x + w / 2 - statsW / 2;
            for (Stat s : stats) {
                ctx.drawText(tr, s.txt, sx, cy, 0xFF000000 | s.color, false);
                sx += tr.getWidth(s.txt) + 12;
            }
            cy += 14;
        }

        // ── lore / enchantements
        for (OrderedText l : lines) {
            ctx.drawText(tr, l, x + 10, cy, INK_SOFT, false);
            cy += 11;
        }
        if (!lines.isEmpty()) cy += 3;

        // ── infos Harbor : sections séparées par le même filet brun
        for (HarborTooltipInfo.Line l : info) {
            if (l.text() == null) {
                int ly = cy + 2;
                ctx.fill(x + 10, ly, x + w - 10, ly + 1, SEP);
                cy += SEP_H;
            } else {
                ctx.drawText(tr, l.text(), x + 10, cy, l.argb(), false);
                cy += 11;
            }
        }

        // ── vitrine 3D : le bloc/item réel « comme posé », en rotation lente
        if (showPreview) {
            int px = x + (w - gg.echelon.harbor.client.tooltip.TooltipPreview3D.SIZE) / 2;
            gg.echelon.harbor.client.tooltip.TooltipPreview3D.render(ctx, px, cy + 1, stack, previewAnim);
            cy += previewH;
        }

        // ── fiche d'action : le tooltip MONTRE le geste à faire
        if (fiche != null) {
            cy += 2;
            gg.echelon.harbor.client.tooltip.ActionTooltipComponent.render(
                    ctx, tr, x + 10, cy, w - 20, fiche);
            cy += ficheH - 2;
        }

        // ── durabilité
        if (dura) {
            int max = stack.getMaxDamage(), left = max - stack.getDamage();
            float pct = left / (float) max;
            int bx0 = x + 10, bx1 = x + w - 10;
            ctx.fill(bx0, cy + 3, bx1, cy + 6, 0x2E3D2317);
            int col = pct > 0.5f ? 0x3E8A55 : pct > 0.25f ? 0xC08A3E : 0xB2483A;
            ctx.fill(bx0, cy + 3, bx0 + (int) ((bx1 - bx0) * pct), cy + 6, 0xFF000000 | col);
            Text dtx = st(left + "/" + max);
            ctx.drawText(tr, dtx, bx1 - tr.getWidth(dtx), cy - 6, INK_FAINT, false);
        }

        m.pop();
    }

    // ── panneau « carte » : crème arrondi + liseré brun franc, comme les
    // écrans PNG de la direction (staff/shop/jobs). Sobre : une ombre, un
    // corps, un trait — pas de reflet ni de dégradé.
    private static void panel(DrawContext ctx, int x0, int y0, int w, int h) {
        HarborShaders.rrect(ctx, x0 - 1, y0 + 2, w + 2, h + 1, 9, 0x552A1810, 3f, 0);   // ombre douce
        HarborShaders.rrect(ctx, x0 - 1, y0 - 1, w + 2, h + 2, 9, CARD);
        HarborShaders.outline(ctx, x0 - 1, y0 - 1, w + 2, h + 2, 9, 1.6f, RIM);
    }

    private static Text restyle(Text t) {
        return t.copy().styled(s -> s.withFont(SMOOTH));
    }

    private static Text st(String s) { return Text.literal(s).setStyle(FONT); }

    private static String fmt(double v) {
        String s = String.format("%.1f", v);
        return s.endsWith(".0") || s.endsWith(",0") ? s.substring(0, s.length() - 2) : s;
    }
}
