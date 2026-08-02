package gg.echelon.harbor.client;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import static gg.echelon.harbor.client.HarborUi.tr;
import static gg.echelon.harbor.client.HarborUi.t;

/**
 * MENU ÉCHAP — PLEIN ÉCRAN, entièrement CODÉ, même langage que l'arbre de
 * quêtes ({@link QuestTreeScreen}) : monde flouté figé + voile sombre, gros
 * titre display, pile de CARTES-BOUTONS à liseré sarcelle (menthe à la
 * sélection), pied de page discret. Plus aucun PNG (background/logo/bouton
 * de l'ancien écran « timbre » abandonnés — décision patron, 02/08).
 *
 * <p>Entrées animées en cascade à l'ouverture (translation + fondu, une
 * seule fois), survol = glissement de 6 px vers la droite + liseré menthe.
 * Tout est en {@link HarborShaders} / {@link HarborLayout} : les cinq
 * constantes de {@code HarborLayout.panel} pilotent aussi cet écran.</p>
 */
public class HarborPauseScreen extends net.minecraft.client.gui.screen.GameMenuScreen {

    // ── encres (palette de l'arbre de quêtes) ─────────────────────────────
    private static final int VEIL      = 0xC8081512;   // voile sur le monde flouté
    private static final int CARD_BODY = 0xE614302A;
    private static final int CARD_HOT  = 0xF01E4038;
    private static final int EDGE      = 0xFF3E7A68;
    private static final int INK       = 0xFFCFF5E4;
    private static final int INK_SOFT  = 0xB3CFF5E4;
    private static final int MINT      = 0xFF5AE68C;
    private static final int GOLD      = 0xFFF2B33D;
    private static final int RED_HOT   = 0xF06B2B24;

    private long openedAt;
    private boolean captured;

    private record Entry(String label, boolean danger, Runnable action) {}
    private java.util.List<Entry> entries;
    /** zones cliquables {x, y, x2, y2, index}, reposées chaque frame. */
    private java.util.List<int[]> zones = new java.util.ArrayList<>();

    /**
     * HÉRITE de {@link net.minecraft.client.gui.screen.GameMenuScreen} et non
     * de {@code Screen} : ReplayMod injecte ses contrôles d'enregistrement
     * (Démarrer/Arrêter, Pause/Reprendre) dans tout écran {@code instanceof
     * GameMenuScreen} (vérifié au bytecode de {@code GuiRecordingControls}).
     * Avec {@code Screen}, ces boutons n'existaient nulle part — impossible de
     * stopper ou reprendre un enregistrement. Notre {@code init()} ne rappelle
     * JAMAIS {@code super.init()} : les boutons vanilla ne sont pas construits,
     * et le mixin {@code GameMenuScreenMixin} (init HEAD) ne peut pas boucler.
     */
    public HarborPauseScreen() { super(true); }

    @Override
    protected void init() {
        openedAt = Util.getMeasuringTimeMs();
        if (!captured) {
            FrostedBackground.capture();
            captured = true;
            sfx(gg.echelon.harbor.HarborSounds.UI_FOLDER_OPEN, 1.0f);
        }
        java.util.List<Entry> list = new java.util.ArrayList<>();
        list.add(new Entry(tr("harbor.ui.pause.resume"), false, this::close));
        list.add(new Entry(tr("harbor.ui.pause.codex"), false, () -> client.setScreen(new WikiScreen(true))));
        list.add(new Entry(tr("harbor.ui.pause.dungeons"), false, () -> command("donjons")));
        list.add(new Entry(tr("harbor.ui.pause.voice"), false, () -> client.setScreen(new VoiceRoomsScreen())));
        list.add(new Entry(tr("harbor.ui.pause.rank"), false, () -> command("rang")));
        // améliorations du radeau : l'écran s'ouvre vide et se remplit au
        // premier rafraîchissement qu'il demande lui-même (radeau + pistes)
        list.add(new Entry(tr("harbor.ui.pause.raftup"), false,
                () -> client.setScreen(new RaftUpgradeScreen(null))));
        list.add(new Entry(tr("harbor.ui.pause.huds"), false, () -> client.setScreen(new HudEditScreen(this))));
        list.add(new Entry(tr("harbor.ui.pause.options"), false,
                () -> client.setScreen(new HarborOptionsScreen(this, client.options))));
        // POUR LES VIDÉASTES : le Replay Viewer de ReplayMod (charger un
        // enregistrement, poser des caméras, rendre en MP4). ReplayMod
        // enregistre automatiquement chaque session ; ses raccourcis (marqueurs,
        // pause d'enregistrement…) sont des KeyBindings normaux, donc déjà
        // visibles et re-liables dans l'écran Contrôles Harbor.
        // UNE seule entrée Replay (demande patron) : elle ouvre la page dédiée
        // qui porte l'état et les actions — pas de mille boutons ici.
        if (ModsBridge.replayAvailable()) {
            list.add(new Entry(tr("harbor.ui.pause.replay"), false,
                    () -> client.setScreen(new ReplayControlScreen(this))));
        }
        if (ModsBridge.available()) {
            list.add(new Entry(tr("harbor.ui.pause.mods"), false, () -> ModsBridge.open(this)));
        }
        list.add(new Entry(tr("harbor.ui.pause.quit"), true, this::quit));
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
        // NO-OP : fond peint en tête de render()
    }

    // ══ RENDU ═════════════════════════════════════════════════════════════

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        long now = Util.getMeasuringTimeMs();
        float open = MathHelper.clamp((now - openedAt) / 220f, 0f, 1f);

        FrostedBackground.draw(ctx, width, height);
        ctx.fill(0, 0, width, height, ((int) (open * ((VEIL >>> 24) & 0xFF)) << 24) | (VEIL & 0xFFFFFF));

        zones.clear();

        // ── en-tête : gros titre display + tagline, comme « QUÊTES DU PORT » ──
        int pad = Math.max(18, width / 22);
        int hy = Math.max(16, height / 10);
        ctx.drawText(textRenderer, HarborUi.big("HARBOR"), pad, hy, INK, false);
        ctx.drawText(textRenderer, t(tr("harbor.ui.pause.tagline")), pad, hy + 14, INK_SOFT, false);
        ctx.fill(pad, hy + 26, pad + 120, hy + 27, EDGE);

        // ── pile de cartes-boutons, ancrée à gauche ──
        int bw = MathHelper.clamp(width / 3, 168, 236);
        int bh = 24, gap = 7;
        int total = entries.size() * (bh + gap) - gap;
        int by0 = Math.max(hy + 40, (height - total) / 2 + 8);

        for (int i = 0; i < entries.size(); i++) {
            Entry e = entries.get(i);
            // cascade d'entrée : chaque carte glisse depuis la gauche (une fois)
            float k = MathHelper.clamp((now - openedAt - i * 34L) / 200f, 0f, 1f);
            float ease = 1 - (1 - k) * (1 - k);
            int bx = pad + Math.round((ease - 1) * 40);
            int by = by0 + i * (bh + gap);
            boolean hov = k >= 1f && mouseX >= bx && mouseX <= bx + bw && mouseY >= by && mouseY <= by + bh;
            int x = bx + (hov ? 6 : 0);

            int body = e.danger() ? (hov ? RED_HOT : CARD_BODY) : (hov ? CARD_HOT : CARD_BODY);
            HarborShaders.rrect(ctx, x + 2, by + 3, bw, bh, 8f, 0x8C05100D);
            HarborShaders.rrect(ctx, x, by, bw, bh, 8f, body);
            HarborShaders.outline(ctx, x, by, bw, bh, 8f, hov ? 2.2f : 1.5f,
                    hov ? (e.danger() ? 0xFFE06050 : MINT) : EDGE);
            zones.add(new int[]{x, by, x + bw, by + bh, i});
        }
        ctx.draw();
        for (int i = 0; i < entries.size(); i++) {
            Entry e = entries.get(i);
            float k = MathHelper.clamp((now - openedAt - i * 34L) / 200f, 0f, 1f);
            if (k <= 0f) continue;
            int[] z = zones.get(i);
            int alpha = (int) (0xFF * Math.min(1f, k * 1.4f));
            boolean hov = k >= 1f && mouseX >= z[0] && mouseX <= z[2]
                    && mouseY >= z[1] && mouseY <= z[3];
            int ink = (alpha << 24) | (e.danger() && hov ? 0xFFC9B4 : 0xCFF5E4);
            ctx.drawText(textRenderer, hov ? HarborUi.bold(t(e.label())) : t(e.label()),
                    z[0] + 12, z[1] + (24 - 8) / 2 + 1, ink, false);
            if (hov) ctx.drawText(textRenderer, t("›"),
                    z[2] - 12, z[1] + (24 - 8) / 2 + 1, e.danger() ? 0xFFE06050 : MINT, false);
        }

        // ── pied : rappels utiles, discrets ──
        ctx.drawText(textRenderer, t("Échap — reprendre la traversée"),
                pad, height - 18, (((int) (open * 0x66)) << 24) | 0xCFF5E4, false);
        String v = "HARBOR · Studio Echelon";
        ctx.drawText(textRenderer, t(v), width - pad - textRenderer.getWidth(t(v)),
                height - 18, (((int) (open * 0x66)) << 24) | 0xCFF5E4, false);

        super.render(ctx, mouseX, mouseY, delta);
    }

    // ══ ENTRÉES ═══════════════════════════════════════════════════════════

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        for (int[] z : zones) {
            if (mx >= z[0] && mx <= z[2] && my >= z[1] && my <= z[3]) {
                sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.15f);
                entries.get(z[4]).action().run();
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override public boolean shouldPause() { return false; }
}
