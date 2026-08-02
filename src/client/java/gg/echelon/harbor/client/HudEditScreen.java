package gg.echelon.harbor.client;

import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.ChatHud;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * ÉDITEUR DE HUD à la souris, façon Lunar Client : le jeu reste visible sous un
 * voile sombre léger, chaque HUD éditable est rendu en APERÇU (données factices)
 * à sa vraie position.
 *
 * <h2>Interactions</h2>
 * <ul>
 *   <li><b>Clic gauche = sélection.</b> Le HUD sélectionné garde sa barre d'outils
 *       affichée EN PERMANENCE, indépendamment du survol, jusqu'à ce qu'on
 *       sélectionne un autre HUD ou qu'on clique dans le vide. Sans ce modèle, la
 *       barre tombait dès que la souris quittait la boîte pour l'atteindre : les
 *       boutons étaient tout simplement inatteignables.</li>
 *   <li><b>Glisser</b> = déplacer (snap aux 9 ancres, guides d'alignement à ±4 px).
 *       Un clic-glissé sur la boîte sélectionne ET déplace ; un clic sur un bouton
 *       de la barre est testé AVANT et ne démarre jamais de drag.</li>
 *   <li><b>Molette</b> = échelle (0,5 → 2,0 par crans de 0,05).</li>
 *   <li><b>Barre d'outils</b> — la molette n'est ni découvrable ni précise : le HUD
 *       actif porte au-dessus de sa boîte un <b>−</b>, le <b>pourcentage en
 *       clair</b>, un <b>+</b> et une <b>✕</b> (supprimer en un clic). Sa
 *       <b>zone active</b> est l'UNION de la boîte et de la barre, plus quelques
 *       pixels de tolérance.</li>
 *   <li><b>Survol</b> = aperçu seulement (liseré + nom), il ne conditionne plus
 *       l'accès aux boutons.</li>
 *   <li><b>Touches + / −</b> sur le HUD sélectionné (à défaut, celui sous la
 *       souris), mêmes crans de 0,05.</li>
 *   <li><b>Clic droit</b> = menu contextuel (Supprimer/Restaurer, Réinitialiser,
 *       Couleur — palette DA Harbor, pas de color picker RGB).</li>
 *   <li><b>Échap</b> ou TERMINÉ = sauvegarde.</li>
 * </ul>
 *
 * <h2>Tiroir des HUD supprimés</h2>
 * Supprimer un HUD, c'est {@code visible = false} — la MÊME source de vérité que
 * les toggles des Réglages, jamais un second état parallèle. Le HUD quitte alors
 * l'écran et apparaît en pastille dans le <b>tiroir</b>, un bandeau permanent en
 * bas de l'écran (au-dessus des boutons, hors de la zone de drag). Depuis le
 * tiroir : <b>clic</b> = restaurer à la dernière position connue,
 * <b>glisser</b> = restaurer ET placer d'un coup, plus un bouton
 * <b>TOUT RESTAURER</b>. Tiroir vide = une simple ligne de texte, pas de
 * bandeau fantôme.
 *
 * <p>Style : sobre, uniquement {@link HarborShaders} rrect/outline. Le kit UI
 * partagé n'est jamais modifié, juste appelé.
 */
public class HudEditScreen extends Screen {

    private static final float SNAP = 4f;          // guides ±4 px
    private static final int VEIL = 0x66000000;    // voile sombre léger
    private static final int ACCENT = 0xFF5AE68C;  // liseré/guides (menthe)
    private static final int SCALE_STEP = 5;       // crans de 0,05 (en centièmes)

    /** palette DA Harbor (~10 teintes) + « Défaut » géré à part. */
    private static final int[] PALETTE = {
            0x0D181E,   // navy
            0x061F19,   // abysse
            0x0F5244,   // teal dossier
            0x143047,   // bleu nuit
            0x2AA88C,   // teal accent
            0x5AE68C,   // menthe
            0xC08A3E,   // ocre
            0xF2B33D,   // or
            0x7A4FB8,   // lilas
            0xB0483A,   // rouge avarie
    };

    private final Screen parent;   // null si ouvert par /hudedit

    // ── éléments éditables ───────────────────────────────────────────
    private abstract class El {
        final String label;
        float[] box = {0, 0, 0, 0};   // coordonnées écran, posées à chaque frame
        /** horodatage de la dernière suppression — anime l'arrivée dans le tiroir. */
        long trashedAt;

        El(String labelKey) { this.label = HarborUi.tr(labelKey); }

        boolean canScale() { return true; }
        boolean canTint()  { return true; }
        boolean canHide()  { return true; }
        /** un billboard MONDE n'a pas de position écran : rien à glisser. */
        boolean canDrag()  { return true; }
        abstract boolean visible();
        abstract void setVisible(boolean v);
        abstract float scale();
        abstract void setScale(float s);
        abstract int tint();
        abstract void setTint(int rgb);
        abstract void reset();
        /** dessine l'aperçu et met à jour {@link #box}. */
        abstract void preview(DrawContext ctx);
        /** déplace pour que le coin haut-gauche de la boîte atteigne (bx,by). */
        abstract void dragTo(float bx, float by);
        /** offsets à zéro sur x/y (→ guides d'alignement à dessiner) ? */
        boolean snappedX() { return false; }
        boolean snappedY() { return false; }
        int anchor() { return -1; }
    }

    /** HUD « pivot » standard, transformé par {@link HudAnchors}. */
    private class HudEl extends El {
        final HudOptions.Hud h;
        final Function<DrawContext, float[]> previewFn;

        HudEl(String labelKey, HudOptions.Hud h, Function<DrawContext, float[]> previewFn) {
            super(labelKey);
            this.h = h;
            this.previewFn = previewFn;
        }

        @Override boolean visible() { return h.visible; }
        @Override void setVisible(boolean v) { h.visible = v; }
        @Override float scale() { return h.scale; }
        @Override void setScale(float s) { h.scale = s; }
        @Override int tint() { return h.tint; }
        @Override void setTint(int rgb) { h.tint = rgb; }
        @Override void reset() { h.reset(); }
        @Override boolean snappedX() { return h.offX == 0; }
        @Override boolean snappedY() { return h.offY == 0; }
        @Override int anchor() { return h.anchor; }

        @Override void preview(DrawContext ctx) { box = previewFn.apply(ctx); }

        @Override void dragTo(float bx, float by) {
            float dx = bx - box[0], dy = by - box[1];
            int sw = width, sh = height;
            float px = HudAnchors.ax(h.anchor, sw) + h.offX + dx;
            float py = HudAnchors.ay(h.anchor, sh) + h.offY + dy;
            px = MathHelper.clamp(px, 0, sw);
            py = MathHelper.clamp(py, 0, sh);
            // ancre la plus proche du pivot, offset recalculé, snap à ±SNAP px
            int best = 0; float bestD = Float.MAX_VALUE;
            for (int a = 0; a < 9; a++) {
                float ox = px - HudAnchors.ax(a, sw), oy = py - HudAnchors.ay(a, sh);
                float d = ox * ox + oy * oy;
                if (d < bestD) { bestD = d; best = a; }
            }
            h.anchor = best;
            h.offX = px - HudAnchors.ax(best, sw);
            h.offY = py - HudAnchors.ay(best, sh);
            if (Math.abs(h.offX) < SNAP) h.offX = 0;
            if (Math.abs(h.offY) < SNAP) h.offY = 0;
        }
    }

    /**
     * HUD rendu dans le MONDE (billboard caméra-facing) : il n'a ni ancre ni
     * offset écran. On le garde dans l'éditeur pour sa visibilité, son échelle
     * et sa teinte, avec une vignette fixe non déplaçable — et il participe
     * normalement au tiroir des supprimés.
     */
    private class WorldEl extends El {
        final HudOptions.Hud h;
        final Function<DrawContext, float[]> previewFn;

        WorldEl(String labelKey, HudOptions.Hud h, Function<DrawContext, float[]> previewFn) {
            super(labelKey);
            this.h = h;
            this.previewFn = previewFn;
        }

        @Override boolean canDrag() { return false; }
        @Override boolean visible() { return h.visible; }
        @Override void setVisible(boolean v) { h.visible = v; }
        @Override float scale() { return h.scale; }
        @Override void setScale(float s) { h.scale = s; }
        @Override int tint() { return h.tint; }
        @Override void setTint(int rgb) { h.tint = rgb; }
        @Override void reset() { h.reset(); }
        @Override void preview(DrawContext ctx) { box = previewFn.apply(ctx); }
        @Override void dragTo(float bx, float by) { /* billboard monde : rien à déplacer */ }
    }

    /** la sidebar : placement de BOÎTE par ancre (taille pilotée par le contenu). */
    private class SidebarEl extends El {
        SidebarEl() { super("harbor.ui.hudedit.el.sidebar"); }
        HudOptions.Hud h() { return HudOptions.sidebar; }

        @Override boolean visible() { return h().visible; }
        @Override void setVisible(boolean v) { h().visible = v; }
        @Override float scale() { return h().scale; }
        @Override void setScale(float s) { h().scale = s; }
        @Override int tint() { return h().tint; }
        @Override void setTint(int rgb) { h().tint = rgb; }
        @Override void reset() { h().reset(); }
        @Override boolean snappedX() { return h().offX == 0; }
        @Override boolean snappedY() { return h().offY == 0; }
        @Override int anchor() { return h().anchor; }

        @Override void preview(DrawContext ctx) {
            box = HarborSidebar.renderPreview(ctx);
        }

        private float baseX(int a, float w) {
            return switch (a % 3) { case 0 -> 2; case 1 -> (width - w) / 2f; default -> width - w - 2; };
        }
        private float baseY(int a, float h) {
            return switch (a / 3) { case 0 -> 2; case 1 -> height / 2f - h / 2f; default -> height - h - 2; };
        }

        @Override void dragTo(float bx, float by) {
            float w = box[2], h = box[3];
            bx = MathHelper.clamp(bx, -w + 12, width - 12);
            by = MathHelper.clamp(by, -h + 12, height - 12);
            int best = 0; float bestD = Float.MAX_VALUE;
            for (int a = 0; a < 9; a++) {
                float ox = bx - baseX(a, w), oy = by - baseY(a, h);
                float d = ox * ox + oy * oy;
                if (d < bestD) { bestD = d; best = a; }
            }
            HudOptions.Hud o = h();
            o.anchor = best;
            o.offX = bx - baseX(best, w);
            o.offY = by - baseY(best, h);
            if (Math.abs(o.offX) < SNAP) o.offX = 0;
            if (Math.abs(o.offY) < SNAP) o.offY = 0;
        }
    }

    /** le chat : position libre (ChatLayout) + teinte de fond — ni échelle ni suppression
     *  (l'échelle du chat est une option vanilla, on ne la duplique pas). */
    private class ChatEl extends El {
        ChatEl() { super("harbor.ui.hudedit.el.chat"); }

        @Override boolean canScale() { return false; }
        @Override boolean canHide()  { return false; }
        @Override boolean visible() { return true; }
        @Override void setVisible(boolean v) {}
        @Override float scale() { return 1f; }
        @Override void setScale(float s) {}
        @Override int tint() { return HudOptions.tint_chat; }
        @Override void setTint(int rgb) { HudOptions.tint_chat = rgb; }
        @Override void reset() { ChatLayout.offX = 0; ChatLayout.offY = 0; HudOptions.tint_chat = -1; }

        @Override void preview(DrawContext ctx) {
            MinecraftClient mc = MinecraftClient.getInstance();
            ChatHud chat = mc.inGameHud.getChatHud();
            ChatLayout.load();
            float cs = (float) chat.getChatScale();
            float w = chat.getWidth() * cs + 8;
            // ChatHud#getLineHeight est privé : même formule vanilla (9 × interligne)
            int lineHeight = (int) (9.0 * (mc.options.getChatLineSpacing().getValue() + 1.0));
            float h = chat.getVisibleLineCount() * lineHeight * cs + 8;
            float x = 2 + ChatLayout.offX;
            float y = height - 40 - h + ChatLayout.offY;
            int bg = HudOptions.tint_chat == -1 ? 0x0B141C : HudOptions.tint_chat;
            HarborShaders.rrect(ctx, x, y, w, h, 8, 0xC8000000 | bg, 0, 0, 0.07f);
            HarborShaders.outline(ctx, x, y, w, h, 8, 1.1f, 0x24FFFFFF);
            Text tag = HarborUi.t(label);
            ctx.drawText(textRenderer, tag, (int) (x + (w - textRenderer.getWidth(tag)) / 2),
                    (int) (y + h / 2 - 4), 0x66F2E9DA, false);
            box = new float[]{x, y, w, h};
        }

        @Override void dragTo(float bx, float by) {
            ChatLayout.offX += bx - box[0];
            ChatLayout.offY += by - box[1];
            ChatLayout.clamp(width, height, box[2], box[3]);
        }
    }

    private final List<El> els = new ArrayList<>();

    // ── état d'interaction ───────────────────────────────────────────
    private El dragEl;
    private float grabX, grabY;
    /** vrai si le drag vient d'être lancé depuis le tiroir (recentrage au curseur). */
    private boolean dragFromTrash;
    private El hoverEl;
    /**
     * HUD SÉLECTIONNÉ (clic gauche). Sa barre d'outils reste affichée en
     * permanence, indépendamment du survol, jusqu'à ce qu'on sélectionne un autre
     * HUD ou qu'on clique dans le vide. Sans ça, la barre disparaissait dès que la
     * souris quittait la boîte pour l'atteindre : les boutons étaient inatteignables.
     */
    private El selEl;
    private int mouseX, mouseY;   // mémorisés au rendu (raccourcis clavier)

    private El menuEl;                 // menu contextuel ouvert sur cet élément
    private float menuX, menuY;
    private boolean paletteOpen;

    private El tipEl;                  // tooltip « 120 % » après molette
    private long tipUntil;

    // boutons bas de page (géométrie posée au rendu)
    private final float[] btnDone = new float[4];
    private final float[] btnReset = new float[4];
    private final float[] btnRestoreAll = new float[4];

    // barre d'outils du HUD actif (géométrie posée au rendu)
    private final float[] btnMinus = new float[4];
    private final float[] btnPlus = new float[4];
    private final float[] btnClose = new float[4];
    private boolean toolbarShown;
    /** élément qui PORTE la barre d'outils affichée (sélection, sinon survol). */
    private El toolbarEl;
    /** emprise de la barre d'outils dessinée à la dernière frame. */
    private final float[] toolbarRect = new float[4];
    /** marge de tolérance entre la boîte d'un HUD et sa barre d'outils. */
    private static final int TB_TOL = 6;

    // pastilles du tiroir : rect + élément, reconstruit à chaque rendu
    private final List<float[]> trashRects = new ArrayList<>();
    private final List<El> trashEls = new ArrayList<>();

    public HudEditScreen(Screen parent) {
        super(Text.translatable("harbor.ui.hudedit.title"));
        this.parent = parent;
        HudOptions.load();
        ChatLayout.load();

        els.add(new SidebarEl());
        els.add(new ChatEl());

        // ── les TROIS toasts sont indépendants ──
        // Ils partageaient un seul élément « Toasts » qui les déplaçait d'un même
        // delta et dont « Masquer » pilotait les 3 flags. Les clés JSON étaient
        // déjà séparées : seul le regroupement de l'éditeur est tombé.
        els.add(new HudEl("harbor.ui.hudedit.el.toast", HudOptions.toast, ToastHud::renderPreview));
        els.add(new HudEl("harbor.ui.hudedit.el.achievement", HudOptions.achievement,
                AchievementToastHud::renderPreview));
        els.add(new HudEl("harbor.ui.hudedit.el.quest", HudOptions.quest, QuestToastHud::renderPreview));

        els.add(new HudEl("harbor.ui.hudedit.el.join_feed", HudOptions.joinFeed, JoinFeedHud::renderPreview));
        els.add(new HudEl("harbor.ui.hudedit.el.info_feed", HudOptions.infoFeed, InfoFeedHud::renderPreview));
        els.add(new HudEl("harbor.ui.hudedit.el.job_toast", HudOptions.jobToast, JobToastHud::renderPreview));
        els.add(new HudEl("harbor.ui.hudedit.el.job_xp", HudOptions.jobXp, JobXpHud::renderPreview));
        els.add(new HudEl("harbor.ui.hudedit.el.firestreak", HudOptions.firestreak,
                FirestreakHud::renderPreview));
        els.add(new HudEl("harbor.ui.hudedit.el.ocean_event", HudOptions.oceanEvent, OceanEventHud::renderPreview));
        els.add(new HudEl("harbor.ui.hudedit.el.combo", HudOptions.combo,
                gg.echelon.harbor.client.fx.ComboHud::renderPreview));

        // ── overlays PvP ──
        els.add(new HudEl("harbor.ui.hudedit.el.fps", HudOptions.fps, PvpHuds::previewFps));
        els.add(new HudEl("harbor.ui.hudedit.el.cps", HudOptions.cps, PvpHuds::previewCps));
        els.add(new HudEl("harbor.ui.hudedit.el.ping", HudOptions.ping, PvpHuds::previewPing));
        els.add(new HudEl("harbor.ui.hudedit.el.coords", HudOptions.coords, PvpHuds::previewCoords));
        els.add(new HudEl("harbor.ui.hudedit.el.speed", HudOptions.speed, PvpHuds::previewSpeed));
        els.add(new HudEl("harbor.ui.hudedit.el.armor", HudOptions.armor, ArmorHud::renderPreview));
        els.add(new HudEl("harbor.ui.hudedit.el.effects", HudOptions.effects, EffectsHud::renderPreview));
        els.add(new HudEl("harbor.ui.hudedit.el.keystrokes", HudOptions.keystrokes,
                KeystrokesHud::renderPreview));
        els.add(new HudEl("harbor.ui.hudedit.el.target", HudOptions.target, TargetHud::renderPreview));
        els.add(new WorldEl("harbor.ui.hudedit.el.waypoint", HudOptions.waypoint,
                gg.echelon.harbor.client.fx.WaypointFx::renderPreview));
    }

    /** commande client {@code /hudedit} — ouvre l'éditeur directement en jeu. */
    public static void initCommand() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) ->
                dispatcher.register(ClientCommandManager.literal("hudedit").executes(c -> {
                    MinecraftClient mc = MinecraftClient.getInstance();
                    mc.send(() -> mc.setScreen(new HudEditScreen(null)));
                    return 1;
                })));
    }

    // ── rendu ─────────────────────────────────────────────────────────
    @Override
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        // NO-OP : pas de flou vanilla — on veut voir le jeu et les HUD réels.
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        this.mouseX = mouseX; this.mouseY = mouseY;

        // voile sombre léger sur le jeu (les HUD réels restent en filigrane dessous)
        ctx.fill(0, 0, width, height, VEIL);

        // guides d'alignement de l'élément en cours de drag
        if (dragEl != null && dragEl.anchor() >= 0) {
            if (dragEl.snappedX()) {
                float gx = HudAnchors.ax(dragEl.anchor(), width);
                HarborShaders.rrect(ctx, gx - 0.5f, 0, 1, height, 0.5f, 0x805AE68C);
            }
            if (dragEl.snappedY()) {
                float gy = HudAnchors.ay(dragEl.anchor(), height);
                HarborShaders.rrect(ctx, 0, gy - 0.5f, width, 1, 0.5f, 0x805AE68C);
            }
        }

        // aperçus — un HUD SUPPRIMÉ quitte l'écran : il ne vit plus que dans le tiroir
        for (El el : els) {
            if (el.visible()) el.preview(ctx);
            else el.box = new float[]{0, 0, 0, 0};
        }

        // une sélection ne survit pas à la suppression de son HUD
        if (selEl != null && !selEl.visible()) selEl = null;

        // SURVOL — la zone active d'un HUD qui porte la barre d'outils est
        // l'UNION de sa boîte et de sa barre (+ marge) : un aller-retour de la
        // souris vers les boutons ne coupe jamais l'affichage. Évalué AVANT de
        // réinitialiser toolbarEl : on se sert de la géométrie de la frame passée.
        El over = elAt(mouseX, mouseY);
        if (over == null && inToolbarZone(mouseX, mouseY)) over = toolbarEl;
        hoverEl = dragEl != null ? dragEl : over;

        // qui porte la barre : la SÉLECTION d'abord (permanente), sinon le survol
        El active = selEl != null ? selEl : hoverEl;

        for (El el : els) {
            if (!el.visible()) continue;
            float[] b = el.box;
            if (el == selEl) {
                // sélection : teinte + double liseré, on voit du premier coup d'œil
                // quel HUD les boutons pilotent
                HarborShaders.rrect(ctx, b[0] - 2, b[1] - 2, b[2] + 4, b[3] + 4, 4, 0x1E5AE68C);
                HarborShaders.outline(ctx, b[0] - 2, b[1] - 2, b[2] + 4, b[3] + 4, 4, 1.8f, ACCENT);
                HarborShaders.outline(ctx, b[0] - 5, b[1] - 5, b[2] + 10, b[3] + 10, 6, 1f, 0x555AE68C);
            } else if (el == hoverEl) {
                HarborShaders.outline(ctx, b[0] - 2, b[1] - 2, b[2] + 4, b[3] + 4, 4, 1.2f, ACCENT);
                // aperçu : le nom seul, la barre reste celle de la sélection
                if (el != active) nameTag(ctx, el);
            } else if (menuEl == null && dragEl == null) {
                // affordance discrète : liseré léger sur tous les éléments
                HarborShaders.outline(ctx, b[0] - 2, b[1] - 2, b[2] + 4, b[3] + 4, 4, 1.0f, 0x30FFFFFF);
            }
        }

        // UNE seule barre d'outils, dessinée APRÈS tous les liserés (jamais recouverte)
        toolbarShown = false;
        toolbarRect[2] = 0;
        btnMinus[2] = btnPlus[2] = btnClose[2] = 0;
        toolbarEl = active != null && active.visible() && active.box[2] > 0 ? active : null;
        if (toolbarEl != null) renderToolbar(ctx, toolbarEl, mouseX, mouseY);

        // tooltip d'échelle « 120 % » (molette / raccourci clavier)
        if (tipEl != null && Util.getMeasuringTimeMs() < tipUntil && tipEl.visible()) {
            float[] b = tipEl.box;
            Text tip = HarborUi.t(Math.round(tipEl.scale() * 100) + " %");
            int tw = textRenderer.getWidth(tip) + 10;
            float tx = MathHelper.clamp(b[0] + b[2] / 2 - tw / 2f, 2, width - tw - 2);
            float ty = Math.max(2, b[1] - 26);
            HarborShaders.rrect(ctx, tx, ty, tw, 13, 4, 0xE00D181E);
            HarborShaders.outline(ctx, tx, ty, tw, 13, 4, 1f, 0x505AE68C);
            ctx.drawText(textRenderer, tip, (int) tx + 5, (int) ty + 3, 0xFFF2E9DA, false);
        } else {
            tipEl = null;
        }

        renderTrash(ctx, mouseX, mouseY);
        renderButtons(ctx, mouseX, mouseY);
        if (menuEl != null) renderMenu(ctx, mouseX, mouseY);
    }

    // ── barre d'outils du HUD actif : nom · − · % · + · ✕ ─────────────
    // 13 px : au-dessus des ~10 px minimum d'une cible cliquable, et TB_GAP = 3
    // garantit que deux boutons ne se touchent jamais (hit() est inclusif).
    private static final int TB_H = 13, TB_BTN = 13, TB_GAP = 3;

    /** aperçu de survol : juste le nom, sans les boutons (ceux-ci suivent la sélection). */
    private void nameTag(DrawContext ctx, El el) {
        float[] b = el.box;
        Text name = HarborUi.t(el.label);
        int nw = textRenderer.getWidth(name) + 8;
        float x = MathHelper.clamp(b[0], 2, Math.max(2, width - nw - 2));
        float y = b[1] - TB_H - 3;
        if (y < 2) y = b[1] + b[3] + 3;
        HarborShaders.rrect(ctx, x, y, nw, TB_H, 3, 0xC00D181E);
        ctx.drawText(textRenderer, name, (int) x + 4, (int) y + 3, 0xB05AE68C, false);
    }

    private void renderToolbar(DrawContext ctx, El el, int mx, int my) {
        float[] b = el.box;
        boolean sel = el == selEl;
        Text name = HarborUi.t(el.label);
        Text pctT = HarborUi.t(Math.round(el.scale() * 100) + " %");
        int nw = textRenderer.getWidth(name) + 8;
        int pw = textRenderer.getWidth(pctT) + 8;

        boolean sc = el.canScale();
        boolean hide = el.canHide();
        // largeur totale : [nom] [−][%][+] [✕]
        int toolsW = (sc ? TB_BTN + TB_GAP + pw + TB_GAP + TB_BTN : 0)
                + (hide ? (sc ? TB_GAP : 0) + TB_BTN : 0);
        int total = nw + (toolsW > 0 ? TB_GAP + toolsW : 0);

        float x = MathHelper.clamp(b[0], 2, Math.max(2, width - total - 2));
        float y = b[1] - TB_H - 3;
        if (y < 2) y = b[1] + b[3] + 3;

        // le nom — pastille pleine quand le HUD est SÉLECTIONNÉ
        HarborShaders.rrect(ctx, x, y, nw, TB_H, 3, sel ? 0xF0123A2C : 0xE00D181E);
        if (sel) HarborShaders.outline(ctx, x, y, nw, TB_H, 3, 1f, 0x905AE68C);
        ctx.drawText(textRenderer, name, (int) x + 4, (int) y + 3, 0xFF5AE68C, false);

        float cx = x + nw + TB_GAP;
        // réinitialise la géométrie : un élément sans échelle n'a pas de −/+
        btnMinus[2] = btnPlus[2] = btnClose[2] = 0;

        if (sc) {
            put(btnMinus, cx, y, TB_BTN, TB_H);
            tbBtn(ctx, btnMinus, "−", mx, my, 0xFFF2E9DA);
            cx += TB_BTN + TB_GAP;

            HarborShaders.rrect(ctx, cx, y, pw, TB_H, 3, 0xE00D181E);
            HarborShaders.outline(ctx, cx, y, pw, TB_H, 3, 1f, 0x505AE68C);
            ctx.drawText(textRenderer, pctT, (int) cx + 4, (int) y + 3, 0xFFF2E9DA, false);
            cx += pw + TB_GAP;

            put(btnPlus, cx, y, TB_BTN, TB_H);
            tbBtn(ctx, btnPlus, "+", mx, my, 0xFFF2E9DA);
            cx += TB_BTN + TB_GAP;
        }
        if (hide) {
            put(btnClose, cx, y, TB_BTN, TB_H);
            tbBtn(ctx, btnClose, "✕", mx, my, 0xFFE0A29A);
        }
        // emprise complète : c'est elle qui, unie à la boîte, forme la zone active
        put(toolbarRect, x, y, total, TB_H);
        toolbarShown = true;
    }

    /**
     * Zone active du HUD qui porte la barre : union de sa boîte et de sa barre,
     * élargie de {@link #TB_TOL}. La bande vide entre les deux (3 px) est incluse,
     * donc le survol ne tombe jamais pendant le trajet vers un bouton.
     */
    private boolean inToolbarZone(double mx, double my) {
        if (toolbarEl == null || toolbarRect[2] <= 0 || !toolbarEl.visible()) return false;
        float[] t = toolbarRect, b = toolbarEl.box;
        float x0 = Math.min(t[0], b[0]) - TB_TOL, x1 = Math.max(t[0] + t[2], b[0] + b[2]) + TB_TOL;
        float y0 = Math.min(t[1], b[1]) - TB_TOL, y1 = Math.max(t[1] + t[3], b[1] + b[3]) + TB_TOL;
        return mx >= x0 && mx <= x1 && my >= y0 && my <= y1;
    }

    private static void put(float[] r, float x, float y, float w, float h) {
        r[0] = x; r[1] = y; r[2] = w; r[3] = h;
    }

    private void tbBtn(DrawContext ctx, float[] r, String glyph, int mx, int my, int col) {
        boolean hov = hit(r, mx, my);
        HarborShaders.rrect(ctx, r[0], r[1], r[2], r[3], 3, hov ? 0xF01A2830 : 0xE00D181E);
        HarborShaders.outline(ctx, r[0], r[1], r[2], r[3], 3, 1f, hov ? 0x905AE68C : 0x40FFFFFF);
        Text g = HarborUi.t(glyph);
        ctx.drawText(textRenderer, g, (int) (r[0] + (r[2] - textRenderer.getWidth(g)) / 2),
                (int) r[1] + 3, col, false);
    }

    // ── tiroir des HUD supprimés ──────────────────────────────────────
    private static final int PILL_H = 15, PILL_GAP = 4, TRASH_ROWS_MAX = 3;
    /** hauteur réservée sous le tiroir (indice + boutons TERMINÉ/RÉINITIALISER). */
    private static final int FOOTER_H = 52;

    private void renderTrash(DrawContext ctx, int mx, int my) {
        trashRects.clear();
        trashEls.clear();
        btnRestoreAll[2] = 0;

        List<El> hidden = new ArrayList<>();
        for (El el : els) if (el.canHide() && !el.visible()) hidden.add(el);

        Text title = Text.translatable("harbor.ui.hudedit.trash.title").setStyle(HarborUi.BOLD);

        if (hidden.isEmpty()) {
            // état vide DISCRET : une ligne de texte, surtout pas un bandeau fantôme
            Text empty = Text.translatable("harbor.ui.hudedit.trash.empty").setStyle(HarborUi.FONT);
            ctx.drawText(textRenderer, empty, (width - textRenderer.getWidth(empty)) / 2,
                    height - FOOTER_H - 14, 0x66DCE6F0, false);
            return;
        }

        // mise en page des pastilles : lignes de gauche à droite, retour à la ligne
        int marginX = 10;
        int avail = width - marginX * 2;
        Text restoreAll = Text.translatable("harbor.ui.hudedit.trash.restore_all").setStyle(HarborUi.BOLD);
        int raW = textRenderer.getWidth(restoreAll) + 16;

        List<Integer> rowStart = new ArrayList<>();
        List<Integer> widths = new ArrayList<>();
        int rowW = 0, rows = 1;
        rowStart.add(0);
        for (El el : hidden) {
            int w = textRenderer.getWidth(HarborUi.t(el.label)) + 14;
            widths.add(w);
            if (rowW > 0 && rowW + w > avail) {
                if (rows >= TRASH_ROWS_MAX) break;   // au-delà : « +N » en fin de bande
                rows++;
                rowStart.add(widths.size() - 1);
                rowW = 0;
            }
            rowW += w + PILL_GAP;
        }

        int bandH = 14 + rows * (PILL_H + PILL_GAP) + 2;
        float bx = marginX - 6;
        float by = height - FOOTER_H - bandH;
        float bw = width - (marginX - 6) * 2;

        HarborShaders.rrect(ctx, bx, by, bw, bandH, 7, 0xD00A1218);
        HarborShaders.outline(ctx, bx, by, bw, bandH, 7, 1.1f, 0x33FFFFFF);
        ctx.drawText(textRenderer, title, (int) bx + 8, (int) by + 4, 0x99DCE6F0, false);

        put(btnRestoreAll, bx + bw - raW - 8, by + 2, raW, 13);
        boolean hovRA = hit(btnRestoreAll, mx, my);
        HarborShaders.rrect(ctx, btnRestoreAll[0], btnRestoreAll[1], raW, 13, 6,
                hovRA ? 0xFFFFFBF2 : 0xE0F3EEE3);
        ctx.drawText(textRenderer, restoreAll, (int) btnRestoreAll[0] + 8,
                (int) btnRestoreAll[1] + 3, 0xFF17130E, false);

        long now = Util.getMeasuringTimeMs();
        float px = bx + 8, py = by + 14;
        int row = 0, shown = 0;
        for (int i = 0; i < hidden.size(); i++) {
            El el = hidden.get(i);
            int w = widths.get(i);
            if (px > bx + 8 && px + w > bx + bw - 8) {
                if (row + 1 >= rows) break;
                row++;
                px = bx + 8;
                py += PILL_H + PILL_GAP;
            }
            // petite animation d'arrivée : la pastille monte et se révèle en 220 ms
            float in = MathHelper.clamp((now - el.trashedAt) / 220f, 0f, 1f);
            in = 1 - (1 - in) * (1 - in);
            float ay = py + (1 - in) * 6;
            int alpha = (int) (0xFF * (0.25f + 0.75f * in)) << 24;

            boolean hov = mx >= px && mx <= px + w && my >= ay && my <= ay + PILL_H;
            HarborShaders.rrect(ctx, px, ay, w, PILL_H, 6,
                    (alpha & 0xFF000000) | (hov ? 0x1A2830 : 0x0D181E));
            HarborShaders.outline(ctx, px, ay, w, PILL_H, 6, 1.1f,
                    hov ? 0xB05AE68C : 0x40FFFFFF);
            ctx.drawText(textRenderer, HarborUi.t(el.label), (int) px + 7, (int) ay + 4,
                    (hov ? 0xFF5AE68C : 0xFFDCE6F0), false);

            trashRects.add(new float[]{px, ay, w, PILL_H});
            trashEls.add(el);
            px += w + PILL_GAP;
            shown++;
        }
        if (shown < hidden.size()) {
            Text more = HarborUi.t("+" + (hidden.size() - shown));
            ctx.drawText(textRenderer, more, (int) px + 4, (int) py + 4, 0x99DCE6F0, false);
        }
    }

    private void renderButtons(DrawContext ctx, int mx, int my) {
        Text hint = Text.translatable("harbor.ui.hudedit.hint").setStyle(HarborUi.FONT);
        ctx.drawText(textRenderer, hint, (width - textRenderer.getWidth(hint)) / 2, height - 46,
                0x99DCE6F0, false);

        Text tReset = Text.translatable("harbor.ui.hudedit.reset_all").setStyle(HarborUi.BOLD);
        Text tDone = Text.translatable("harbor.ui.hudedit.done").setStyle(HarborUi.BOLD);
        int wReset = textRenderer.getWidth(tReset) + 24, wDone = textRenderer.getWidth(tDone) + 24;
        int bh = 20, gap = 8;
        int total = wReset + gap + wDone;
        float x0 = width / 2f - total / 2f, y0 = height - 32;

        btnReset[0] = x0; btnReset[1] = y0; btnReset[2] = wReset; btnReset[3] = bh;
        btnDone[0] = x0 + wReset + gap; btnDone[1] = y0; btnDone[2] = wDone; btnDone[3] = bh;

        boolean hovR = hit(btnReset, mx, my), hovD = hit(btnDone, mx, my);
        HarborShaders.rrect(ctx, btnReset[0], btnReset[1], wReset, bh, 10, hovR ? 0xF01A2830 : 0xE00D181E);
        HarborShaders.outline(ctx, btnReset[0], btnReset[1], wReset, bh, 10, 1.1f, 0x90B0483A);
        ctx.drawText(textRenderer, tReset, (int) btnReset[0] + 12, (int) y0 + 6, 0xFFE0A29A, false);

        HarborShaders.rrect(ctx, btnDone[0], btnDone[1], wDone, bh, 10, hovD ? 0xFFFFFBF2 : 0xFFF3EEE3);
        ctx.drawText(textRenderer, tDone, (int) btnDone[0] + 12, (int) y0 + 6, 0xFF17130E, false);
    }

    // ── menu contextuel ───────────────────────────────────────────────
    private static final int MENU_W = 132, ITEM_H = 15;

    private List<Text> menuItems() {
        List<Text> items = new ArrayList<>();
        if (menuEl.canHide()) items.add(Text.translatable(menuEl.visible()
                ? "harbor.ui.hudedit.menu.hide" : "harbor.ui.hudedit.menu.show").setStyle(HarborUi.FONT));
        items.add(Text.translatable("harbor.ui.hudedit.menu.reset").setStyle(HarborUi.FONT));
        if (menuEl.canTint()) items.add(Text.translatable("harbor.ui.hudedit.menu.color").setStyle(HarborUi.FONT));
        return items;
    }

    private float menuHeight(int itemCount) {
        return 6 + itemCount * ITEM_H + (paletteOpen ? 44 : 0);
    }

    private void renderMenu(DrawContext ctx, int mx, int my) {
        List<Text> items = menuItems();
        float mh = menuHeight(items.size());
        float x = MathHelper.clamp(menuX, 2, width - MENU_W - 2);
        float y = MathHelper.clamp(menuY, 2, height - mh - 2);
        menuX = x; menuY = y;

        HarborShaders.rrect(ctx, x + 1, y + 2, MENU_W, mh, 6, 0xB0000000);
        HarborShaders.rrect(ctx, x, y, MENU_W, mh, 6, 0xF60D181E);
        HarborShaders.outline(ctx, x, y, MENU_W, mh, 6, 1.1f, 0x40FFFFFF);

        for (int i = 0; i < items.size(); i++) {
            float iy = y + 3 + i * ITEM_H;
            boolean hov = mx >= x + 2 && mx <= x + MENU_W - 2 && my >= iy && my <= iy + ITEM_H;
            if (hov) HarborShaders.rrect(ctx, x + 3, iy, MENU_W - 6, ITEM_H, 4, 0x2E5AE68C);
            ctx.drawText(textRenderer, items.get(i), (int) x + 8, (int) iy + 4, 0xFFF2E9DA, false);
        }

        if (paletteOpen) {
            float py = y + 3 + items.size() * ITEM_H + 3;
            // « Défaut » + 10 teintes, 16 px, 2 rangées
            for (int i = 0; i <= PALETTE.length; i++) {
                float sx = x + 8 + (i % 6) * 20;
                float sy = py + (i / 6) * 20;
                boolean hov = mx >= sx && mx <= sx + 16 && my >= sy && my <= sy + 16;
                if (i == 0) {   // Défaut : case barrée
                    HarborShaders.rrect(ctx, sx, sy, 16, 16, 4, 0xFF1A242C);
                    HarborShaders.outline(ctx, sx, sy, 16, 16, 4, 1.1f,
                            menuEl.tint() == -1 ? ACCENT : 0x50FFFFFF);
                    ctx.drawText(textRenderer, HarborUi.t("✕"), (int) sx + 5, (int) sy + 4,
                            0x90F2E9DA, false);
                } else {
                    int c = PALETTE[i - 1];
                    HarborShaders.rrect(ctx, sx, sy, 16, 16, 4, 0xFF000000 | c);
                    HarborShaders.outline(ctx, sx, sy, 16, 16, 4, 1.1f,
                            menuEl.tint() == c ? ACCENT : (hov ? 0x90FFFFFF : 0x40FFFFFF));
                }
            }
        }
    }

    /** clic dans le menu ; retourne true si le clic a été consommé. */
    private boolean menuClick(double mx, double my) {
        List<Text> items = menuItems();
        float mh = menuHeight(items.size());
        if (mx < menuX || mx > menuX + MENU_W || my < menuY || my > menuY + mh) {
            menuEl = null; paletteOpen = false;
            return false;   // le clic continue (drag possible ailleurs)
        }
        for (int i = 0; i < items.size(); i++) {
            float iy = menuY + 3 + i * ITEM_H;
            if (my >= iy && my <= iy + ITEM_H) {
                int idx = i;
                boolean hasHide = menuEl.canHide();
                if (hasHide && idx == 0) {           // Supprimer / Restaurer
                    setHidden(menuEl, menuEl.visible());
                    menuEl = null; paletteOpen = false;
                } else if (idx == (hasHide ? 1 : 0)) {   // Réinitialiser
                    menuEl.reset();
                    menuEl = null; paletteOpen = false;
                } else {                              // Couleur ▸ palette
                    paletteOpen = !paletteOpen;
                }
                sfx();
                return true;
            }
        }
        if (paletteOpen) {
            float py = menuY + 3 + items.size() * ITEM_H + 3;
            for (int i = 0; i <= PALETTE.length; i++) {
                float sx = menuX + 8 + (i % 6) * 20;
                float sy = py + (i / 6) * 20;
                if (mx >= sx && mx <= sx + 16 && my >= sy && my <= sy + 16) {
                    menuEl.setTint(i == 0 ? -1 : PALETTE[i - 1]);
                    sfx();
                    return true;
                }
            }
        }
        return true;   // clic dans le fond du menu : consommé
    }

    /** supprimer / restaurer — UNE source de vérité : le flag {@code visible}. */
    private void setHidden(El el, boolean hidden) {
        el.setVisible(!hidden);
        if (hidden) {
            el.trashedAt = Util.getMeasuringTimeMs();
            if (dragEl == el) dragEl = null;
            if (hoverEl == el) hoverEl = null;
            if (selEl == el) selEl = null;
            if (toolbarEl == el) { toolbarEl = null; toolbarShown = false; toolbarRect[2] = 0; }
            el.box = new float[]{0, 0, 0, 0};
        }
    }

    // ── entrées ───────────────────────────────────────────────────────
    private El elAt(double mx, double my) {
        for (int i = els.size() - 1; i >= 0; i--) {
            El el = els.get(i);
            if (!el.visible()) continue;
            float[] b = el.box;
            if (b[2] <= 0 || b[3] <= 0) continue;
            if (mx >= b[0] - 2 && mx <= b[0] + b[2] + 2 && my >= b[1] - 2 && my <= b[1] + b[3] + 2)
                return el;
        }
        return null;
    }

    private static boolean hit(float[] b, double mx, double my) {
        return b[2] > 0 && mx >= b[0] && mx <= b[0] + b[2] && my >= b[1] && my <= b[1] + b[3];
    }

    /** applique un cran d'échelle (±0,05) en restant sur la grille des centièmes. */
    private void bumpScale(El el, int steps) {
        if (!el.canScale()) return;
        int cur = Math.round(el.scale() * 100f);
        int next = Math.round((cur + steps * SCALE_STEP) / (float) SCALE_STEP) * SCALE_STEP;
        el.setScale(HudOptions.clampScale(next / 100.0));
        tipEl = el;
        tipUntil = Util.getMeasuringTimeMs() + 900;
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (menuEl != null && button == 0) {
            if (menuClick(mx, my)) return true;
        }
        if (button == 0) {
            // 1) barre d'outils du HUD ACTIF, testée EN PREMIER : un clic sur un
            //    bouton ne déclenche donc jamais de drag, et elle reste cliquable
            //    même quand la souris a quitté la boîte du HUD.
            if (toolbarShown && toolbarEl != null) {
                if (hit(btnMinus, mx, my)) { selEl = toolbarEl; bumpScale(toolbarEl, -1); sfx(); return true; }
                if (hit(btnPlus, mx, my)) { selEl = toolbarEl; bumpScale(toolbarEl, +1); sfx(); return true; }
                if (hit(btnClose, mx, my)) { setHidden(toolbarEl, true); sfx(); return true; }
            }
            // 2) tiroir : « Tout restaurer », puis les pastilles
            if (hit(btnRestoreAll, mx, my)) {
                for (El el : els) if (el.canHide() && !el.visible()) el.setVisible(true);
                sfx();
                return true;
            }
            for (int i = 0; i < trashRects.size(); i++) {
                if (hit(trashRects.get(i), mx, my)) {
                    El el = trashEls.get(i);
                    el.setVisible(true);           // restauré à sa dernière position connue
                    selEl = el;                    // …et sélectionné : sa barre est là tout de suite
                    // …et immédiatement saisissable : glisser depuis le tiroir place
                    // le HUD d'un seul geste (la boîte sera connue à la frame suivante).
                    if (el.canDrag()) { dragEl = el; dragFromTrash = true; }
                    sfx();
                    return true;
                }
            }
            // 3) boutons de bas de page
            if (hit(btnDone, mx, my)) { sfx(); close(); return true; }
            if (hit(btnReset, mx, my)) {
                for (El el : els) el.reset();
                sfx();
                return true;
            }
            // 4) saisie d'un HUD : clic = SÉLECTION, clic-glissé = déplacement
            El el = elAt(mx, my);
            if (el != null) {
                selEl = el;
                if (el.canDrag()) {
                    dragEl = el;
                    dragFromTrash = false;
                    grabX = (float) mx - el.box[0];
                    grabY = (float) my - el.box[1];
                }
                return true;   // élément monde (canDrag == false) : sélection seule
            }
            // clic dans la bande vide entre la boîte et sa barre : on ne désélectionne pas
            if (inToolbarZone(mx, my)) return true;
            selEl = null;      // clic dans le vide : plus rien de sélectionné
        } else if (button == 1) {
            El el = elAt(mx, my);
            if (el == null) {              // clic droit sur une pastille du tiroir
                for (int i = 0; i < trashRects.size(); i++) {
                    if (hit(trashRects.get(i), mx, my)) { el = trashEls.get(i); break; }
                }
            }
            if (el != null) {
                menuEl = el;
                menuX = (float) mx;
                menuY = (float) my;
                paletteOpen = false;
                sfx();
                return true;
            }
            menuEl = null; paletteOpen = false;
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (dragEl != null && button == 0) {
            if (dragFromTrash) {
                // la boîte n'est connue qu'après le premier aperçu : on centre alors
                if (dragEl.box[2] <= 0) return true;
                grabX = dragEl.box[2] / 2f;
                grabY = dragEl.box[3] / 2f;
                dragFromTrash = false;
            }
            dragEl.dragTo((float) mx - grabX, (float) my - grabY);
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (dragEl != null && button == 0) {
            dragEl = null;
            dragFromTrash = false;
            return true;
        }
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double hx, double vy) {
        El el = elAt(mx, my);
        if (el == null && inToolbarZone(mx, my)) el = toolbarEl;
        if (el != null && el.canScale() && vy != 0) {
            bumpScale(el, vy > 0 ? 1 : -1);
            return true;
        }
        return false;
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        // raccourcis + / − : le HUD SÉLECTIONNÉ d'abord, sinon celui sous la souris
        if (key == GLFW.GLFW_KEY_EQUAL || key == GLFW.GLFW_KEY_KP_ADD) {
            El el = target();
            if (el != null) { bumpScale(el, +1); sfx(); return true; }
        }
        if (key == GLFW.GLFW_KEY_MINUS || key == GLFW.GLFW_KEY_KP_SUBTRACT) {
            El el = target();
            if (el != null) { bumpScale(el, -1); sfx(); return true; }
        }
        return super.keyPressed(key, scan, mods);
    }

    /** cible des raccourcis clavier : la sélection, à défaut le HUD sous la souris. */
    private El target() {
        if (selEl != null && selEl.visible()) return selEl;
        return elAt(mouseX, mouseY);
    }

    @Override
    public void close() {
        // Échap comme TERMINÉ : on sauvegarde toujours
        HudOptions.save();
        ChatLayout.save();
        MinecraftClient c = client != null ? client : MinecraftClient.getInstance();
        c.setScreen(parent);
    }

    @Override
    public void removed() {
        HudOptions.save();
        ChatLayout.save();
    }

    private void sfx() {
        if (client != null && client.player != null) {
            client.player.playSound(gg.echelon.harbor.HarborSounds.UI_SELECT, 0.4f, 1.1f);
        }
    }

    @Override public boolean shouldPause() { return false; }
}
