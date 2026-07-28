package gg.echelon.harbor.client;

import gg.echelon.harbor.game.NitroLucky;
import gg.echelon.harbor.network.NitroSpinPayload;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.sound.SoundEvent;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

/**
 * LA MACHINE À SOUS <b>NITRO</b> — révélation animée de l'issue, sur
 * <b>CINQ</b> rouleaux (le lucky block doré n'en a que trois).
 *
 * <h2>Ce que cet écran N'EST PAS</h2>
 * Il ne tire rien, ne mise rien, ne dépense rien. L'issue arrive déjà tirée du
 * serveur ({@link NitroSpinPayload}) ; les rouleaux sont un habillage qui
 * <b>atterrit</b> dessus. Fermer l'écran, mourir ou se déconnecter n'annule
 * rien — le serveur applique l'effet sur son propre minuteur
 * ({@code NitroLucky.PENDING}).
 *
 * <h2>Coordonnées (MESURÉES dans nitroluckyblock.png, pas devinées)</h2>
 * <pre>
 *   canvas        2950 x 1960
 *   cadre         x  263..2780   y 424..1666   (2518 x 1243)
 *   bande rouleaux            y 604..1521      (h 918)
 *   rouleau 1  x  524.. 923  (w 400)     rouleau 2  x  944..1314  (w 371)
 *   rouleau 3  x 1335..1734  (w 400)     rouleau 4  x 1755..2125  (w 371)
 *   rouleau 5  x 2146..2514  (w 369)
 *   gouttières  20 px · pas alterné 420 / 391 (l'asset est dessiné à la main,
 *               on ne « régularise » donc PAS : chaque rouleau a son X et son W)
 *   wordmark      x 1164..1925  y 234..423 au-dessus du cadre, et il MORD sur
 *                 le haut des rouleaux jusqu'à y ≈ 658 (le violet du graffiti
 *                 y est mesuré) → bande re-blittée 1160..1930 / 232..668
 * </pre>
 * Le mot-symbole « LUCKYBLOCK NITRO » déborde au-dessus du cadre ET recouvre
 * le sommet du rouleau central : il est donc <b>re-blitté EN DERNIER</b> (bug
 * déjà vécu sur le logo raft, les kits et les donjons — sans ça les symboles
 * qui défilent passent par-dessus le graffiti).
 */
public class NitroSlotScreen extends Screen {

    private static final Identifier TEX =
            Identifier.of("harbor", "textures/gui/luckyblock/nitroluckyblock.png");

    // ── géométrie relevée au pixel dans le PNG ──
    private static final int IMG_W = 2950, IMG_H = 1960;
    private static final int REEL_Y = 604, REEL_H = 918;
    private static final int[] REEL_X = {524, 944, 1335, 1755, 2146};
    private static final int[] REEL_W = {400, 371, 400, 371, 369};
    private static final int WM_X = 1160, WM_Y = 232, WM_W = 770, WM_H = 436;

    private static final int REELS = 5;

    // ── palette officielle de l'asset (échantillonnée) ──
    private static final int VESPER = 0xFF8B49A5;   // violet clair dérivé de #662C7B
    private static final int GOLD = 0xFFFEB545;
    private static final int GOLD_HI = 0xFFFFD492;
    private static final int INDIGO = 0xFF391C4F;

    // ── minutage : arrêt gauche → droite, puis révélation ──
    private static final float[] STOP_MS = {1500f, 2200f, 2900f, 3600f, 4300f};
    private static final float REVEAL_MS = 4600f;
    /** cellules parcourues par rouleau (plus on va à droite, plus il tourne). */
    private static final int[] TOTAL = {30, 38, 46, 54, 62};
    private static final int STRIP = 24;

    private final int outcome;
    private final int spinMs;
    private final int category;

    /** bandes pré-allouées : AUCUNE allocation pendant le rendu. */
    private final ItemStack[][] strip = new ItemStack[REELS][STRIP];
    private final Text nameText, kindText, hintText;

    private long openedAt;
    private final boolean[] stopped = new boolean[REELS];
    private boolean revealed;
    private long lastClickMs;

    public NitroSlotScreen(NitroSpinPayload p) {
        super(Text.literal("Lucky Block Nitro"));
        int o = p.outcome() & 0xFF;
        // BORNE : un octet corrompu / une désync de version ne doit pas faire
        // sauter l'écran sur NAMES[42]
        this.outcome = (o >= 0 && o < NitroLucky.COUNT) ? o : NitroLucky.COUNT - 1;
        this.spinMs = Math.max(1200, p.spinMs());
        this.category = NitroLucky.category(outcome);

        Item win = NitroLucky.icon(outcome);
        java.util.Random rnd = new java.util.Random(outcome * 31L + 7L);
        for (int r = 0; r < REELS; r++) {
            for (int i = 0; i < STRIP; i++) {
                // symboles de remplissage : d'autres issues, pour que la bande
                // ait l'air d'un vrai rouleau et pas d'une répétition
                strip[r][i] = new ItemStack(NitroLucky.icon(rnd.nextInt(NitroLucky.COUNT)));
            }
            strip[r][Math.floorMod(TOTAL[r], STRIP)] = new ItemStack(win);   // la case gagnante
        }

        this.nameText = HarborUi.bold(HarborUi.t(NitroLucky.NAMES[outcome]));
        this.kindText = HarborUi.t(switch (category) {
            case 0 -> "★ LÉGENDAIRE";
            case 1 -> "PRESTIGE";
            case 2 -> "CONFORT";
            case 3 -> "RICHESSE";
            default -> "clin d'œil";
        });
        this.hintText = HarborUi.t("La récompense est déjà à toi — tu peux fermer.");
    }

    @Override protected void init() { if (openedAt == 0) openedAt = Util.getMeasuringTimeMs(); }
    @Override public boolean shouldPause() { return false; }   // le serveur doit continuer à tourner
    @Override public void renderBackground(DrawContext ctx, int mx, int my, float delta) { }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        long now = Util.getMeasuringTimeMs();
        float t = now - openedAt;

        // ── voile sombre progressif, teinté indigo (thème Nitro) ──
        float fade = MathHelper.clamp(t / 150f, 0f, 1f);
        ctx.fill(0, 0, width, height, ((int) (fade * 0xC8) << 24) | (INDIGO & 0xFFFFFF));

        // règle d'échelle PARTAGÉE de tous les écrans du mod
        float s = Math.min(0.84f * height / IMG_H, 0.90f * width / IMG_W);
        int dw = (int) (IMG_W * s), dh = (int) (IMG_H * s);
        int dx = (width - dw) / 2, dy = (height - dh) / 2;

        // ═══ PASSE 1 — formes / textures ═══
        ctx.drawTexture(TEX, dx, dy, dw, dh, 0, 0, IMG_W, IMG_H, IMG_W, IMG_H);
        ctx.draw();

        // ═══ PASSE 2 — les items des cinq rouleaux ═══
        for (int r = 0; r < REELS; r++) renderReel(ctx, r, t, s, dx, dy);
        ctx.draw();

        // ═══ PASSE 3 — liseré de la ligne gagnante (au-dessus des items) ═══
        for (int r = 0; r < REELS; r++) {
            if (t < STOP_MS[r]) continue;
            int rx = dx + (int) (REEL_X[r] * s), ry = dy + (int) (REEL_Y * s);
            int rw = (int) (REEL_W[r] * s), rh = (int) (REEL_H * s);
            int cellH = rh / 3;
            float glow = MathHelper.clamp((t - STOP_MS[r]) / 260f, 0f, 1f);
            int a = (int) (0x66 * (1f - 0.45f * glow));
            HarborShaders.rrect(ctx, rx + 2, ry + cellH, rw - 4, cellH,
                    Math.max(2, cellH / 6f), (a << 24) | (VESPER & 0xFFFFFF));
        }
        ctx.draw();

        // ═══ PASSE 4 — LE WORDMARK, RE-BLITTÉ EN DERNIER ═══
        // « LUCKYBLOCK NITRO » déborde au-dessus du cadre ET mord sur le haut
        // des rouleaux : sans cette passe, les symboles passent devant le
        // graffiti. Règle du projet, bug déjà vécu plusieurs fois.
        int wx = dx + (int) (WM_X * s), wy = dy + (int) (WM_Y * s);
        int ww = (int) (WM_W * s), wh = (int) (WM_H * s);
        ctx.drawTexture(TEX, wx, wy, ww, wh, WM_X, WM_Y, WM_W, WM_H, IMG_W, IMG_H);
        ctx.draw();

        // ═══ PASSE 5 — texte ═══
        renderCaption(ctx, t, s, dx, dy);

        sounds(t, now);
    }

    /** un rouleau : bande d'items défilante, découpée au scissor. */
    private void renderReel(DrawContext ctx, int r, float t, float s, int dx, int dy) {
        int rx = dx + (int) (REEL_X[r] * s), ry = dy + (int) (REEL_Y * s);
        int rw = (int) (REEL_W[r] * s), rh = (int) (REEL_H * s);
        if (rw <= 0 || rh <= 0) return;
        int cellH = rh / 3;

        float pos = cellPos(r, t);
        int base = MathHelper.floor(pos);
        float frac = pos - base;

        float icon = cellH * 0.60f / 16f;   // les items sont dessinés en 16x16

        ctx.enableScissor(rx, ry, rx + rw, ry + rh);
        for (int k = -1; k <= 2; k++) {
            ItemStack st = strip[r][Math.floorMod(base + k, STRIP)];
            float cy = ry + (k + 1) * cellH - frac * cellH + cellH / 2f;
            float cx = rx + rw / 2f;
            ctx.getMatrices().push();
            ctx.getMatrices().translate(cx - 8f * icon, cy - 8f * icon, 0);
            ctx.getMatrices().scale(icon, icon, 1f);
            ctx.drawItem(st, 0, 0);
            ctx.getMatrices().pop();
        }
        ctx.disableScissor();
    }

    /**
     * position du rouleau, en cellules. Décélération cubique jusqu'à l'arrêt,
     * puis petit rebond amorti — la case gagnante est pile au centre quand
     * {@code pos == TOTAL[r]}.
     */
    private float cellPos(int r, float t) {
        float stop = STOP_MS[r];
        if (t >= stop) {
            float b = (t - stop) / 1000f;
            if (b < 0.30f) {
                float damp = 1f - b / 0.30f;
                return TOTAL[r] + 0.20f * MathHelper.sin(b * 42f) * damp * damp;
            }
            return TOTAL[r];
        }
        float p = MathHelper.clamp(t / stop, 0f, 1f);
        float eased = 1f - (1f - p) * (1f - p) * (1f - p);
        return eased * TOTAL[r];
    }

    /** nom de l'issue + catégorie, sous le cadre, en fondu-zoom à la révélation. */
    private void renderCaption(DrawContext ctx, float t, float s, int dx, int dy) {
        if (t < REVEAL_MS) {
            Text spin = HarborUi.t("· · · · ·");
            ctx.drawText(textRenderer, spin, width / 2 - textRenderer.getWidth(spin) / 2,
                    dy + (int) ((REEL_Y + REEL_H + 60) * s), 0x99C39BE0, false);
            return;
        }
        float e = MathHelper.clamp((t - REVEAL_MS) / 280f, 0f, 1f);
        float pop = 1f + 0.35f * (1f - e) * (1f - e);
        int color = switch (category) {
            case 0 -> GOLD;
            case 1 -> 0xFFC39BE0;
            case 2 -> 0xFF8FD8E6;
            case 3 -> GOLD_HI;
            default -> 0xFFD9C7E8;
        };
        int y = dy + (int) ((REEL_Y + REEL_H + 40) * s);

        ctx.getMatrices().push();
        ctx.getMatrices().translate(width / 2f, y, 0);
        ctx.getMatrices().scale(1.9f * pop, 1.9f * pop, 1f);
        ctx.drawText(textRenderer, nameText, -textRenderer.getWidth(nameText) / 2, 0, color, true);
        ctx.getMatrices().pop();

        int y2 = y + (int) (textRenderer.fontHeight * 2.3f);
        ctx.drawText(textRenderer, kindText, width / 2 - textRenderer.getWidth(kindText) / 2, y2,
                category == 0 ? 0xCCFEB545 : 0xCCC39BE0, false);
        ctx.drawText(textRenderer, hintText, width / 2 - textRenderer.getWidth(hintText) / 2,
                y2 + textRenderer.fontHeight + 3, 0x66C39BE0, false);
    }

    /** cliquetis pendant la rotation, clac à chaque arrêt, verdict à la fin. */
    private void sounds(float t, long now) {
        if (t < STOP_MS[REELS - 1] && now - lastClickMs > 75) {
            lastClickMs = now;
            sfx(SoundEvents.BLOCK_AMETHYST_BLOCK_HIT, 1.6f, 0.22f);
        }
        for (int r = 0; r < REELS; r++) {
            if (stopped[r] || t < STOP_MS[r]) continue;
            stopped[r] = true;
            // un son DISTINCT par rouleau : la gamme monte de gauche à droite
            sfx(SoundEvents.BLOCK_NOTE_BLOCK_BASS.value(), 0.75f + r * 0.22f, 0.85f);
            sfx(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, 0.9f + r * 0.18f, 0.55f);
        }
        if (!revealed && t >= REVEAL_MS) {
            revealed = true;
            if (category == 0) {
                sfx(SoundEvents.BLOCK_BEACON_POWER_SELECT, 1.4f, 1f);
                sfx(SoundEvents.ENTITY_PLAYER_LEVELUP, 1.6f, 1f);
                sfx(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, 2f, 1f);
            } else if (category == 4) {
                sfx(SoundEvents.BLOCK_NOTE_BLOCK_BIT.value(), 1.3f, 0.8f);
            } else {
                sfx(SoundEvents.ENTITY_PLAYER_LEVELUP, 1.4f, 0.9f);
                sfx(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, 1.8f, 0.8f);
            }
        }
        // on rend la main tout seul : l'écran n'est pas un piège
        if (t > spinMs + 2600f && client != null) client.setScreen(null);
    }

    private void sfx(SoundEvent e, float pitch, float vol) {
        if (client != null && client.player != null) client.player.playSound(e, vol, pitch);
    }
}
