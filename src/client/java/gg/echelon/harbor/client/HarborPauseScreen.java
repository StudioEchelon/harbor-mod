package gg.echelon.harbor.client;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import static gg.echelon.harbor.client.HarborUi.*;

/**
 * MENU ÉCHAP — même DA « timbre » que /raft : fond flouté du monde figé,
 * dossier chanfreiné teal/vert (onglet unique « HARBOR »), pile de boutons
 * chanfreinés à gauche, colonne vivante (traversée / vocal / à bord) en
 * panneaux timbre à droite.
 */
public class HarborPauseScreen extends Screen {

    private static final int BASE_W = 440, BASE_H = 370;   // 470 laissait ~170 px vides sous le contenu

    /** part du logo qui dépasse AU-DESSUS du panneau (le reste plonge dedans). */
    private static final float LOGO_OVERHANG = 0.55f;

    // ── habillage PNG (direction) : Background.png remplace HarborUi.folder()
    // POUR CET ÉCRAN SEULEMENT (le kit partagé n'est pas touché). Logo séparé,
    // dessiné en dernier ; shadow.png sert de socle aux 3 panneaux « timbre »
    // et, discrètement, à la pile de boutons. ──
    private static final Identifier TEX_BG = Identifier.of("harbor", "textures/gui/harbor/background.png");
    private static final Identifier TEX_LOGO = Identifier.of("harbor", "textures/gui/harbor/logo.png");
    private static final Identifier TEX_SHADOW = Identifier.of("harbor", "textures/gui/harbor/shadow.png");
    /**
     * LE bouton de la DA (celui fourni par la direction, déjà utilisé par le loto),
     * et non le bouton chanfreiné dessiné au shader par {@code HarborLayout.button}.
     * On le blitte ici plutôt que de toucher au kit partagé : {@code HarborLayout}
     * sert 36 écrans, le basculer d'un coup serait un effet de bord global.
     */
    private static final Identifier TEX_BTN = Identifier.of("harbor", "textures/gui/loto/button.png");
    private static final int BTN_W = 513, BTN_H = 180;
    private static final int BG_W = 1111, BG_H = 1187;
    private static final int LOGO_W = 626, LOGO_H = 497;
    private static final int SHADOW_W = 1194, SHADOW_H = 648;

    private long openedAt;
    private boolean captured;
    private record Entry(String label, int color, Runnable action) {}
    private java.util.List<Entry> entries;

    // ── couleurs PROPRES à cet écran (fond PNG clair → tout le texte en NOIR,
    // demande direction : les libellés clairs se noyaient dans le panneau) ──
    private static final int TXT = 0xFF17130E;          // texte principal (noir)
    private static final int TXT_DIM = 0x9917130E;      // texte secondaire
    private static final int TXT_FAINT = 0x6617130E;    // texte tertiaire
    private static final int ACC_GOLD = 0xFF17130E;     // en-tête « ta traversée »
    private static final int ACC_CYAN = 0xFF17130E;     // en-tête « en vocal »
    private static final int ACC_GREEN = 0xFF17130E;    // en-tête « à bord »
    private static final int FOOT = 0x8C1E3A52;         // pied de panneau (navy doux sur fond clair)

    public HarborPauseScreen() { super(Text.translatable("harbor.ui.pause.tagline")); }

    @Override
    protected void init() {
        openedAt = Util.getMeasuringTimeMs();
        if (!captured) {
            FrostedBackground.capture();
            captured = true;
            sfx(gg.echelon.harbor.HarborSounds.UI_FOLDER_OPEN, 1.0f);
        }
        // liste dynamique : les entrées « Replay » et « Mods » n'existent que
        // si le mod correspondant est chargé (cf. ModsBridge — nos écrans
        // remplacent ceux où ReplayMod et Mod Menu posent leurs boutons, c'est
        // donc à nous de rouvrir la porte).
        java.util.List<Entry> list = new java.util.ArrayList<>();
        list.add(new Entry(tr("harbor.ui.pause.resume"), TEAL, this::close));
        list.add(new Entry(tr("harbor.ui.pause.codex"), LILAC, () -> client.setScreen(new WikiScreen(true))));
        list.add(new Entry(tr("harbor.ui.pause.dungeons"), ORANGE, () -> command("donjons")));
        list.add(new Entry(tr("harbor.ui.pause.voice"), ACC_CYAN, () -> client.setScreen(new VoiceRoomsScreen())));
        list.add(new Entry(tr("harbor.ui.pause.rank"), YELLOW, () -> command("rang")));
        list.add(new Entry(tr("harbor.ui.pause.huds"), TEAL, () -> client.setScreen(new HudEditScreen(this))));
        list.add(new Entry(tr("harbor.ui.pause.options"), 0xFF6E8A96,
                () -> client.setScreen(new HarborOptionsScreen(this, client.options))));
        if (ModsBridge.available()) {
            list.add(new Entry(tr("harbor.ui.pause.mods"), 0xFF6E8A96, () -> ModsBridge.open(this)));
        }
        list.add(new Entry(tr("harbor.ui.pause.quit"), RED, this::quit));
        entries = java.util.List.copyOf(list);
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    private void command(String cmd) {
        if (client != null && client.player != null && client.getNetworkHandler() != null) {
            close();
            client.getNetworkHandler().sendChatCommand(cmd);
        }
    }

    private void quit() {
        if (client == null) return;
        if (client.world != null) client.world.disconnect();
        client.disconnect();
        client.setScreen(new TitleScreen());
    }

    @Override
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        // NO-OP : fond peint en tête de render(), sinon super.render() le repeindrait par-dessus l'UI
    }

    private int winW() { return Math.min(BASE_W, width - 20); }
    private int winH() { return Math.min(BASE_H, height - 20); }
    // ancré à GAUCHE (pas centré) : le menu échap se pose proprement sur le
    // bord de l'écran plutôt que de flotter au milieu du monde flouté.
    private int px() { return Math.max(18, width / 24); }
    private int logoH() { return (int) (winW() * 0.40f * (LOGO_H / (float) LOGO_W)); }
    // le panneau descend assez pour que le logo (qui dépasse au-dessus) reste
    // ENTIER à l'écran — c'était le bug « échap » : logo coupé par le bord haut.
    private int py() {
        int overhang = (int) (logoH() * LOGO_OVERHANG);
        return Math.max(overhang + 4, height / 2 - (winH() + overhang) / 2 + overhang);
    }

    /** panneau « timbre » de la colonne droite : plaque shadow.png (socle), plus HarborShaders.stampPlain. */
    private static void stampPanel(DrawContext ctx, int x, int y, int w, int h) {
        ctx.drawTexture(TEX_SHADOW, x, y, w, h, 0, 0, SHADOW_W, SHADOW_H, SHADOW_W, SHADOW_H);
    }

    /**
     * bouton de la DA (texture {@link #TEX_BTN}), même traitement que le loto :
     * socle shadow.png, enfoncement d'1 px au survol, voile clair au survol, et
     * libellé mis à l'échelle pour ne jamais déborder de la plaque.
     */
    private void drawDaButton(DrawContext ctx, int bx, int by, int bw, int bh,
                              String label, boolean hov) {
        int y = by + (hov ? 1 : 0);
        int padX = Math.max(4, bw / 20);
        ctx.drawTexture(TEX_SHADOW, bx - padX, y - 2, bw + padX * 2, bh + 6,
                0, 0, SHADOW_W, SHADOW_H, SHADOW_W, SHADOW_H);
        ctx.drawTexture(TEX_BTN, bx, y, bw, bh, 0, 0, BTN_W, BTN_H, BTN_W, BTN_H);
        if (hov) HarborShaders.rrect(ctx, bx + 2, y + 2, bw - 4, bh - 4, bh / 3f, 0x2EFFFFFF);
        Text t = HarborUi.bold(HarborUi.t(label));
        float sc = Math.min(1f, (bw - 16) / (float) Math.max(1, textRenderer.getWidth(t)));
        ctx.getMatrices().push();
        ctx.getMatrices().translate(bx + bw / 2f, y + bh / 2f, 0);
        ctx.getMatrices().scale(sc, sc, 1f);
        ctx.drawText(textRenderer, t, -textRenderer.getWidth(t) / 2, -textRenderer.fontHeight / 2,
                0xFF17130E, false);
        ctx.getMatrices().pop();
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        FrostedBackground.draw(ctx, width, height);
        long now = Util.getMeasuringTimeMs();
        float open = MathHelper.clamp((now - openedAt) / 260f, 0f, 1f);
        open = 1 - (1 - open) * (1 - open);
        int W = winW(), H = winH();
        int x = px(), y = py() + (int) ((1 - open) * 26);

        // ── panneau Background.png (direction) : remplace HarborUi.folder() ICI
        // seulement (le kit partagé n'est pas touché — 35 autres écrans continuent
        // à utiliser folder() tel quel). Étiré à la taille existante de l'écran. ──
        ctx.drawTexture(TEX_BG, x, y, W, H, 0, 0, BG_W, BG_H, BG_W, BG_H);
        // le contenu démarre SOUS la partie du logo qui plonge dans le panneau
        // (fini le tagline noyé sous le navire : il part en pied de panneau)
        int contentTop = y + (int) (logoH() * (1f - LOGO_OVERHANG)) + 8;
        int bottom = y + H - 16;
        ctx.drawText(textRenderer, t(tr("harbor.ui.pause.tagline")), x + HarborLayout.PAD, bottom - 2, FOOT, false);

        // ══ colonne gauche : pile de boutons chanfreinés (même composant que TP/Invite sur /raft) ══
        // hauteur ADAPTATIVE : 7 boutons à 30 px débordent d'une petite fenêtre
        int lx = x + HarborLayout.PAD, bw = 175;
        int availH = bottom - contentTop;
        int bh = MathHelper.clamp((availH - (entries.size() - 1) * 4) / entries.size(), 18, 30);
        int gap = bh >= 26 ? 8 : 4;
        bh = MathHelper.clamp((availH - (entries.size() - 1) * gap) / entries.size(), 18, 30);
        // socle discret shadow.png groupant la pile de boutons
        int stackH = entries.size() * bh + (entries.size() - 1) * gap;
        ctx.drawTexture(TEX_SHADOW, lx - 8, contentTop - 8, bw + 16, stackH + 16,
                0, 0, SHADOW_W, SHADOW_H, SHADOW_W, SHADOW_H);
        this._zones = new java.util.ArrayList<>();
        for (int i = 0; i < entries.size(); i++) {
            Entry e = entries.get(i);
            int by = contentTop + i * (bh + gap);
            boolean hov = HarborLayout.hit(mouseX, mouseY, lx, by, bw, bh);
            drawDaButton(ctx, lx, by, bw, bh, e.label(), hov);
            _zones.add(new int[]{lx, by, lx + bw, by + bh, i});
        }

        ctx.draw();   // les boutons sont texturés : on scelle la passe avant le reste

        // ══ colonne droite vivante : traversée / vocal / à bord (panneaux timbre) ══
        int rx = lx + bw + 20, rw = x + W - HarborLayout.PAD - rx;
        if (rw > 140 && client != null && client.player != null) {
            int cy = contentTop;

            // TA TRAVERSÉE
            var p = client.player;
            int jh = 88;
            stampPanel(ctx, rx, cy, rw, jh);
            ctx.drawText(textRenderer, t(tr("harbor.ui.pause.journey")), rx + 14, cy + 11, ACC_GOLD, false);
            String region = gg.echelon.harbor.game.SeaRegions.name(p.getX(), p.getZ());
            String[] lines = {
                    "🌊  " + region,
                    "❤  " + (int) Math.ceil(p.getHealth() / 2f) + "/" + (int) Math.ceil(p.getMaxHealth() / 2f)
                            + "   💧 " + Math.round(HarborClient.clientThirst / 2f) + "/10",
                    "📍  " + p.getBlockPos().getX() + ", " + p.getBlockPos().getZ(),
            };
            for (int i = 0; i < lines.length; i++) {
                ctx.drawText(textRenderer, t(lines[i]), rx + 14, cy + 28 + i * 15, TXT, false);
            }
            cy += jh + 8;

            // EN VOCAL — salons + membres (données live du serveur)
            var data = VoiceRoomsScreen.DATA;
            int voiceLines = 0;
            for (var r : data.rooms()) voiceLines += 1 + r.members().size();
            int vh = Math.min(34 + Math.max(14, voiceLines * 13), Math.max(34, (bottom - cy - 8) / 2));
            stampPanel(ctx, rx, cy, rw, vh);
            ctx.drawText(textRenderer, t(tr("harbor.ui.pause.in_voice")), rx + 14, cy + 11, ACC_CYAN, false);
            if (data.rooms().isEmpty()) {
                ctx.drawText(textRenderer, t(tr("harbor.ui.pause.voice_empty")), rx + 14, cy + 29, TXT_DIM, false);
            } else {
                int ly = cy + 29, shown = 0, maxShown = Math.max(1, (vh - 32) / 13);
                outer:
                for (var r : data.rooms()) {
                    if (shown++ >= maxShown) break;
                    boolean mine = r.id() == data.myRoom();
                    ctx.drawText(textRenderer, t((r.isPrivate() ? "🔒 " : "» ") + r.name()),
                            rx + 14, ly, mine ? ACC_CYAN : TXT, false);
                    ly += 13;
                    for (var m : r.members()) {
                        if (shown++ >= maxShown) break outer;
                        ctx.drawText(textRenderer, t("   • " + m.name()), rx + 14, ly, TXT_DIM, false);
                        ly += 13;
                    }
                }
            }
            cy += vh + 8;

            // À BORD — joueurs connectés
            var handler = client.getNetworkHandler();
            if (handler != null && cy + 44 < bottom) {
                var players = handler.getPlayerList();
                int max = Math.min(players.size(), Math.max(1, (bottom - cy - 34) / 13));
                int ah = 30 + max * 13 + 6;
                stampPanel(ctx, rx, cy, rw, ah);
                ctx.drawText(textRenderer, t(tr("harbor.ui.pause.aboard", players.size())), rx + 14, cy + 11, ACC_GREEN, false);
                int i = 0;
                for (var entry : players) {
                    if (i >= max) break;
                    String name = entry.getProfile().getName();
                    boolean me = client.player.getGameProfile().getName().equals(name);
                    ctx.drawText(textRenderer, t((me ? "★ " : "• ") + name),
                            rx + 14, cy + 28 + i * 13, me ? ACC_GOLD : TXT, false);
                    i++;
                }
                if (players.size() > max) {
                    ctx.drawText(textRenderer, t("… +" + (players.size() - max)),
                            rx + 14, cy + 28 + max * 13, TXT_FAINT, false);
                }
            }
        }

        ctx.drawText(textRenderer, t("STUDIO ECHELON"),
                x + W - HarborLayout.PAD - textRenderer.getWidth(t("STUDIO ECHELON")), bottom - 2, TXT_FAINT, false);

        super.render(ctx, mouseX, mouseY, delta);

        // ── logo.png : dessiné EN DERNIER, par-dessus tout le panneau — la leçon
        // de RaftScreen (le wordmark ne doit jamais rester « caché derrière »).
        // Centré sur le panneau (ancré à gauche), déborde légèrement au-dessus. ──
        int lgH = logoH();
        int lgW = (int) (W * 0.40f);
        int logoX = x + W / 2 - lgW / 2;
        int logoY = y - (int) (lgH * LOGO_OVERHANG);   // py() garantit logoY ≥ 4
        ctx.drawTexture(TEX_LOGO, logoX, logoY, lgW, lgH, 0, 0, LOGO_W, LOGO_H, LOGO_W, LOGO_H);
    }

    private java.util.List<int[]> _zones = new java.util.ArrayList<>();

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        for (int[] z : _zones) {
            if (mx >= z[0] && mx <= z[2] && my >= z[1] && my <= z[3]) {
                if (client != null && client.player != null) {
                    client.player.playSound(gg.echelon.harbor.HarborSounds.UI_CLICK, 0.5f, 1.4f);
                }
                entries.get(z[4]).action().run();
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override public boolean shouldPause() { return true; }
}
