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
    // ══ ambiance ════════════════════════════════════════════════════════════
    // Le champ d'« embruns » (16 carrés aléatoires qui montaient en boucle) a
    // été retiré : une pluie de particules génériques par-dessus une key-art
    // travaillée l'écrase au lieu de la servir. La houle de pied suffit.
    private final long openedNanos = System.nanoTime();

    // Un COMPTEUR DE JOUEURS INVENTÉ vivait ici : « 34 + random(14) », qui
    // dérivait de ±1 toutes les 4,6 s pour simuler de l'activité. Aucun
    // chiffre réel n'est disponible avant la connexion — afficher un nombre
    // fabriqué comme s'il était mesuré est un mensonge au joueur, pas un
    // habillage. Supprimé. À rebrancher le jour où on ping vraiment le serveur.

    // ══ mesures de la frame (champs, pas d'objet : zéro allocation) ═════════
    private int frameX, frameY, frameW, frameH, pad;
    private int crestX, crestY, crestW, crestH;
    private int priY, priH, secY, secH, quitY, quitH;
    private int verX, verY, verW, verH;
    private int coordsY;

    public HarborTitleScreen() {
        super(Text.literal("Harbor"));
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
        // Seule l'action principale garde une icône. Les pastilles « S / O / Q »
        // répétaient la première lettre d'un libellé déjà écrit à côté : trois
        // médaillons décoratifs qui mettaient les secondaires au même niveau
        // visuel que « PRENDRE LA MER ». La hiérarchie compte plus que le remplissage.
        pills[PLAY] = Text.literal("⛵").setStyle(HarborUi.BOLD);
        pills[SOLO] = Text.literal("");
        pills[OPTS] = Text.literal("");
        pills[QUIT] = Text.literal("");

        playSub = Text.translatable("harbor.ui.title.play_sub").setStyle(HarborUi.FONT);
        footStudio = Text.literal("HARBOR — STUDIO ECHELON").setStyle(HarborUi.FONT);
        footVersion = Text.translatable("harbor.ui.title.version").setStyle(HarborUi.FONT);
        // la ligne de position du BILLET d'embarquement, reprise telle quelle :
        // le menu et l'écran de connexion parlent de la même traversée.
        coords = Text.translatable("harbor.ui.connect.coords").setStyle(HarborUi.FONT);
        arrow = Text.literal("➤").setStyle(HarborUi.BOLD);

        // l'onglet annonçait « SERVEUR EN LIGNE » — encore une affirmation non
        // mesurée : avant la connexion, on ignore l'état du serveur.
        tabLabel[0] = HarborUi.tr("harbor.ui.title.tab");
    }

    // ══ mesures ═════════════════════════════════════════════════════════════

    /** Recalcule le cadre + le blason. Ints uniquement : appelé à chaque frame. */
    private void layout() {
        // COMPOSITION : colonne ANCRÉE À GAUCHE, pas un bloc centré.
        // Avant, tout était empilé au milieu dans un cadre à onglet : blason
        // centré, quatre plaques centrées, pied centré. Un axe unique, aucune
        // respiration, et la key-art entièrement masquée derrière le cadre.
        // Ici la colonne tient le tiers gauche, l'illustration garde les deux
        // tiers droits, et l'œil a un vrai point d'entrée.
        frameW = MathHelper.clamp((int) (width * 0.30f), 230, 370);
        frameW = Math.min(frameW, width - 80);
        frameX = Math.max(26, (int) (width * 0.085f));
        pad = 0;

        priH = MathHelper.clamp(height / 11, 40, 54);
        secH = MathHelper.clamp(height / 22, 24, 30);
        quitH = 16;

        int blockH = priH + 12 + secH + 8 + secH + 18 + quitH;
        priY = Math.max(height / 2 - 20, height - 78 - blockH);
        secY = priY + priH + 12;
        quitY = secY + secH + 8 + secH + 18;

        set(zones[PLAY], frameX, priY, frameW, priH);
        set(zones[SOLO], frameX, secY, frameW, secH);
        set(zones[OPTS], frameX, secY + secH + 8, frameW, secH);
        set(zones[QUIT], frameX, quitY, frameW, quitH);

        // ── blason : aligné sur la colonne, jamais étiré (ratio natif) ──
        int availH = Math.max(50, priY - 34);
        int maxW = Math.min(frameW + 70, (int) (width * 0.34f));
        int ch = maxW * CREST_H / CREST_W;
        if (ch > availH) { ch = availH; maxW = ch * CREST_W / CREST_H; }
        crestW = Math.max(120, maxW);
        crestH = crestW * CREST_H / CREST_W;
        crestX = frameX - 6;
        crestY = Math.max(8, priY - 26 - crestH);

        // le « cadre » ne sert plus qu'à mesurer le voile de lisibilité
        frameY = crestY - 14;
        frameH = (quitY + quitH) - frameY + 16;

        coordsY = height - 30;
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

        // ── 2. houle de pied (3 encres, comme la connexion) ──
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

            // ── VOILE DE LISIBILITÉ, pas un cadre ──
            // Le cadre à onglet (MachineSkin.folder) était un meuble : bordure,
            // languette, matière, ombre portée — quatre couches pour tenir
            // quatre boutons, et la key-art masquée derrière. Remplacé par un
            // simple voile doux : le texte reste lisible, l'illustration reste
            // visible, et l'écran n'a plus l'air d'un formulaire posé dessus.
            float dx = frameX - 26, dw = frameW + 52;
            HarborShaders.shadow(ctx, dx, frameY + 6, dw, frameH, 22, 12f, mulA(0x99040F14, frameIn));
            HarborShaders.rrect(ctx, dx, frameY, dw, frameH, 22,
                    mulA(0xE8071B24, frameIn), 0, 0, 0.06f);
            HarborShaders.outline(ctx, dx, frameY, dw, frameH, 22, 1.3f, mulA(0x4C5AE68C, frameIn));
            // RAIL : filet menthe plein sur le bord gauche du dock. C'est lui
            // qui donne un bord franc à la colonne — sans arête, le panneau
            // flottait et l'écran paraissait vide plutôt que sobre.
            HarborShaders.rrect(ctx, dx + 3, frameY + 16, 3, frameH - 32, 1.5f,
                    mulA(0xFF5AE68C, frameIn));
            // filet de séparation sous le blason
            HarborShaders.rrect(ctx, frameX, priY - 14, frameW * 0.42f, 1.5f, 0.75f,
                    mulA(0x805AE68C, frameIn));

            int hov = t > 0.8 ? hitAt(mouseX, mouseY) : -1;
            for (int i = 0; i < 4; i++)
                anim[i] = ease(MathHelper.clamp((float) ((t - 0.42 - i * 0.075) / 0.32), 0f, 1f));

            // ── ACTION PRINCIPALE : plaque menthe biseautée, entièrement codée ──
            if (anim[PLAY] > 0) {
                int[] z = zones[PLAY];
                int bx = z[0] + (int) ((1 - anim[PLAY]) * -16);
                boolean h = hov == PLAY;
                HarborShaders.shadow(ctx, bx, z[1] + 6, z[2], z[3], 13, 7f, mulA(0x8C040F14, anim[PLAY]));
                HarborShaders.rrect(ctx, bx, z[1] + 4, z[2], z[3], 13, mulA(0xFF0E4A3A, anim[PLAY]));
                HarborShaders.rrect(ctx, bx, z[1] + (h ? 2 : 0), z[2], z[3], 13,
                        mulA(h ? 0xFF7DF0B4 : 0xFF5AE68C, anim[PLAY]));
                int ps = Math.min(30, z[3] - 16);
                HarborShaders.key(ctx, bx + 13, z[1] + (h ? 2 : 0) + (z[3] - ps) / 2f, ps, ps,
                        ps / 4f, mulA(0xFF0B3A2C, anim[PLAY]), true);
            }
            // ── SECONDAIRES : pas de plaque, un filet vertical qui s'allume ──
            for (int i = SOLO; i <= OPTS; i++) {
                if (anim[i] <= 0) continue;
                int[] z = zones[i];
                int bx = z[0] + (int) ((1 - anim[i]) * -16);
                boolean h = hov == i;
                if (h) {
                    HarborShaders.rrect(ctx, bx, z[1], z[2], z[3], 8,
                            mulA(0x2E5AE68C, anim[i]));
                }
                HarborShaders.rrect(ctx, bx, z[1] + 4, 2.5f, z[3] - 8, 1.25f,
                        mulA(h ? 0xFF5AE68C : 0x553E7A68, anim[i]));
            }
            // QUITTER : en retrait total — ni plaque ni filet, juste le mot.
            ctx.draw();   // ═══ passe FORMES scellée ═══

            // ── PASSE TEXTES ──
            if (anim[PLAY] > 0) {
                int[] z = zones[PLAY];
                int bx = z[0] + (int) ((1 - anim[PLAY]) * -16);
                int by = z[1] + (hov == PLAY ? 2 : 0);
                int ps = Math.min(30, z[3] - 16);
                int px2 = bx + 13, py2 = by + (z[3] - ps) / 2;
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

                // La flèche oscillait EN PERMANENCE (3,9 Hz au repos). Un menu
                // qui bouge tout seul sans qu'on le touche est le tic le plus
                // reconnaissable des maquettes générées : le mouvement doit
                // répondre au joueur, pas meubler. Elle ne bouge plus qu'au survol.
                float nudge = hov == PLAY
                        ? (float) (0.5 + 0.5 * Math.sin(t * 9)) * 7f
                        : 0f;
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
                int by = z[1];
                int lx = bx + 14;
                float sc = Math.min(1.15f,
                        (bx + z[2] - 10 - lx) / (float) Math.max(1, textRenderer.getWidth(labels[i])));
                ctx.getMatrices().push();
                ctx.getMatrices().translate(lx, by + (z[3] - sc * 9) / 2f, 0);
                ctx.getMatrices().scale(sc, sc, 1f);
                // plus de plaque sous ces libellés : encre claire, pas l'encre
                // sombre qui servait à écrire SUR la plaque loto.
                ctx.drawText(textRenderer, labels[i], 0, 0,
                        mulA(hov == i ? FOAM : 0xD8D8F0EC, anim[i]), false);
                ctx.getMatrices().pop();
            }
            if (anim[QUIT] > 0) {
                int[] z = zones[QUIT];
                int bx = z[0] + (int) ((1 - anim[QUIT]) * -16);
                ctx.drawText(textRenderer, labels[QUIT], bx + 4, z[1] + (z[3] - 8) / 2,
                        mulA(hov == QUIT ? FOAM : 0xA0D8F0EC, anim[QUIT]), false);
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
            // Le blason ROULAIT en continu (±1,1°). Une identité de marque qui
            // pivote toute seule se lit comme un asset posé sur un gabarit, pas
            // comme un logo. On garde uniquement un tangage très léger, qui
            // rappelle la mer sans désaxer la marque.
            float bob = (float) Math.sin(t * 1.1) * 1.4f;
            ctx.getMatrices().push();
            ctx.getMatrices().translate(crestX + crestW / 2f,
                    crestY + crestH / 2f + bob + (1 - crestIn) * 16, 0);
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
