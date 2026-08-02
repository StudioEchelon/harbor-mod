package gg.echelon.harbor.client;

import gg.echelon.harbor.screen.HarborMachineScreenHandler;
import gg.echelon.harbor.screen.MachineKind;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.recipe.RecipeType;
import net.minecraft.recipe.input.SingleStackRecipeInput;
import net.minecraft.registry.Registries;
import net.minecraft.screen.slot.Slot;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;

import java.util.ArrayList;
import java.util.List;

/**
 * ÉCRAN GÉNÉRIQUE DES MACHINES HARBOR — habillage sur les assets de la
 * direction ({@code textures/gui/machine/}), format PAYSAGE.
 *
 * <p><b>Assets et mesures</b> (relevées au pixel sur les PNG 2950×1960) :
 * <ul>
 *   <li>{@code machine_back.png} — cadre, encre utile x 244→2706, y 235→1724
 *       (2463×1490). Bordure brune {@code #4A2E1B} sur 20 px, biseau clair
 *       {@code #CFCFCF} sur 35 px en haut/gauche, aplat {@code #A1A1A1},
 *       biseau sombre {@code #8F8F8F} (~39 px) en bas/droite, liseré de
 *       raccord {@code #645346}. Rayon de coin ≈ 74 px. Blité en
 *       <b>9-tranches</b> (coins jamais déformés) : toutes les zones du cadre
 *       sont des aplats, donc l'étirement des bandes est invisible — et c'est
 *       la seule façon de servir 13 machines de tailles différentes avec UN
 *       seul PNG sans jamais écraser les coins.</li>
 *   <li>{@code machine_shadow.png} — plaque d'ombre x 349→2599, y 409→1550
 *       (2251×1142), encre {@code #1E1E1E} à α 0x8F. Socle sous chaque
 *       sous-panneau (même usage que {@code TEX_SHADOW} du menu échap).</li>
 *   <li>{@code machine_word.png} — mot-symbole « MACHINE », encre utile
 *       x 549→2425, y 429→1145 (1877×717). Contour {@code #292526}, métal
 *       {@code #838282}, lumière {@code #B0B4B8}. <b>Re-blité EN DERNIER</b>,
 *       après tout le contenu (règle projet).</li>
 * </ul>
 *
 * <p><b>Les quatre zones</b>, composées sur des plaques {@code machine_shadow}
 * et des rectangles arrondis à LA palette du cadre :
 * <ol>
 *   <li><b>Bandeau d'identité</b> — nom de la machine + une phrase d'état
 *       (« En marche depuis 3 s », « En veilleuse — ajoute du carburant »,
 *       « Sortie pleine »). C'est ce qui manquait : les machines étaient
 *       muettes.</li>
 *   <li><b>Flux horizontal</b> — entrées → <b>flèche de progression</b> →
 *       sorties. La barre EST la flèche (grammaire du four vanilla).</li>
 *   <li><b>Carburant</b> — jauge VERTICALE ambrée collée à son slot, qui
 *       pulse en rouge à vide.</li>
 *   <li><b>Zone libre</b> — encart d'aide + diagnostic de blocage pour les
 *       machines à flux ; grille de butin (+ bouton de zone) pour la grue, le
 *       filet et le collecteur. Jamais un trou.</li>
 * </ol>
 *
 * <p>Rendu 1.21.1 : {@code super.render()} rappelle {@code renderBackground} en
 * fin de frame et repeindrait par-dessus (piège connu du projet) →
 * {@code renderBackground} est un NO-OP, tout le fond est peint en tête de
 * {@code render()}.
 *
 * <p>Perf : ZÉRO allocation par frame — tous les {@link Text}, les lignes
 * d'aide déjà découpées et l'aperçu fantôme du résultat sont en cache et ne
 * sont reconstruits qu'au changement de valeur.
 */
public class HarborMachineScreen extends HandledScreen<HarborMachineScreenHandler> {

    // ══ ASSETS (mesures au pixel, cf. javadoc de classe) — package : réutilisés
    // par HarborUtilityScreen (mêmes PNG de la direction, même 9-tranches). ═══
    static final Identifier TEX_BACK =
            Identifier.of("harbor", "textures/gui/machine/machine_back.png");
    static final Identifier TEX_SHADOW =
            Identifier.of("harbor", "textures/gui/machine/machine_shadow.png");
    static final Identifier TEX_WORD =
            Identifier.of("harbor", "textures/gui/machine/machine_word.png");

    static final int TEX_W = 2950, TEX_H = 1960;

    // ── CADRE CODÉ (remplace machine_back.png / machine_word.png) ──────────
    // Teintes reprises du panneau d'origine pour ne pas dériver de la DA :
    // corps vert-pierre, liseré menthe sourd, ombre portée dure.
    private static final float PANEL_R      = HarborLayout.PANEL_R;
    private static final int   PANEL_BODY   = HarborLayout.PANEL_BODY;
    private static final int   PANEL_EDGE   = HarborLayout.PANEL_EDGE;
    private static final int   PANEL_SHADOW = HarborLayout.PANEL_SHADOW;
    private static final int   TITLE_INK    = HarborLayout.PANEL_INK;
    /** encre utile du cadre. */
    static final int BACK_U = 244, BACK_V = 235, BACK_RW = 2463, BACK_RH = 1490;
    /** encre utile de la plaque d'ombre. */
    static final int SHAD_U = 349, SHAD_V = 409, SHAD_RW = 2251, SHAD_RH = 1142;
    /** encre utile du mot-symbole. */
    static final int WORD_U = 549, WORD_V = 429, WORD_RW = 1877, WORD_RH = 717;

    /** 9-tranches du cadre : 120 px source → 12 unités GUI (échelle 0,10, donc
     *  bordure 2 u, biseau 3,5 u, rayon de coin 7,4 u). */
    static final int BACK_SLICE = 120, BACK_CORNER = 12;
    /** 9-tranches de la plaque d'ombre (bord doux ≈ 25 px). */
    static final int SHAD_SLICE = 90, SHAD_CORNER = 9;

    // ══ PALETTE DU PATRON — relevée sur machine_back.png ══════════════════
    /** bordure brun foncé du cadre (20 px dans le PNG). */
    public static final int BORDER = 0xFF4A2E1B;
    /** biseau clair haut/gauche (35 px). */
    public static final int BEVEL_HI = 0xFFCFCFCF;
    /** aplat métal de la face. C'est CETTE couleur qu'un bouton doit porter. */
    public static final int FACE = 0xFFA1A1A1;
    /** biseau sombre bas/droite. */
    public static final int BEVEL_LO = 0xFF8F8F8F;
    /** liseré de raccord métal → bois relevé au bord du cadre. */
    public static final int SEAM = 0xFF645346;
    /** encre du mot-symbole (contour) — sert de teinte de texte secondaire. */
    public static final int WORD_INK = 0xFF292526;

    // Déclinaisons OBTENUES PAR MÉLANGE de la face vers la bordure : elles
    // restent donc strictement dans la palette fournie (aucune teinte inventée).
    /** plaque de sous-panneau : mix(FACE, BORDER, 0.30). */
    static final int PLATE = 0xFF877E79;
    /** logement creusé (case de slot) : mix(FACE, BORDER, 0.55). */
    static final int WELL = 0xFF716257;
    /** fond de piste (flèche, jauge) : mix(FACE, BORDER, 0.75). */
    static final int DEEP = 0xFF604B3C;

    // Accents : tokens du kit (jamais d'hex libre) — le structurel vient du
    // patron, l'information vient de la charte.
    private static final int OK = HarborUi.TEAL;        // flux qui avance
    private static final int AMBER = HarborUi.YELLOW;   // carburant
    private static final int ALERT = HarborUi.RED;      // blocage
    private static final int CREAM = HarborUi.CREAM;
    private static final int CREAM_DIM = 0xC0F2E9DA;
    private static final int CREAM_FAINT = 0x8CF2E9DA;

    private static final int VEIL = 0x901A1512;         // voile sur le monde
    private static final int RING_OK = 0xAA2AA88C;
    private static final int RING_BAD = 0xAAD64538;
    private static final int RING_OUT = 0x66F2B33D;

    // ══ ÉTAT LISIBLE DE LA MACHINE ════════════════════════════════════════
    private static final int ST_RUNNING = 0, ST_NO_FUEL = 1, ST_IDLE = 2,
            ST_FULL = 3, ST_READY = 4;

    // ══ CACHES (zéro allocation par frame) ════════════════════════════════
    private final List<ItemStack> hints = new ArrayList<>();
    /** fantômes du slot CARBURANT (planches / charbon, ou poudre de blaze). */
    private final List<ItemStack> fuelHints = new ArrayList<>();
    private Text nameLabel = Text.empty();
    private List<OrderedText> helpLines = List.of();

    /** phrase d'état + diagnostic de blocage : reconstruits au changement. */
    private int cState = -1, cPct = -1, cSecs = -1;
    private Text stateLine = Text.empty();
    private Text blockLine = Text.empty();

    /** aperçu fantôme du RÉSULTAT : recalculé quand l'entrée change d'item. */
    private net.minecraft.item.Item ghostSrc = null;
    private boolean ghostReady;
    private ItemStack ghostOut = ItemStack.EMPTY;

    // ── GRUE : textes mis en CACHE ───────────────────────────────────────
    private int cSeen = -1, cEta = -1, cFuel = -1;
    private boolean cZone, cFull, cCraneReady;
    private Text zoneLabel = Text.empty();
    private Text driftsLabel = Text.empty();
    private Text stateLabel = Text.empty();
    private Text etaLabel = Text.empty();

    public HarborMachineScreen(HarborMachineScreenHandler handler, PlayerInventory inventory, Text title) {
        super(handler, inventory, title);
        this.backgroundWidth = handler.bgWidth();
        this.backgroundHeight = handler.bgHeight();
        this.titleX = HarborMachineScreenHandler.INSET;
        this.titleY = HarborMachineScreenHandler.INSET;
    }

    @Override
    protected void init() {
        super.init();
        // RÉSERVATION DU DÉBORD : super.init() a centré le cadre seul, ce qui
        // ferait sortir le graffiti par le haut de la fenêtre. On centre le
        // bloc (débord + cadre), puis on garantit que le débord tient. Même
        // formule que HarborPauseScreen.py().
        // Titre retiré → plus rien ne déborde par le haut : le cadre se centre
        // normalement et l'écran paraît d'autant moins massif.
        int over = 0;
        this.y = Math.max(2, (this.height - this.backgroundHeight) / 2);
        // fenêtre trop courte : on privilégie le BAS (l'inventaire du joueur
        // doit rester cliquable) ; le graffiti, lui, sera réduit au blit.
        if (this.y + this.backgroundHeight > this.height) {
            this.y = Math.max(0, this.height - this.backgroundHeight);
        }

        MachineKind kind = handler.kind;
        nameLabel = HarborUi.bold(this.title.copy().setStyle(HarborUi.FONT));
        // découpage de l'aide fait UNE fois : wrapLines alloue, interdit par frame
        helpLines = textRenderer.wrapLines(
                Text.translatable(kind.helpKey()).setStyle(HarborUi.FONT),
                handler.helpW() - 12);
        if (hints.isEmpty()) {
            for (String id : kind.hints()) {
                var item = Registries.ITEM.get(Identifier.of(id));
                if (item != Items.AIR) hints.add(new ItemStack(item));
            }
            if (kind == MachineKind.ALEMBIC) {
                fuelHints.add(new ItemStack(Items.BLAZE_POWDER));
            } else if (kind.fuelSlot() >= 0) {
                fuelHints.add(new ItemStack(Items.OAK_PLANKS));
                fuelHints.add(new ItemStack(Items.COAL));
            }
        }
    }

    // ══ CYCLE DE RENDU ════════════════════════════════════════════════════

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        refreshState();
        refreshGhost();
        if (handler.kind == MachineKind.CRANE) refreshCrane();

        paintBackdrop(ctx, mouseX, mouseY);   // AVANT super : renderBackground neutralisé
        ctx.draw();                            // fin de la passe FORMES / TEXTURES

        super.render(ctx, mouseX, mouseY, delta);   // items + drawForeground (texte)

        // MOT-SYMBOLE EN DERNIER, après TOUT le contenu (règle projet : sinon il
        // passe derrière — bug vécu sur raft, kits, donjons).
        // Titre RETIRÉ (décision patron, 02/08) : le nom de la machine
        // au-dessus du cadre alourdissait pour rien — le joueur sait quel bloc
        // il vient d'ouvrir. Le panneau gagne aussi la hauteur du débord.
        // paintWordmark(ctx);

        this.drawMouseoverTooltip(ctx, mouseX, mouseY);
    }

    /** NO-OP — cf. commentaire de classe. */
    @Override
    public void renderBackground(DrawContext ctx, int mouseX, int mouseY, float delta) {}

    @Override
    protected void drawBackground(DrawContext ctx, float delta, int mouseX, int mouseY) {}

    // ══ PASSE 1 — FORMES ET TEXTURES ══════════════════════════════════════

    private void paintBackdrop(DrawContext ctx, int mouseX, int mouseY) {
        HarborShaders.rrect(ctx, -8, -8, this.width + 16, this.height + 16, 0, VEIL, 0, 0, 0.05f);

        // CADRE CODÉ (plus aucun PNG) : ombre portée dure, corps, liseré.
        // Le rendu reste vectoriel via HarborShaders — c'est l'IMAGE de fond
        // qui disparaît, pas le moteur.
        HarborLayout.panel(ctx, x, y, backgroundWidth, backgroundHeight);

        paintIdentityBand(ctx);
        if (handler.flowMode()) paintFlow(ctx);
        else paintFreeStrip(ctx, mouseX, mouseY);
        paintFuel(ctx);
        paintFreeZone(ctx, mouseX, mouseY);
        paintSlots(ctx);
    }

    /** ZONE 1 — bandeau d'identité : plaque d'ombre + panneau, pleine largeur. */
    private void paintIdentityBand(DrawContext ctx) {
        int bx = x + handler.contentX(), by = y + handler.bandY();
        int bw = handler.contentW(), bh = HarborMachineScreenHandler.BAND_H;
        shadowPlate(ctx, bx - 3, by - 1, bw + 6, bh + 7);
        plate(ctx, bx, by, bw, bh, 5f, PLATE);
    }

    /** ZONE 2 — flux : la piste de la flèche (les cases de slots viennent après). */
    private void paintFlow(DrawContext ctx) {
        int fx = x + handler.flowX(), fy = y + handler.bodyY();
        int fw = handler.flowW(), fh = handler.bodyH();
        shadowPlate(ctx, fx - 3, fy - 1, fw + 6, fh + 7);
        plate(ctx, fx - 2, fy - 2, fw + 4, fh + 4, 5f, PLATE);

        arrow(ctx, x + handler.arrowX(), y + handler.arrowY() + 3,
                HarborMachineScreenHandler.ARROW_W, 12f, handler.progressRatio());
    }

    /** Machines SANS entrée : la flèche occupe le bandeau haut du corps, et la
     *  grue y pose son bouton de zone. */
    private void paintFreeStrip(DrawContext ctx, int mouseX, int mouseY) {
        int sx = x + handler.stripX(), sy = y + handler.stripY();
        int sw = handler.stripW(), sh = HarborMachineScreenHandler.BTN_H;
        plate(ctx, sx, sy, sw, sh, 4f, PLATE);
        arrow(ctx, sx + 4, sy + 2, sw - 8, sh - 4, handler.progressRatio());

        if (handler.kind == MachineKind.CRANE) {
            int zx = x + handler.zoneButtonX(), zy = y + handler.zoneButtonY();
            int zw = HarborMachineScreenHandler.BTN_W, zh = HarborMachineScreenHandler.BTN_H;
            boolean on = handler.craneZone();
            boolean hover = HarborLayout.hit(mouseX, mouseY, zx, zy, zw, zh);
            // BOUTON EXACTEMENT DANS LA PALETTE DU CADRE : face #A1A1A1, biseau
            // clair #CFCFCF, ombre #8F8F8F, liseré #4A2E1B.
            metalKey(ctx, zx, zy, zw, zh, hover);
            // témoin rond : l'état se lit avant même de lire le texte
            float r = 3.5f, cx = zx + 9f, cy = zy + zh / 2f;
            HarborShaders.rrect(ctx, cx - r, cy - r, r * 2, r * 2, r, on ? OK : DEEP);
        }
    }

    /** ZONE 3 — carburant : jauge VERTICALE collée à son slot, rouge pulsée à sec. */
    private void paintFuel(DrawContext ctx) {
        if (!handler.hasFuelGauge()) return;
        float gx = x + handler.gaugeX(), gy = y + handler.gaugeY();
        float gw = handler.gaugeW(), gh = handler.gaugeH();
        HarborShaders.rrect(ctx, gx - 1, gy - 1, gw + 2, gh + 2, 3f, BORDER);
        HarborShaders.rrect(ctx, gx, gy, gw, gh, 2f, DEEP);
        float f = handler.fuelRatio();
        if (f > 0f && gw > gh) {
            // jauge HORIZONTALE (machines à charges) : remplissage gauche → droite
            float fw = Math.max(2f, gw * f);
            HarborShaders.rrect(ctx, gx, gy, fw, gh, 2f, AMBER, 0, 0, 0.06f);
            HarborShaders.rrect(ctx, gx + 1, gy + 1, fw - 2, 1.5f, 0.75f, 0x55FFFFFF);
        } else if (f > 0f) {
            float fh = Math.max(2f, gh * f);
            HarborShaders.rrect(ctx, gx, gy + gh - fh, gw, fh, 2f, AMBER, 0, 0, 0.06f);
            // reflet chaud sur le bord gauche de la colonne
            HarborShaders.rrect(ctx, gx + 1, gy + gh - fh + 1, 1.5f, fh - 2, 0.75f, 0x55FFFFFF);
        } else {
            // à sec : la colonne pulse en rouge — « nourris le feu »
            float gl = 0.30f + 0.30f * (float) Math.sin(Util.getMeasuringTimeMs() * 0.004);
            HarborShaders.rrect(ctx, gx, gy, gw, gh, 2f,
                    ((int) (0xFF * gl) << 24) | (ALERT & 0xFFFFFF));
        }
    }

    /** ZONE 4 — zone libre : encart d'aide (machines à flux) ou socle du butin. */
    private void paintFreeZone(DrawContext ctx, int mouseX, int mouseY) {
        if (handler.flowMode()) {
            int hx = x + handler.helpX(), hy = y + handler.helpY();
            int hw = handler.helpW(), hh = handler.helpH();
            shadowPlate(ctx, hx - 3, hy - 1, hw + 6, hh + 7);
            plate(ctx, hx, hy, hw, hh, 5f, PLATE);
            return;
        }
        if (handler.freeCols() == 0) return;
        int gx = x + handler.freeX(), gy = y + handler.freeY();
        int gw = handler.freeCols() * HarborMachineScreenHandler.SLOT;
        int gh = handler.freeRows() * HarborMachineScreenHandler.SLOT;
        shadowPlate(ctx, gx - 5, gy - 3, gw + 10, gh + 11);
        plate(ctx, gx - 3, gy - 3, gw + 6, gh + 6, 5f, PLATE);
    }

    /** cases creusées derrière CHAQUE slot + anneaux d'état des entrées. */
    private void paintSlots(DrawContext ctx) {
        ItemStack cursor = handler.getCursorStack();
        int machineSize = handler.machineSize();
        int inputs = handler.kind.inputs();
        for (int i = 0; i < handler.slots.size(); i++) {
            Slot s = handler.slots.get(i);
            float sx = x + s.x - 1f, sy = y + s.y - 1f;
            HarborShaders.rrect(ctx, sx, sy, 18f, 18f, 3.5f, BORDER);
            HarborShaders.rrect(ctx, sx + 1, sy + 1, 16f, 16f, 3f, WELL);
            if (i < machineSize) {
                // relief creusé réservé aux cases de la MACHINE : le poser aussi
                // sur les 36 cases du joueur coûterait ~360 quads pour rien.
                HarborShaders.embossInset(ctx, sx + 1, sy + 1, 16f, 16f, 3f);
            }
            if (i < inputs) {
                int ring = 0;
                if (!cursor.isEmpty()) ring = handler.kind.acceptsAt(i, cursor) ? RING_OK : RING_BAD;
                if (ring != 0) HarborShaders.outline(ctx, sx - 1, sy - 1, 20f, 20f, 4.5f, 1.2f, ring);
            } else if (i < machineSize) {
                HarborShaders.outline(ctx, sx, sy, 18f, 18f, 3.5f, 1f, RING_OUT);
            }
        }
    }

    // ══ PASSE 3 — TEXTE (coordonnées LOCALES au panneau) ══════════════════

    @Override
    protected void drawForeground(DrawContext ctx, int mouseX, int mouseY) {
        drawGhosts(ctx);          // items fantômes
        ctx.draw();               // fin de la passe ITEMS

        // ── ZONE 1 : nom + phrase d'état ──
        int bx = handler.contentX() + 7, by = handler.bandY();
        // le mot-symbole a quitté le bandeau (il enjambe désormais le bord haut)
        // → le nom dispose de toute la largeur.
        int nameMax = handler.contentW() - 14;
        ctx.enableScissor(x + bx, y + by, x + bx + nameMax, y + by + HarborMachineScreenHandler.BAND_H);
        ctx.drawText(textRenderer, nameLabel, bx, by + 6, CREAM, false);
        ctx.disableScissor();
        ctx.drawText(textRenderer, stateLine, bx, by + 18, stateColor(), false);

        // ── ZONE 4 : encart d'aide / panneau grue ──
        if (handler.flowMode()) drawHelpCard(ctx);
        else if (handler.kind == MachineKind.CRANE) drawCrane(ctx);
    }

    /** encart d'aide au blocage : la ligne de diagnostic d'abord (c'est elle
     *  qu'on vient chercher), puis le mode d'emploi de la machine. */
    private void drawHelpCard(DrawContext ctx) {
        int hx = handler.helpX() + 6, hy = handler.helpY() + 5;
        int hw = handler.helpW(), hh = handler.helpH();
        ctx.enableScissor(x + handler.helpX(), y + handler.helpY(),
                x + handler.helpX() + hw, y + handler.helpY() + hh);
        int cy = hy;
        if (cState != ST_RUNNING && cState != ST_READY) {
            ctx.drawText(textRenderer, blockLine, hx, cy, alertColor(), false);
            cy += 11;
        }
        for (OrderedText line : helpLines) {
            if (cy + 9 > handler.helpY() + hh) break;
            ctx.drawText(textRenderer, line, hx, cy, CREAM_DIM, false);
            cy += 10;
        }
        ctx.disableScissor();
    }

    /** GRUE — libellé du bouton, ETA, et les deux lignes d'état sous le butin. */
    private void drawCrane(DrawContext ctx) {
        int bx = handler.zoneButtonX();
        int by = handler.zoneButtonY();
        int bh = HarborMachineScreenHandler.BTN_H;
        // le texte du bouton est de l'encre SOMBRE : la face est le métal clair
        HarborLayout.left(ctx, textRenderer, zoneLabel, bx + 18, by, bh,
                handler.craneZone() ? WORD_INK : SEAM);

        int iy = handler.infoY();
        int ix = handler.contentX() + 4;
        int right = handler.contentX() + handler.contentW() - 4;
        HarborLayout.left(ctx, textRenderer, driftsLabel, ix, iy, 11,
                cSeen > 0 ? OK : CREAM_FAINT);
        HarborLayout.right(ctx, textRenderer, etaLabel, right, iy, 11, CREAM_FAINT);
        HarborLayout.left(ctx, textRenderer, stateLabel, ix, iy + 11, 11,
                cFull ? ALERT : (cFuel > 0 ? AMBER : CREAM_FAINT));
    }

    /**
     * FANTÔMES — l'item attendu dans une entrée vide, et surtout l'APERÇU DU
     * RÉSULTAT dans le slot de sortie vide : on ouvre, on voit ce que la
     * machine va produire, plus besoin de wiki.
     */
    private void drawGhosts(DrawContext ctx) {
        int inputs = handler.kind.inputs();
        int fuelSlot = handler.kind.fuelSlot();
        int cycle = (int) (Util.getMeasuringTimeMs() / 1400L);
        for (int i = 0; i < inputs; i++) {
            Slot s = handler.slots.get(i);
            if (s.hasStack()) continue;
            List<ItemStack> pool = i == fuelSlot ? fuelHints : hints;
            if (pool.isEmpty()) continue;
            ghost(ctx, pool.get(Math.floorMod(cycle + i, pool.size())), s.x, s.y);
        }
        if (!ghostOut.isEmpty() && handler.kind.outputs() > 0) {
            Slot out = handler.slots.get(inputs);
            if (!out.hasStack()) ghost(ctx, ghostOut, out.x, out.y);
        }
    }

    private void ghost(DrawContext ctx, ItemStack stack, int sx, int sy) {
        ctx.drawItem(stack, sx, sy);
        // voile de la couleur du logement : l'item passe en « fantôme »
        HarborShaders.rrect(ctx, sx - 1, sy - 1, 18f, 18f, 3.5f, (WELL & 0xFFFFFF) | 0xB4000000);
    }

    // ══ PASSE 4 — MOT-SYMBOLE, TOUT EN HAUT DE LA PILE ════════════════════

    /**
     * MOT-SYMBOLE À CHEVAL SUR LE BORD HAUT DU CADRE — 60 % de la largeur du
     * cadre, centré, moitié au-dessus / moitié dedans (maquette du patron,
     * même traitement que le logo du menu échap et du wiki).
     *
     * <p>Cadré sur l'ENCRE RÉELLE du PNG (1877 × 717) et non sur l'image
     * entière : sinon la marge transparente décalerait le graffiti vers le bas
     * et le ferait paraître plus petit qu'il n'est.
     *
     * <p>Borne : à petite fenêtre ou {@code guiScale} élevé, {@code y} ne peut
     * pas toujours accorder tout le débord — on réduit alors le graffiti
     * proportionnellement au lieu de le laisser sortir de l'écran. Le layout,
     * lui, ne bouge pas (la place du plongeon reste réservée) : le texte n'est
     * donc jamais mangé, on gagne juste un peu de vide.
     */
    private void paintWordmark(DrawContext ctx) {
        int over = handler.wordOverhang();
        if (over <= 0) return;
        float k = Math.min(1f, Math.max(0f, y - 2) / (float) over);
        if (k <= 0.05f) return;
        int wh = Math.round(handler.wordH() * k);
        int wy = y - wh / 2;                       // moitié dehors, moitié dedans
        // TITRE CODÉ : pastille + libellé de la machine, au lieu du PNG de
        // lettrage. Même emplacement, même débord — juste plus de texture.
        var tr = this.textRenderer;
        var label = this.title;
        int tw = tr.getWidth(label);
        int pw = tw + 22, ph = 16;
        int px = x + (backgroundWidth - pw) / 2;
        HarborShaders.rrect(ctx, px + 2, wy + 3, pw, ph, ph / 2f, PANEL_SHADOW);
        HarborShaders.rrect(ctx, px, wy, pw, ph, ph / 2f, PANEL_BODY);
        HarborShaders.outline(ctx, px, wy, pw, ph, ph / 2f, 1.6f, PANEL_EDGE);
        ctx.draw();
        ctx.drawText(tr, label, px + (pw - tw) / 2, wy + (ph - 8) / 2, TITLE_INK, false);
    }

    // ══ CACHES ════════════════════════════════════════════════════════════

    /** diagnostic de la machine, entièrement déductible côté client. */
    private int computeState() {
        if (handler.kind == MachineKind.CRANE && handler.craneFull()) return ST_FULL;
        if (outputsFull()) return ST_FULL;
        if (handler.hasFuelGauge() && handler.fuelEmpty()) return ST_NO_FUEL;
        if (handler.flowMode() && ingredientsEmpty()) return ST_IDLE;
        return handler.progressRatio() > 0f ? ST_RUNNING : ST_READY;
    }

    private boolean outputsFull() {
        int inputs = handler.kind.inputs(), outs = handler.kind.outputs();
        if (outs == 0) return false;
        for (int j = 0; j < outs; j++) {
            ItemStack st = handler.slots.get(inputs + j).getStack();
            if (st.isEmpty() || st.getCount() < st.getMaxCount()) return false;
        }
        return true;
    }

    private boolean ingredientsEmpty() {
        int fuel = handler.kind.fuelSlot();
        for (int i = 0; i < handler.kind.inputs(); i++) {
            if (i != fuel && handler.slots.get(i).hasStack()) return false;
        }
        return true;
    }

    /** phrase d'état : reconstruite SEULEMENT quand l'état, le % ou la durée
     *  changent (sinon c'est 2 allocations × 60 fps sur un écran ouvert). */
    private void refreshState() {
        int st = computeState();
        int pct = Math.round(handler.progressRatio() * 100f);
        int secs = handler.progress() / 20;
        if (st == cState && pct == cPct && secs == cSecs) return;
        cState = st; cPct = pct; cSecs = secs;

        stateLine = switch (st) {
            case ST_RUNNING -> handler.progressMax() >= 40
                    ? Text.translatable("harbor.machine.state.running", secs, pct).setStyle(HarborUi.FONT)
                    : Text.translatable("harbor.machine.state.working", pct).setStyle(HarborUi.FONT);
            case ST_NO_FUEL -> Text.translatable("harbor.machine.state.nofuel").setStyle(HarborUi.FONT);
            case ST_IDLE -> Text.translatable("harbor.machine.state.idle").setStyle(HarborUi.FONT);
            case ST_FULL -> Text.translatable("harbor.machine.state.full").setStyle(HarborUi.FONT);
            default -> Text.translatable("harbor.machine.state.ready").setStyle(HarborUi.FONT);
        };
        blockLine = switch (st) {
            case ST_NO_FUEL -> Text.translatable("harbor.machine.block.nofuel").setStyle(HarborUi.FONT);
            case ST_IDLE -> Text.translatable("harbor.machine.block.input").setStyle(HarborUi.FONT);
            case ST_FULL -> Text.translatable("harbor.machine.block.full").setStyle(HarborUi.FONT);
            default -> Text.empty();
        };
    }

    private int stateColor() {
        return switch (cState) {
            case ST_RUNNING -> OK;
            case ST_NO_FUEL -> AMBER;
            case ST_FULL -> ALERT;
            case ST_IDLE -> CREAM_FAINT;
            default -> CREAM_DIM;
        };
    }

    private int alertColor() { return cState == ST_NO_FUEL ? AMBER : ALERT; }

    /**
     * APERÇU DU RÉSULTAT — dérivé de l'entrée réelle quand c'est déterministe.
     * Recalculé uniquement quand l'item d'entrée change : la recherche de
     * recette du grill ne doit surtout pas tourner à chaque frame.
     */
    private void refreshGhost() {
        if (!handler.flowMode() || handler.kind.outputs() == 0) return;
        ItemStack in = handler.slots.get(0).getStack();
        net.minecraft.item.Item src = in.isEmpty() ? null : in.getItem();
        if (ghostReady && src == ghostSrc) return;
        ghostReady = true;
        ghostSrc = src;
        ghostOut = src == null ? ItemStack.EMPTY : computeGhost(in);
    }

    private ItemStack computeGhost(ItemStack in) {
        return switch (handler.kind) {
            case GRILL -> smelted(in);
            case CRUSHER -> crushed(in);
            case CRUCIBLE_STONE -> new ItemStack(Items.LAVA_BUCKET);
            case CRUCIBLE_WOOD -> new ItemStack(Items.WATER_BUCKET);
            case COMPOST -> new ItemStack(Items.DIRT);
            default -> ItemStack.EMPTY;
        };
    }

    /** poudre produite par le concasseur (table statique, accessible client). */
    private static ItemStack crushed(ItemStack in) {
        var dust = gg.echelon.harbor.block.CrusherBlockEntity.dustFor(in);
        return dust == null ? ItemStack.EMPTY
                : new ItemStack(dust, gg.echelon.harbor.block.CrusherBlockEntity.YIELD);
    }

    /** résultat de cuisson COMESTIBLE, comme le fait GrillBlockEntity côté serveur. */
    private ItemStack smelted(ItemStack raw) {
        if (this.client == null || this.client.world == null || raw.isEmpty()) return ItemStack.EMPTY;
        var match = this.client.world.getRecipeManager().getFirstMatch(
                RecipeType.SMELTING, new SingleStackRecipeInput(raw), this.client.world);
        if (match.isEmpty()) return ItemStack.EMPTY;
        ItemStack out = match.get().value().getResult(this.client.world.getRegistryManager());
        if (!out.contains(net.minecraft.component.DataComponentTypes.FOOD)) return ItemStack.EMPTY;
        return out.copy();
    }

    /** GRUE — reconstruit les libellés SEULEMENT quand une valeur change. */
    private void refreshCrane() {
        boolean zone = handler.craneZone();
        int seen = handler.craneSeen();
        int eta = handler.craneEta();
        int fuel = handler.craneFuel();
        boolean full = handler.craneFull();
        if (cCraneReady && zone == cZone && seen == cSeen && eta == cEta
                && fuel == cFuel && full == cFull) return;
        cCraneReady = true;
        cZone = zone; cSeen = seen; cEta = eta; cFuel = fuel; cFull = full;

        zoneLabel = HarborUi.bold(Text.translatable(zone ? "harbor.crane.zone.on" : "harbor.crane.zone.off")
                .setStyle(HarborUi.FONT));
        driftsLabel = Text.translatable("harbor.crane.drifts", seen).setStyle(HarborUi.FONT);
        etaLabel = Text.translatable("harbor.crane.eta", eta).setStyle(HarborUi.FONT);
        stateLabel = full
                ? Text.translatable("harbor.crane.full").setStyle(HarborUi.FONT)
                : Text.translatable("harbor.crane.state", fuel, handler.craneFuelMax(),
                        Text.translatable(fuel > 0 ? "harbor.crane.fed" : "harbor.crane.idle"))
                        .setStyle(HarborUi.FONT);
    }

    // ══ INTERACTION ═══════════════════════════════════════════════════════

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

    // ══ PRIMITIVES DE LA DA MÉTAL ═════════════════════════════════════════

    /**
     * BLIT 9-TRANCHES — les 4 coins gardent leur échelle, les 4 bandes ne
     * s'étirent QUE le long de leur axe, le centre remplit. C'est ce qui permet
     * de servir 13 machines de tailles différentes avec un seul cadre sans
     * jamais écraser un coin (« échelle proportionnelle, jamais d'étirement »).
     */
    static void nineSlice(DrawContext ctx, Identifier tex, int dx, int dy, int dw, int dh,
                                  int u, int v, int rw, int rh, int s, int c) {
        int mw = Math.max(1, dw - c * 2), mh = Math.max(1, dh - c * 2);
        int sw = Math.max(1, rw - s * 2), sh = Math.max(1, rh - s * 2);
        // coins
        ctx.drawTexture(tex, dx, dy, c, c, u, v, s, s, TEX_W, TEX_H);
        ctx.drawTexture(tex, dx + dw - c, dy, c, c, u + rw - s, v, s, s, TEX_W, TEX_H);
        ctx.drawTexture(tex, dx, dy + dh - c, c, c, u, v + rh - s, s, s, TEX_W, TEX_H);
        ctx.drawTexture(tex, dx + dw - c, dy + dh - c, c, c, u + rw - s, v + rh - s, s, s, TEX_W, TEX_H);
        // bandes
        ctx.drawTexture(tex, dx + c, dy, mw, c, u + s, v, sw, s, TEX_W, TEX_H);
        ctx.drawTexture(tex, dx + c, dy + dh - c, mw, c, u + s, v + rh - s, sw, s, TEX_W, TEX_H);
        ctx.drawTexture(tex, dx, dy + c, c, mh, u, v + s, s, sh, TEX_W, TEX_H);
        ctx.drawTexture(tex, dx + dw - c, dy + c, c, mh, u + rw - s, v + s, s, sh, TEX_W, TEX_H);
        // centre
        ctx.drawTexture(tex, dx + c, dy + c, mw, mh, u + s, v + s, sw, sh, TEX_W, TEX_H);
    }

    /** socle d'ombre du patron sous un sous-panneau. */
    static void shadowPlate(DrawContext ctx, int px, int py, int pw, int ph) {
        nineSlice(ctx, TEX_SHADOW, px, py, pw, ph, SHAD_U, SHAD_V, SHAD_RW, SHAD_RH,
                SHAD_SLICE, SHAD_CORNER);
    }

    /** sous-panneau CREUSÉ dans la palette du cadre : liseré brun + aplat. */
    static void plate(DrawContext ctx, float px, float py, float pw, float ph,
                              float r, int fill) {
        HarborShaders.rrect(ctx, px, py, pw, ph, r, BORDER);
        HarborShaders.rrect(ctx, px + 1, py + 1, pw - 2, ph - 2, Math.max(0f, r - 1f), fill);
        HarborShaders.embossInset(ctx, px + 1, py + 1, pw - 2, ph - 2, Math.max(0f, r - 1f));
    }

    /**
     * TOUCHE MÉTAL — <b>exactement</b> les couleurs relevées sur le cadre :
     * liseré {@link #BORDER}, biseau clair {@link #BEVEL_HI} en haut, face
     * {@link #FACE}, ombre {@link #BEVEL_LO} en bas. C'est la demande du patron
     * (« un bouton exactement de la même couleur »).
     */
    static void metalKey(DrawContext ctx, float px, float py, float pw, float ph,
                                 boolean hover) {
        HarborShaders.rrect(ctx, px, py, pw, ph, 4f, BORDER);
        HarborShaders.rrect(ctx, px + 1, py + 1, pw - 2, ph - 2, 3f, BEVEL_HI);
        HarborShaders.rrect(ctx, px + 1, py + 2.5f, pw - 2, ph - 4f, 3f, hover ? BEVEL_HI : FACE);
        HarborShaders.rrect(ctx, px + 2, py + ph - 2.5f, pw - 4, 1.5f, 0.75f, BEVEL_LO);
        HarborShaders.rrect(ctx, px + 1, py + ph - 1.5f, pw - 2, 1f, 0.5f, SEAM);
    }

    /**
     * FLÈCHE DE PROGRESSION — hampe + pointe en tranches (le shader ne fait que
     * des rectangles arrondis). La barre EST la flèche : c'est la grammaire que
     * tout joueur lit d'instinct depuis le four.
     */
    static void arrow(DrawContext ctx, float ax, float ay, float aw, float ah, float ratio) {
        float headW = Math.min(11f, aw * 0.38f);
        float shaftLen = Math.max(1f, aw - headW);
        float shaftH = Math.max(3f, ah * 0.42f);
        float shaftY = ay + (ah - shaftH) / 2f;
        float fill = aw * Math.min(1f, Math.max(0f, ratio));

        // piste creusée
        HarborShaders.rrect(ctx, ax, shaftY, shaftLen, shaftH, shaftH / 2f, DEEP);
        head(ctx, ax + shaftLen, ay, headW, ah, headW, DEEP);
        // remplissage
        if (fill <= 0f) return;
        float sFill = Math.min(fill, shaftLen);
        HarborShaders.rrect(ctx, ax, shaftY, sFill, shaftH, shaftH / 2f, OK, 0, 0, 0.06f);
        if (fill > shaftLen) head(ctx, ax + shaftLen, ay, headW, ah, fill - shaftLen, OK);
        // tête lumineuse qui respire (zéro allocation : juste un sin)
        float gl = 0.30f + 0.30f * (float) Math.sin(Util.getMeasuringTimeMs() * 0.005);
        float tipX = Math.min(ax + fill, ax + shaftLen) - 4f;
        HarborShaders.rrect(ctx, tipX, shaftY + 0.75f, 4f, shaftH - 1.5f, (shaftH - 1.5f) / 2f,
                ((int) (0xFF * gl) << 24) | (CREAM & 0xFFFFFF));
    }

    /** pointe triangulaire tranchée horizontalement, coupée à {@code clip}. */
    private static void head(DrawContext ctx, float hx, float hy, float hw, float hh,
                             float clip, int col) {
        int n = Math.max(4, Math.round(hh));
        float half = n / 2f;
        for (int i = 0; i < n; i++) {
            float t = Math.abs(i + 0.5f - half) / half;
            float len = Math.min(hw * (1f - t), clip);
            if (len <= 0.4f) continue;
            HarborShaders.rrect(ctx, hx, hy + i * (hh / n), len, hh / n + 0.4f, 0f, col);
        }
    }
}
