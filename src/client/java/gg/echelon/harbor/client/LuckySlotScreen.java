package gg.echelon.harbor.client;

import gg.echelon.harbor.game.JobLucky;
import gg.echelon.harbor.game.Jobs;
import gg.echelon.harbor.game.LuckyDrift;
import gg.echelon.harbor.network.LuckySpinPayload;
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
 * LA MACHINE À SOUS DU LUCKY BLOCK — révélation animée de l'issue.
 *
 * <h2>Ce que cet écran N'EST PAS</h2>
 * Il ne tire rien, ne mise rien, ne dépense rien. L'issue arrive déjà tirée du
 * serveur ({@link LuckySpinPayload}) ; les rouleaux sont un habillage qui
 * <b>atterrit</b> dessus. Aucun bouton de relance, aucune monnaie, aucune cote
 * améliorable : rigoureusement zéro pay2win, c'est un tirage gratuit mis en
 * scène. Fermer l'écran n'annule rien — le serveur applique l'effet de son
 * côté, sur son propre minuteur.
 *
 * <h2>Coordonnées (MESURÉES dans luckyblock.png, pas devinées)</h2>
 * <pre>
 *   canvas       2950 x 1960
 *   cadre        x 521..2388   y 424..1666    (1868 x 1243)
 *   rouleau 1    x 729..1186 |  rouleau 2  x 1211..1668 |  rouleau 3  x 1693..2150
 *   rouleaux     y 604..1521   (h 918, largeur 458, pas 482, gouttière 24)
 *   wordmark     x 960..1990   y 268..680     (déborde AU-DESSUS du cadre)
 * </pre>
 * Le wordmark « LUCKYBLOCK » chevauche le haut des rouleaux : il est donc
 * <b>re-blitté EN DERNIER</b> (bug déjà vécu sur le logo raft, les kits et les
 * donjons — sans ça les symboles passent par-dessus le graffiti).
 */
public class LuckySlotScreen extends Screen {

    private static final Identifier TEX =
            Identifier.of("harbor", "textures/gui/luckyblock/luckyblock.png");

    // ── géométrie relevée au pixel dans le PNG ──
    private static final int IMG_W = 2950, IMG_H = 1960;
    private static final int REEL_Y = 604, REEL_H = 918, REEL_W = 458;
    private static final int[] REEL_X = {729, 1211, 1693};
    private static final int WM_X = 960, WM_Y = 268, WM_W = 1030, WM_H = 412;

    // ── palette officielle de l'asset ──
    private static final int OUTLINE = 0xFF4A2E1B;
    private static final int GOLD_HI = 0xFFFFD492;
    private static final int GOLD = 0xFFFFC94D;
    private static final int BROWN_SH = 0xFF925B30;

    // ── minutage : rouleaux gauche → centre → droite, puis révélation ──
    private static final float[] STOP_MS = {1500f, 2300f, 3100f};
    private static final float REVEAL_MS = 3400f;
    /** cellules parcourues par rouleau (plus on va à droite, plus il tourne). */
    private static final int[] TOTAL = {30, 38, 46};
    private static final int STRIP = 24;

    /**
     * COULEUR D'ACCENT PAR MÉTIER — le liseré de la ligne gagnante et le nom de
     * l'issue s'y teintent. C'est le seul « thème » : rien d'autre ne change,
     * l'écran, le cadre et le minutage restent ceux du lucky block doré.
     */
    private static final int[] JOB_ACCENT = {
            0xFF8FD3FF,   // MINEUR      — bleu diamant
            0xFF8FE38F,   // BÛCHERON    — vert canopée
            0xFFE28A5A,   // CHASSEUR    — cuir fauve
            0xFF57C7D9,   // PÊCHEUR     — cyan lagon
            0xFFFFC94D,   // AGRICULTEUR — blé doré
    };

    private final int outcome;
    private final int spinMs;
    private final boolean good, troll;
    /** -1 = lucky block doré · 0-4 = métier (table {@link JobLucky}). */
    private final int job;
    /** couleur du liseré et du nom : dorée pour le classique, thème du métier sinon. */
    private final int accent;

    /** bandes pré-allouées : AUCUNE allocation pendant le rendu. */
    private final ItemStack[][] strip = new ItemStack[3][STRIP];
    private final Text nameText, kindText, hintText, catalogText;

    private long openedAt;
    private final boolean[] stopped = new boolean[3];
    private boolean revealed;
    private long lastClickMs;
    /** le joueur a touché au bouton catalogue : on annule la fermeture auto. */
    private boolean sticky;

    // ── bouton « Catalogue », dans la bande dorée EN HAUT À GAUCHE du cadre.
    // x 600..930 : à gauche du wordmark (dont l'encre commence à x=963), donc
    // jamais recouvert par la passe 4 qui re-blitte le graffiti. ──
    private static final int BTN_X = 600, BTN_Y = 498, BTN_W = 330, BTN_H = 70;
    private int btnX, btnY, btnW, btnH;

    public LuckySlotScreen(LuckySpinPayload p) {
        super(Text.literal("Lucky Block"));

        // BORNE : un octet corrompu / une désync de version ne doit pas faire
        // sauter l'écran sur JOB_ACCENT[9] ni sur NAMES[42]
        int j = p.job();
        this.job = (j >= 0 && j < Jobs.Job.values().length) ? j : -1;
        int count = job < 0 ? LuckyDrift.COUNT : JobLucky.COUNT;
        int o = p.outcome() & 0xFF;
        this.outcome = (o >= 0 && o < count) ? o : count - 1;
        this.spinMs = Math.max(1200, p.spinMs());

        if (job < 0) {
            this.good = LuckyDrift.isGood(outcome);
            this.troll = LuckyDrift.isTroll(outcome);
            this.accent = GOLD;
        } else {
            // tables de métier : 0 jackpot · 1 métier · 2 richesse · 3 clin d'œil.
            // Rien de « mauvais » ici — le clin d'œil est le seul lot rigolo, et
            // il livre toujours une consolation : jamais de verdict rouge.
            int cat = JobLucky.category(outcome);
            this.good = cat == 0;
            this.troll = cat == 3;
            this.accent = JOB_ACCENT[job];
        }

        Item win = icon(outcome);
        java.util.Random rnd = new java.util.Random(outcome * 31L + 7L);
        for (int r = 0; r < 3; r++) {
            for (int i = 0; i < STRIP; i++) {
                // symboles de remplissage : d'autres issues, pour que la bande
                // ait l'air d'un vrai rouleau et pas d'une répétition
                strip[r][i] = new ItemStack(icon(rnd.nextInt(count)));
            }
            strip[r][Math.floorMod(TOTAL[r], STRIP)] = new ItemStack(win);   // la case gagnante
        }

        String label = job < 0
                ? (troll ? "troll" : good ? "JACKPOT" : "ÇA PIQUE")
                : switch (JobLucky.category(outcome)) {
                    case 0 -> "JACKPOT";
                    case 2 -> "richesse";
                    case 3 -> "clin d'œil";
                    default -> Jobs.displayName(Jobs.Job.values()[job]).toUpperCase(
                            java.util.Locale.FRANCE);
                };

        this.nameText = HarborUi.bold(HarborUi.t(job < 0
                ? LuckyDrift.NAMES[outcome] : JobLucky.NAMES[job][outcome]));
        this.kindText = HarborUi.t(label);
        this.hintText = HarborUi.t("La récompense est déjà à toi — tu peux fermer.");
        this.catalogText = HarborUi.t("Catalogue");
    }

    /** symbole d'une issue — table du métier si on en a un, table dorée sinon. */
    private Item icon(int o) {
        return job < 0 ? LuckyDrift.icon(o) : JobLucky.icon(Jobs.Job.values()[job], o);
    }

    /** rectangle écran du bouton catalogue — recalculé en place, zéro allocation. */
    private void catalogRect() {
        float s = Math.min(0.84f * height / IMG_H, 0.90f * width / IMG_W);
        int dx = (width - (int) (IMG_W * s)) / 2, dy = (height - (int) (IMG_H * s)) / 2;
        btnX = dx + (int) (BTN_X * s);
        btnY = dy + (int) (BTN_Y * s);
        btnW = (int) (BTN_W * s);
        btnH = Math.max(12, (int) (BTN_H * s));
    }

    @Override protected void init() { if (openedAt == 0) openedAt = Util.getMeasuringTimeMs(); }
    @Override public boolean shouldPause() { return false; }   // le serveur doit continuer à tourner
    @Override public void renderBackground(DrawContext ctx, int mx, int my, float delta) { }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        long now = Util.getMeasuringTimeMs();
        float t = now - openedAt;

        // ── voile sombre progressif ──
        float fade = MathHelper.clamp(t / 150f, 0f, 1f);
        ctx.fill(0, 0, width, height, ((int) (fade * 0xC0) << 24));

        // règle d'échelle PARTAGÉE de tous les écrans du mod
        float s = Math.min(0.84f * height / IMG_H, 0.90f * width / IMG_W);
        int dw = (int) (IMG_W * s), dh = (int) (IMG_H * s);
        int dx = (width - dw) / 2, dy = (height - dh) / 2;

        // ═══ PASSE 1 — formes / textures ═══
        ctx.drawTexture(TEX, dx, dy, dw, dh, 0, 0, IMG_W, IMG_H, IMG_W, IMG_H);
        ctx.draw();

        // ═══ PASSE 2 — les items des rouleaux ═══
        for (int r = 0; r < 3; r++) renderReel(ctx, r, t, s, dx, dy, now);
        ctx.draw();

        // ═══ PASSE 3 — liseré de la ligne gagnante (au-dessus des items) ═══
        for (int r = 0; r < 3; r++) {
            if (t < STOP_MS[r]) continue;
            int rx = dx + (int) (REEL_X[r] * s), ry = dy + (int) (REEL_Y * s);
            int rw = (int) (REEL_W * s), rh = (int) (REEL_H * s);
            int cellH = rh / 3;
            float glow = MathHelper.clamp((t - STOP_MS[r]) / 260f, 0f, 1f);
            int a = (int) (0x55 * (1f - 0.45f * glow));
            HarborShaders.rrect(ctx, rx + 2, ry + cellH, rw - 4, cellH,
                    Math.max(2, cellH / 6f), (a << 24) | (accent & 0xFFFFFF));
        }
        ctx.draw();

        // ═══ PASSE 3bis — bouton « Catalogue » (SEULEMENT une fois révélé) ═══
        // avant la révélation il n'apparaît pas : on ne donne aucune occasion de
        // quitter les rouleaux pour aller lire la table pendant que ça tourne.
        if (t >= REVEAL_MS) {
            catalogRect();
            boolean hover = mouseX >= btnX && mouseX <= btnX + btnW
                    && mouseY >= btnY && mouseY <= btnY + btnH;
            if (hover) sticky = true;                 // la fermeture auto est annulée
            HarborShaders.rrect(ctx, btnX, btnY, btnW, btnH, btnH / 2f,
                    hover ? 0xFF6A4326 : OUTLINE);
            ctx.draw();
            ctx.drawText(textRenderer, catalogText,
                    btnX + btnW / 2 - textRenderer.getWidth(catalogText) / 2,
                    btnY + (btnH - textRenderer.fontHeight) / 2, GOLD_HI, false);
            ctx.draw();
        }

        // ═══ PASSE 4 — LE WORDMARK, RE-BLITTÉ EN DERNIER ═══
        // il déborde au-dessus du cadre ET mord sur le haut des rouleaux :
        // sans cette passe, les symboles qui défilent passent devant le graffiti
        int wx = dx + (int) (WM_X * s), wy = dy + (int) (WM_Y * s);
        int ww = (int) (WM_W * s), wh = (int) (WM_H * s);
        ctx.drawTexture(TEX, wx, wy, ww, wh, WM_X, WM_Y, WM_W, WM_H, IMG_W, IMG_H);
        ctx.draw();

        // ═══ PASSE 5 — texte ═══
        renderCaption(ctx, t, s, dx, dy);

        sounds(t, now);
    }

    /** un rouleau : bande d'items défilante, découpée au scissor. */
    private void renderReel(DrawContext ctx, int r, float t, float s, int dx, int dy, long now) {
        int rx = dx + (int) (REEL_X[r] * s), ry = dy + (int) (REEL_Y * s);
        int rw = (int) (REEL_W * s), rh = (int) (REEL_H * s);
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
            Text spin = HarborUi.t("· · ·");
            ctx.drawText(textRenderer, spin, width / 2 - textRenderer.getWidth(spin) / 2,
                    dy + (int) ((REEL_Y + REEL_H + 60) * s), 0x88FFD492, false);
            return;
        }
        float e = MathHelper.clamp((t - REVEAL_MS) / 280f, 0f, 1f);
        float pop = 1f + 0.35f * (1f - e) * (1f - e);
        int color = job >= 0
                ? (troll ? 0xFFD9C7A8 : accent)                       // métier : jamais de rouge
                : (troll ? 0xFFD9C7A8 : good ? 0xFFFFC94D : 0xFFE2703A);
        int y = dy + (int) ((REEL_Y + REEL_H + 40) * s);

        ctx.getMatrices().push();
        ctx.getMatrices().translate(width / 2f, y, 0);
        ctx.getMatrices().scale(1.9f * pop, 1.9f * pop, 1f);
        ctx.drawText(textRenderer, nameText, -textRenderer.getWidth(nameText) / 2, 0, color, true);
        ctx.getMatrices().pop();

        int y2 = y + (int) (textRenderer.fontHeight * 2.3f);
        ctx.drawText(textRenderer, kindText, width / 2 - textRenderer.getWidth(kindText) / 2, y2,
                troll ? 0x99D9C7A8
                        : job >= 0 ? (0xBB000000 | (accent & 0xFFFFFF))
                        : good ? 0xCC8FE388 : 0xCCE2703A, false);
        ctx.drawText(textRenderer, hintText, width / 2 - textRenderer.getWidth(hintText) / 2,
                y2 + textRenderer.fontHeight + 3, 0x66FFD492, false);
    }

    /** cliquetis pendant la rotation, clac à chaque arrêt, verdict à la fin. */
    private void sounds(float t, long now) {
        if (t < STOP_MS[2] && now - lastClickMs > 75) {
            lastClickMs = now;
            sfx(SoundEvents.BLOCK_NOTE_BLOCK_HAT.value(), 1.5f, 0.28f);
        }
        for (int r = 0; r < 3; r++) {
            if (stopped[r] || t < STOP_MS[r]) continue;
            stopped[r] = true;
            sfx(SoundEvents.BLOCK_NOTE_BLOCK_BASS.value(), 0.9f + r * 0.25f, 0.85f);
            sfx(SoundEvents.UI_BUTTON_CLICK.value(), 0.7f + r * 0.2f, 0.5f);
        }
        if (!revealed && t >= REVEAL_MS) {
            revealed = true;
            if (troll) {
                sfx(SoundEvents.BLOCK_NOTE_BLOCK_BASS.value(), 0.55f, 1f);
            } else if (good) {
                sfx(SoundEvents.ENTITY_PLAYER_LEVELUP, 1.5f, 1f);
                sfx(SoundEvents.BLOCK_NOTE_BLOCK_CHIME.value(), 1.9f, 0.9f);
            } else if (job >= 0) {
                // table de métier : aucune issue « mauvaise » — jamais le son de
                // malédiction du bloc doré, ce serait mentir sur la récompense.
                sfx(SoundEvents.BLOCK_NOTE_BLOCK_CHIME.value(), 1.6f, 0.85f);
            } else {
                sfx(SoundEvents.ENTITY_ELDER_GUARDIAN_CURSE, 1.2f, 0.8f);
            }
        }
        // on rend la main tout seul : l'écran n'est pas un piège. Sauf si le
        // joueur vise le bouton catalogue — lui claquer l'écran au nez pendant
        // qu'il tend la souris serait pire que le piège.
        if (!sticky && t > spinMs + 2600f && client != null) client.setScreen(null);
    }

    /**
     * SECONDE ENTRÉE DU CATALOGUE — juste après un tirage. On ouvre avec les
     * poids déjà connus du client (ceux du serveur s'il en a reçu, la table
     * locale sinon) : pas d'aller-retour réseau pour un écran de consultation.
     */
    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (revealed) {
            catalogRect();
            if (mx >= btnX && mx <= btnX + btnW && my >= btnY && my <= btnY + btnH) {
                sfx(SoundEvents.UI_BUTTON_CLICK.value(), 1.4f, 0.5f);
                if (client != null)
                    client.setScreen(new LuckyCatalogScreen(
                            LuckyCatalogScreen.knownWeights(),
                            LuckyCatalogScreen.knownJobWeights(),
                            (byte) (job + 1)));       // -1 → onglet 0 (classique)
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    private void sfx(SoundEvent e, float pitch, float vol) {
        if (client != null && client.player != null) client.player.playSound(e, vol, pitch);
    }
}
