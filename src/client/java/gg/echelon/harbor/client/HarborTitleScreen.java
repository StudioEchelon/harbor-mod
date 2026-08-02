package gg.echelon.harbor.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.world.SelectWorldScreen;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;

import java.util.Random;

/**
 * MENU PRINCIPAL HARBOR — composition « L'ÉCUSSON ».
 *
 * <p><b>Rupture avec la v1</b> : l'ancien menu était un bandeau vertical plein
 * hauteur ancré à gauche (« le quai ») — un parti pris jugé pauvre. Ici la
 * composition est <b>centrée et hiérarchisée en deux temps</b> : en haut, le
 * blason Harbor fourni par la direction ({@code crest_full.png} — navire,
 * boussole, drapeau, mot-symbole) en HERO ART, grand, net, jamais déformé
 * (letterbox à ratio constant) ; en dessous, un vrai <b>cadre</b> — le même
 * material « timbre » que les 36 autres écrans ({@link HarborUi#folder}, encre
 * {@link HarborUi#CYAN}) — qui encaisse les actions. Le blason est EXACTEMENT
 * le même visuel que celui de {@link HarborLoadingArt} (écran de chargement du
 * vrai serveur) : la même pièce maîtresse apparaît au menu, à la connexion
 * (billet {@link HarborConnectArt}) et au chargement → continuité visuelle sur
 * tout le parcours d'entrée dans le jeu.
 *
 * <p><b>Le cadre</b> réutilise {@link HarborUi#folder} tel quel (interdiction
 * de toucher au kit) : sa languette porte le statut « SERVEUR EN LIGNE », donc
 * le menu devient littéralement un dossier de plus — le grand frère des 36
 * écrans, pas un étranger. Dedans : la plaque primaire ⛵ PRENDRE LA MER
 * (pattern {@code loto/button.png}, déjà éprouvé, non réinventé), les deux
 * plaques secondaires SOLO / OPTIONS, QUITTER en retrait sans plaque. Un badge
 * « touche » (matelots en ligne, pulsé) est épinglé au coin du cadre, un badge
 * de version en bas à droite de l'écran — les « infos secondaires » demandées,
 * en vraies pastilles matérielles ({@link HarborShaders#key}), pas du texte nu.
 *
 * <p><b>Discipline de rendu</b> : formes/textures → {@code ctx.draw()} →
 * textes ; le blason se blitte EN DERNIER ; zéro allocation par frame (tous
 * les {@link Text} et les libellés sont construits dans {@link #init}).
 */
public class HarborTitleScreen extends Screen {

    // ══ assets (dimensions relevées au pixel sur les PNG) ═══════════════════
    private static final Identifier CREST = Identifier.of("harbor", "textures/gui/harbor/crest_full.png");
    private static final Identifier BG = Identifier.of("harbor", "textures/gui/menu_bg.png");
    private static final Identifier TEX_BTN = Identifier.of("harbor", "textures/gui/loto/button.png");
    private static final Identifier TEX_SHADOW = Identifier.of("harbor", "textures/gui/harbor/shadow.png");
    /** blason complet fourni par la direction — canevas déjà rogné au plus près. */
    private static final int CREST_W = 2572, CREST_H = 1671;
    private static final int BTN_TEX_W = 513, BTN_TEX_H = 180;
    private static final int SHADOW_W = 1194, SHADOW_H = 648;

    // ── palette : celle du billet d'embarquement (continuité menu → connexion) ──
    private static final int INK = 0xFF0C2B33, CYAN = 0xFF1AA6B7,
            FOAM = 0xFFD8F0EC, NAVY = 0xFF0A3C55;
    /** encre sur la plaque loto (claire). */
    private static final int PLATE_TXT = 0xFF17130E;

    // ══ modèle : 4 actions, construites UNE fois ════════════════════════════
    private static final int PLAY = 0, SOLO = 1, OPTS = 2, QUIT = 3;
    private final Runnable[] actions = new Runnable[4];
    private final Text[] labels = new Text[4];
    private final Text[] pills = new Text[4];
    /** x, y, w, h de chaque zone cliquable (réécrits en place chaque frame). */
    private final int[][] zones = new int[4][4];
    /** avancement (0→1) de l'entrée en cascade de chaque bouton. */
    private final float[] anim = new float[4];

    private Text playSub, footStudio, footVersion, coords, arrow;
    /** libellé de la languette du cadre — un seul onglet, jamais reconstruit. */
    private final String[] tabLabel = new String[1];
    /** pastille « matelots en ligne » — reconstruite seulement quand la valeur change. */
    private Text onlineCount;

    // ══ ambiance ════════════════════════════════════════════════════════════
    private record Spray(float x, float speed, float size, float phase) {}
    private final Spray[] sprays = new Spray[16];
    private final long openedNanos = System.nanoTime();

    /** compteur d'habillage (avant connexion on n'a pas le vrai chiffre du
     *  serveur), qui dérive doucement — même logique que la v1. */
    private int online = 34 + new Random().nextInt(14);
    private long lastPop;

    // ══ mesures de la frame (champs, pas d'objet : zéro allocation) ═════════
    private int frameX, frameY, frameW, frameH, pad;
    private int crestX, crestY, crestW, crestH;
    private int priY, priH, secY, secH, quitY, quitH;
    private int verX, verY, verW, verH;
    private int coordsY;

    public HarborTitleScreen() {
        super(Text.literal("Harbor"));
        Random rnd = new Random();
        for (int i = 0; i < sprays.length; i++)
            sprays[i] = new Spray(rnd.nextFloat(), 9 + rnd.nextFloat() * 16,
                    2 + rnd.nextFloat() * 3, rnd.nextFloat() * 6.28f);
    }

    @Override public boolean shouldPause() { return false; }
    @Override public boolean shouldCloseOnEsc() { return false; }

    @Override
    protected void init() {
        MinecraftClient c = MinecraftClient.getInstance();
        actions[PLAY] = () -> {
            var addr = net.minecraft.client.network.ServerAddress.parse("142.4.219.127:25600");
            var info = new net.minecraft.client.network.ServerInfo("Harbor",
                    "142.4.219.127:25600", net.minecraft.client.network.ServerInfo.ServerType.OTHER);
            net.minecraft.client.gui.screen.multiplayer.ConnectScreen.connect(this, c, addr, info, false, null);
        };
        actions[SOLO] = () -> c.setScreen(new SelectWorldScreen(this));
        actions[OPTS] = () -> c.setScreen(new HarborOptionsScreen(this, c.options));
        actions[QUIT] = c::scheduleStop;

        labels[PLAY] = Text.translatable("harbor.ui.title.play").setStyle(HarborUi.BOLD);
        labels[SOLO] = Text.translatable("harbor.ui.title.solo").setStyle(HarborUi.BOLD);
        labels[OPTS] = Text.translatable("harbor.ui.title.options").setStyle(HarborUi.BOLD);
        labels[QUIT] = Text.translatable("harbor.ui.title.quit").setStyle(HarborUi.BOLD);

        // touches réelles : ⏎/espace = prendre la mer, S · O · Q pour le reste
        pills[PLAY] = Text.literal("⛵").setStyle(HarborUi.BOLD);
        pills[SOLO] = Text.literal("S").setStyle(HarborUi.BOLD);
        pills[OPTS] = Text.literal("O").setStyle(HarborUi.BOLD);
        pills[QUIT] = Text.literal("Q").setStyle(HarborUi.BOLD);

        playSub = Text.translatable("harbor.ui.title.play_sub").setStyle(HarborUi.FONT);
        footStudio = Text.literal("HARBOR — STUDIO ECHELON").setStyle(HarborUi.FONT);
        footVersion = Text.translatable("harbor.ui.title.version").setStyle(HarborUi.FONT);
        // la ligne de position du BILLET d'embarquement, reprise telle quelle :
        // le menu et l'écran de connexion parlent de la même traversée.
        coords = Text.translatable("harbor.ui.connect.coords").setStyle(HarborUi.FONT);
        arrow = Text.literal("➤").setStyle(HarborUi.BOLD);

        tabLabel[0] = HarborUi.tr("harbor.ui.title.online_label");
        onlineCount = Text.literal(String.valueOf(online)).setStyle(HarborUi.BOLD);
    }

    // ══ mesures ═════════════════════════════════════════════════════════════

    /** Recalcule le cadre + le blason. Ints uniquement : appelé à chaque frame. */
    private void layout() {
        frameW = MathHelper.clamp((int) (width * 0.44f), 300, 460);
        frameW = Math.min(frameW, width - 64);
        frameX = width / 2 - frameW / 2;
        pad = Math.max(16, frameW / 22);

        priH = MathHelper.clamp(height / 9, 42, 60);
        secH = MathHelper.clamp(height / 20, 26, 34);
        quitH = MathHelper.clamp(height / 26, 16, 22);

        int footTop = height - 22;
        quitY = footTop - 20 - quitH;
        secY = quitY - 8 - secH;
        priY = secY - 10 - priH;

        int bodyTop = priY - pad;
        int bodyBottom = quitY + quitH + pad;
        frameY = Math.max(10, bodyTop - HarborUi.TAB_H);
        frameH = (bodyBottom - bodyTop) + HarborUi.TAB_H;

        int innerX = frameX + pad, innerW = frameW - pad * 2;
        int half = (innerW - 10) / 2;
        set(zones[PLAY], innerX, priY, innerW, priH);
        set(zones[SOLO], innerX, secY, half, secH);
        set(zones[OPTS], innerX + half + 10, secY, innerW - half - 10, secH);
        set(zones[QUIT], innerX, quitY, innerW, quitH);

        // ── blason : letterbox au ratio natif, jamais étiré, centré au-dessus du cadre ──
        int logoTop = MathHelper.clamp((int) (height * 0.05f), 12, 40);
        int availH = Math.max(50, frameY - 18 - logoTop);
        int maxW = Math.min((int) (width * 0.62f), width - 40);
        int ch = maxW * CREST_H / CREST_W;
        if (ch > availH) { ch = availH; maxW = ch * CREST_W / CREST_H; }
        crestW = Math.max(140, maxW);
        crestH = crestW * CREST_H / CREST_W;
        crestX = width / 2 - crestW / 2;
        crestY = Math.max(4, logoTop + Math.max(0, (availH - crestH) / 2));

        coordsY = Math.max(frameY + frameH + 6, footTop - 22);

        verH = 14;
        verW = 14 + textRenderer.getWidth(footVersion) + 10;
        verX = width - 14 - verW;
        verY = height - 14 - verH;
    }

    private static void set(int[] z, int x, int y, int w, int h) {
        z[0] = x; z[1] = y; z[2] = w; z[3] = h;
    }

    private int hitAt(double mx, double my) {
        for (int i = 0; i < 4; i++) {
            int[] z = zones[i];
            if (mx >= z[0] && mx <= z[0] + z[2] && my >= z[1] && my <= z[1] + z[3]) return i;
        }
        return -1;
    }

    // ══ entrées ═════════════════════════════════════════════════════════════

    private double elapsed() { return (System.nanoTime() - openedNanos) / 1e9; }

    private void fire(int i) {
        MinecraftClient c = MinecraftClient.getInstance();
        c.getSoundManager().play(PositionedSoundInstance.master(
                gg.echelon.harbor.HarborSounds.UI_CLICK, 1.0f));
        actions[i].run();
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        int i = hitAt(mouseX, mouseY);
        if (i >= 0 && elapsed() > 0.8) { fire(i); return true; }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (elapsed() > 0.5) {
            switch (keyCode) {
                case org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER,
                     org.lwjgl.glfw.GLFW.GLFW_KEY_KP_ENTER,
                     org.lwjgl.glfw.GLFW.GLFW_KEY_SPACE -> { fire(PLAY); return true; }
                case org.lwjgl.glfw.GLFW.GLFW_KEY_S -> { fire(SOLO); return true; }
                case org.lwjgl.glfw.GLFW.GLFW_KEY_O -> { fire(OPTS); return true; }
                case org.lwjgl.glfw.GLFW.GLFW_KEY_Q -> { fire(QUIT); return true; }
                default -> { }
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    // ══ rendu ═══════════════════════════════════════════════════════════════

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        double t = elapsed();
        layout();
        float parX = (mouseX - width / 2f) / width;
        float parY = (mouseY - height / 2f) / height;

        // ── 1. KEY-ART + traitement riso (voile teal duotone + trame sérigraphique)
        int bgW = Math.max(width + 30, height * 1344 / 768 + 30);
        int bgH = bgW * 768 / 1344;
        ctx.drawTexture(BG, (int) (-15 + parX * -12),
                (int) Math.min(0, (height - bgH) / 2f + parY * -8), 0, 0, bgW, bgH, bgW, bgH);
        HarborShaders.rrect(ctx, 0, 0, width, height, 0, 0x3A0F5244);
        HarborShaders.screen(ctx, 0, 0, width, height, 0x42061F19, 5.2f, 0.30f);

        // ── 2. embruns plein écran + houle de pied (3 encres, comme la connexion) ──
        for (Spray s : sprays) {
            double sy = height - ((t * s.speed() + s.phase() * 40) % (height + 30));
            double sx = s.x() * width + Math.sin(t + s.phase()) * 12;
            ctx.fill((int) sx, (int) sy, (int) sx + (int) s.size(), (int) sy + (int) s.size(), 0x44CFF0FF);
        }
        ctx.fillGradient(0, height - 150, width, height, 0x00000000, 0x8C061A22);
        wave(ctx, 0, height - 40, 8f, t * 15, 0x660A3C55);
        wave(ctx, 0, height - 28, 7f, -t * 11, 0x8C0E7C82);
        wave(ctx, 0, height - 17, 6f, t * 9, 0xE61AA6B7);

        // ── 3. flaque d'ombre sous le blason (le blason lui-même se blitte EN DERNIER) ──
        float crestIn = ease(MathHelper.clamp((float) ((t - 0.05) / 0.5), 0f, 1f));
        if (crestIn > 0) {
            float shW = crestW * 0.62f, shH = crestH * 0.09f;
            float shX = crestX + (crestW - shW) / 2f, shY = crestY + crestH * 0.88f;
            HarborShaders.shadow(ctx, shX, shY, shW, shH, shH / 2f, 16f, mulA(0x59000000, crestIn));
        }

        // ── 4. LE CADRE : cadre texturé du kit (MachineSkin.folder), glisse en place ──
        float frameIn = ease(MathHelper.clamp((float) ((t - 0.22) / 0.4), 0f, 1f));
        if (frameIn > 0) {
            float slideY = (1 - frameIn) * 30;
            ctx.getMatrices().push();
            ctx.getMatrices().translate(0, slideY, 0);

            HarborShaders.shadow(ctx, frameX + 4, frameY + HarborUi.TAB_H + 8, frameW,
                    frameH - HarborUi.TAB_H, 14, 10f, mulA(0x9917242A, frameIn));
            MachineSkin.folder(ctx, textRenderer, frameX, frameY, frameW, frameH,
                    tabLabel, 0, mouseX, mouseY);

            // ── PASSE FORMES/TEXTURES : plaques loto + pastilles de touche ──
            int hov = t > 0.8 ? hitAt(mouseX, mouseY) : -1;
            for (int i = 0; i < 4; i++)
                anim[i] = ease(MathHelper.clamp((float) ((t - 0.42 - i * 0.075) / 0.32), 0f, 1f));

            for (int i = 0; i < 3; i++) {          // PLAY, SOLO, OPTS : plaque loto
                if (anim[i] <= 0) continue;
                int[] z = zones[i];
                int bx = z[0] + (int) ((1 - anim[i]) * -16);
                int by = z[1] + (hov == i ? 1 : 0);
                int padX = Math.max(4, z[2] / 20);
                ctx.setShaderColor(1f, 1f, 1f, anim[i]);
                ctx.drawTexture(TEX_SHADOW, bx - padX, by - 2, z[2] + padX * 2, z[3] + 6,
                        0, 0, SHADOW_W, SHADOW_H, SHADOW_W, SHADOW_H);
                ctx.drawTexture(TEX_BTN, bx, by, z[2], z[3], 0, 0, BTN_TEX_W, BTN_TEX_H, BTN_TEX_W, BTN_TEX_H);
                ctx.setShaderColor(1f, 1f, 1f, 1f);
                if (hov == i)
                    HarborShaders.rrect(ctx, bx + 2, by + 2, z[2] - 4, z[3] - 4, z[3] / 3f, mulA(0x2EFFFFFF, anim[i]));
                int ps = i == PLAY ? Math.min(32, z[3] - 16) : Math.min(20, z[3] - 8);
                HarborShaders.key(ctx, bx + 12, by + (z[3] - ps) / 2f, ps, ps, ps / 4f, mulA(INK, anim[i]), true);
            }
            // QUITTER : en retrait, aucune plaque — juste la pastille de touche
            if (anim[QUIT] > 0) {
                int[] z = zones[QUIT];
                int bx = z[0] + (int) ((1 - anim[QUIT]) * -16);
                int ps = Math.min(18, z[3] - 2);
                HarborShaders.key(ctx, bx, z[1] + (z[3] - ps) / 2f, ps, ps, ps / 4f,
                        mulA(hov == QUIT ? HarborUi.RED : 0xFF07231D, anim[QUIT]), false);
            }
            // pastille « matelots en ligne », épinglée au coin haut-droit du cadre
            if (frameIn > 0.15f) {
                if (now() - lastPop > 4600) {
                    lastPop = now();
                    online = Math.max(20, online + (Math.random() < 0.5 ? -1 : 1));
                    onlineCount = Text.literal(String.valueOf(online)).setStyle(HarborUi.BOLD);
                }
                int chipW = 22 + textRenderer.getWidth(onlineCount), chipH = 16;
                int chipX = frameX + frameW - chipW - 10, chipY = frameY - 7;
                float pulse = (float) (0.5 + 0.5 * Math.sin(t * 2.9));
                HarborShaders.key(ctx, chipX, chipY, chipW, chipH, chipH / 2f, mulA(0xFF07231D, frameIn), true);
                HarborShaders.rrect(ctx, chipX + 8, chipY + chipH / 2f - 6, 12, 12, 6, mulA(0xFF3ED598, pulse * 0.35f * frameIn));
                HarborShaders.rrect(ctx, chipX + 10, chipY + chipH / 2f - 4, 8, 8, 4, mulA(0xFF3ED598, frameIn));
            }

            ctx.draw();   // ═══ passe FORMES/TEXTURES scellée ═══

            // ── PASSE TEXTES ──
            if (anim[PLAY] > 0) {
                int[] z = zones[PLAY];
                int bx = z[0] + (int) ((1 - anim[PLAY]) * -16);
                int by = z[1] + (hov == PLAY ? 1 : 0);
                int ps = Math.min(32, z[3] - 16);
                int px2 = bx + 12, py2 = by + (z[3] - ps) / 2;
                ctx.drawText(textRenderer, pills[PLAY],
                        px2 + (ps - textRenderer.getWidth(pills[PLAY])) / 2, py2 + (ps - 8) / 2,
                        mulA(FOAM, anim[PLAY]), false);

                int lx = px2 + ps + 14;
                int room = bx + z[2] - 46 - lx;
                float sc = Math.min(1.9f, room / (float) Math.max(1, textRenderer.getWidth(labels[PLAY])));
                boolean twoLines = z[3] >= 50;
                ctx.getMatrices().push();
                ctx.getMatrices().translate(lx, twoLines ? by + z[3] * 0.24f : by + (z[3] - sc * 9) / 2f, 0);
                ctx.getMatrices().scale(sc, sc, 1f);
                ctx.drawText(textRenderer, labels[PLAY], 0, 0, mulA(PLATE_TXT, anim[PLAY]), false);
                ctx.getMatrices().pop();
                if (twoLines)
                    ctx.drawText(textRenderer, playSub, lx + 1, (int) (by + z[3] * 0.24f + sc * 9 + 5),
                            mulA(NAVY, anim[PLAY] * 0.75f), false);

                float nudge = (float) (0.5 + 0.5 * Math.sin(t * (hov == PLAY ? 9 : 3.9))) * 7f;
                ctx.getMatrices().push();
                ctx.getMatrices().translate(bx + z[2] - 38 + nudge, by + z[3] / 2f - 8, 0);
                ctx.getMatrices().scale(1.8f, 1.8f, 1f);
                ctx.drawText(textRenderer, arrow, 0, 0, mulA(PLATE_TXT, anim[PLAY] * 0.9f), false);
                ctx.getMatrices().pop();
            }
            for (int i = SOLO; i <= OPTS; i++) {
                if (anim[i] <= 0) continue;
                int[] z = zones[i];
                int bx = z[0] + (int) ((1 - anim[i]) * -16);
                int by = z[1] + (hov == i ? 1 : 0);
                int ps = Math.min(20, z[3] - 8);
                int px2 = bx + 12, py2 = by + (z[3] - ps) / 2;
                ctx.drawText(textRenderer, pills[i],
                        px2 + (ps - textRenderer.getWidth(pills[i])) / 2, py2 + (ps - 8) / 2,
                        mulA(FOAM, anim[i]), false);
                int lx = px2 + ps + 9;
                float sc = Math.min(1.15f,
                        (bx + z[2] - 10 - lx) / (float) Math.max(1, textRenderer.getWidth(labels[i])));
                ctx.getMatrices().push();
                ctx.getMatrices().translate(lx, by + (z[3] - sc * 9) / 2f, 0);
                ctx.getMatrices().scale(sc, sc, 1f);
                ctx.drawText(textRenderer, labels[i], 0, 0, mulA(PLATE_TXT, anim[i]), false);
                ctx.getMatrices().pop();
            }
            if (anim[QUIT] > 0) {
                int[] z = zones[QUIT];
                int bx = z[0] + (int) ((1 - anim[QUIT]) * -16);
                int ps = Math.min(18, z[3] - 2);
                ctx.drawText(textRenderer, pills[QUIT],
                        bx + (ps - textRenderer.getWidth(pills[QUIT])) / 2, z[1] + (z[3] - 8) / 2,
                        mulA(FOAM, anim[QUIT]), false);
                ctx.drawText(textRenderer, labels[QUIT], bx + ps + 10, z[1] + (z[3] - 8) / 2,
                        mulA(hov == QUIT ? FOAM : 0xA0D8F0EC, anim[QUIT]), false);
            }
            if (frameIn > 0.15f) {
                int chipW = 22 + textRenderer.getWidth(onlineCount), chipH = 16;
                int chipX = frameX + frameW - chipW - 10, chipY = frameY - 7;
                ctx.drawText(textRenderer, onlineCount, chipX + 18, chipY + 4, mulA(FOAM, frameIn), false);
            }

            ctx.getMatrices().pop();   // fin du glissement d'entrée du cadre
        }

        // ── 5. détails de coin : studio (bas-gauche), coordonnées + filet (centre),
        // badge de version (bas-droite) — la matière discrète qui borde le cadre. ──
        ctx.drawText(textRenderer, footStudio, 14, height - 16, 0x66B0D8E8, false);
        int coordsW = textRenderer.getWidth(coords);
        ctx.drawText(textRenderer, coords, width / 2 - coordsW / 2, coordsY, 0xB01AA6B7, false);
        ctx.draw();
        HarborShaders.rrect(ctx, width / 2 - coordsW / 2, coordsY + 9, coordsW, 1, 0,
                0x66 << 24 | (CYAN & 0xFFFFFF));
        HarborShaders.key(ctx, verX, verY, verW, verH, verH / 2f, HarborUi.CYAN_DARK, true);
        ctx.draw();
        ctx.drawText(textRenderer, footVersion,
                verX + (verW - textRenderer.getWidth(footVersion)) / 2, verY + (verH - 8) / 2, FOAM, false);

        // ── 6. BLASON : blitté EN DERNIER (règle projet), roulis + tangage doux ──
        ctx.draw();
        if (crestIn > 0) {
            float roll = (float) Math.sin(t * 0.9) * 1.1f;
            float bob = (float) Math.sin(t * 1.3) * 2.4f;
            ctx.getMatrices().push();
            ctx.getMatrices().translate(crestX + crestW / 2f + parX * -6,
                    crestY + crestH / 2f + bob + (1 - crestIn) * 16, 0);
            ctx.getMatrices().multiply(RotationAxis.POSITIVE_Z.rotationDegrees(roll));
            ctx.setShaderColor(1f, 1f, 1f, crestIn);
            ctx.drawTexture(CREST, -crestW / 2, -crestH / 2, crestW, crestH,
                    0, 0, CREST_W, CREST_H, CREST_W, CREST_H);
            ctx.setShaderColor(1f, 1f, 1f, 1f);
            ctx.getMatrices().pop();
        }
    }

    // ══ primitives locales ══════════════════════════════════════════════════

    /** ease-out quadratique. */
    private static float ease(float p) { return 1 - (1 - p) * (1 - p); }

    /** multiplie l'alpha d'un ARGB (fondus d'entrée). */
    private static int mulA(int argb, float f) {
        int a = (int) (((argb >>> 24) & 0xFF) * MathHelper.clamp(f, 0f, 1f));
        return (a << 24) | (argb & 0x00FFFFFF);
    }

    /** une passe de houle, plein écran. */
    private void wave(DrawContext ctx, int x0, int base, float amp, double phase, int argb) {
        for (int x = x0; x < width; x += 4) {
            int yy = base + (int) (Math.sin((x + phase) / 34.0) * amp);
            ctx.fill(x, yy, x + 4, height, argb);
        }
    }

    private static long now() { return System.currentTimeMillis(); }
}
