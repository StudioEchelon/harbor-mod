package gg.echelon.harbor.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.option.KeybindsScreen;
import net.minecraft.client.gui.screen.pack.PackScreen;
import net.minecraft.client.option.GameOptions;
import net.minecraft.client.option.GraphicsMode;
import net.minecraft.client.option.ParticlesMode;
import net.minecraft.client.option.SimpleOption;
import net.minecraft.sound.SoundCategory;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleSupplier;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

import static gg.echelon.harbor.client.HarborUi.*;

/**
 * MENU OPTIONS — cadre métal {@link MachineSkin} à onglets posé sur le monde
 * flouté (pas d'asset dédié « options » dans {@code HarborAsset/} : cadre
 * générique des machines/CoinZ, plus le timbre) : GÉNÉRAL / SON / CONTRÔLES /
 * PACKS / GRAPHIQUES / AFFICHAGE. Sliders pilules SDF, toggles crème/nuit ; les
 * écrans complexes (touches, packs) restent vanilla, on y accède d'ici.
 * Options.write() à la fermeture.
 */
public class HarborOptionsScreen extends Screen {

    private static final int W = 500, H = 316;

    // ── couleurs SPÉCIFIQUES à l'écran (le reste = tokens HarborLayout) ──
    private static final int TRACK_BG = 0x800F2168;     // piste de slider / vu-mètre
    private static final int TRACK_FILL = 0xFF7FD9FF;   // remplissage de slider
    private static final int SHADOW_INK = 0xE617242A;   // ombre encre des pilules
    private static final int CREAM_HOT = 0xFFFFFBF2;    // crème au survol
    private static final int OFF_BG = 0xFF14212B;       // pilule éteinte
    private static final int OFF_LINE = 0x2EFFFFFF;     // liseré de pilule éteinte
    private static final int OFF_KNOB = 0xFF6B8299;     // pastille éteinte
    private static final int OFF_TEXT = 0x99DCE6FF;     // libellé « OFF »

    private static final String[] TAB_KEYS = {"harbor.ui.options.tab.general", "harbor.ui.options.tab.sound", "harbor.ui.options.tab.controls", "harbor.ui.options.tab.packs", "harbor.ui.options.tab.graphics", "harbor.ui.options.tab.huds"};

    private final Screen parent;
    private final GameOptions options;
    private int tab = 0;
    private long openedAt;
    private boolean captured;

    // ── lignes de réglage ─────────────────────────────────────────────
    private interface Row { int height(); void render(DrawContext ctx, int x, int y, int w, int mx, int my); default boolean click(double mx, double my) { return false; } default void drag(double mx) {} }
    private final List<Row> rows = new ArrayList<>();
    private Slider dragging;

    // ── défilement de la liste de réglages (lissé + clampé, cf. WikiScreen) ──
    private float scroll, scrollTarget;
    private int contentH, viewH;
    /** fenêtre de contenu du dernier rendu (px) : filtre les clics hors panneau. */
    private int viewX, viewY, viewW;
    /** liste des micros capturée UNE fois par (re)construction — pas par frame. */
    private List<String> micDevices = new ArrayList<>();

    public HarborOptionsScreen(Screen parent, GameOptions options) {
        super(Text.translatable("harbor.ui.options.title"));
        this.parent = parent;
        this.options = options;
    }

    @Override
    protected void init() {
        openedAt = Util.getMeasuringTimeMs();
        if (!captured) {
            FrostedBackground.capture();
            captured = true;
            sfx(gg.echelon.harbor.HarborSounds.UI_FOLDER_OPEN, 1.0f);
        }
        rebuild();
    }

    private String[] tabLabels() {
        String[] out = new String[TAB_KEYS.length];
        for (int i = 0; i < out.length; i++) out[i] = tr(TAB_KEYS[i]);
        return out;
    }

    private void rebuild() {
        rows.clear();
        scroll = scrollTarget = 0;   // nouvel onglet = on repart du haut
        switch (tab) {
            case 0 -> {   // GÉNÉRAL
                rows.add(intSlider(tr("harbor.ui.options.fov"), options.getFov(), 30, 110, v -> v + "°"));
                rows.add(dblSlider(tr("harbor.ui.options.sensitivity"), options.getMouseSensitivity(), 0, 1,
                        v -> Math.round(v * 200) + " %"));
                rows.add(intSlider(tr("harbor.ui.options.render_distance"), options.getViewDistance(), 2, 32, v -> v + " chunks"));
                rows.add(dblSlider(tr("harbor.ui.options.brightness"), options.getGamma(), 0, 1,
                        v -> v <= 0.001 ? tr("harbor.ui.options.brightness.dark") : v >= 0.999 ? tr("harbor.ui.options.brightness.bright") : Math.round(v * 100) + " %"));
                rows.add(dblSlider(tr("harbor.ui.options.fov_effects"), options.getFovEffectScale(), 0, 1,
                        v -> Math.round(v * 100) + " %"));
                rows.add(toggle(tr("harbor.ui.options.auto_jump"), options.getAutoJump()));
                rows.add(new Action(tr("harbor.ui.options.language"),
                        () -> client.setScreen(new net.minecraft.client.gui.screen.option.LanguageOptionsScreen(
                                this, options, client.getLanguageManager()))));
                // ── panneau d'identification de la cible visée (WAILA)
                rows.add(new Gap(6));
                rows.add(new Note(tr("harbor.ui.options.waila.note")));
                rows.add(new Flag(tr("harbor.ui.options.waila.show"),
                        () -> WailaOptions.enabled, v -> WailaOptions.enabled = v));
                rows.add(new Pick(tr("harbor.ui.options.waila.pos"),
                        () -> WailaOptions.pos.ordinal(),
                        i -> WailaOptions.pos = WailaOptions.Pos.values()[i],
                        WailaOptions.Pos.values().length,
                        i -> tr(WailaOptions.Pos.values()[i].label)));
                rows.add(new Slider(tr("harbor.ui.options.waila.opacity"),
                        () -> (WailaOptions.opacity - 0.2) / 0.8,
                        f -> WailaOptions.opacity = (float) (0.2 + f * 0.8),
                        () -> Math.round(WailaOptions.opacity * 100) + " %"));
            }
            case 1 -> {   // SON
                rows.add(volume(tr("harbor.ui.options.vol.master"), SoundCategory.MASTER));
                rows.add(volume(tr("harbor.ui.options.vol.music"), SoundCategory.MUSIC));
                rows.add(volume(tr("harbor.ui.options.vol.blocks"), SoundCategory.BLOCKS));
                rows.add(volume(tr("harbor.ui.options.vol.players"), SoundCategory.PLAYERS));
                rows.add(volume(tr("harbor.ui.options.vol.weather"), SoundCategory.WEATHER));
                rows.add(volume(tr("harbor.ui.options.vol.hostile"), SoundCategory.HOSTILE));
                rows.add(volume(tr("harbor.ui.options.vol.ambient"), SoundCategory.AMBIENT));
                rows.add(volume(tr("harbor.ui.options.vol.records"), SoundCategory.RECORDS));
                rows.add(volume(tr("harbor.ui.options.vol.voice"), SoundCategory.VOICE));
                rows.add(toggle(tr("harbor.ui.options.subtitles"), options.getShowSubtitles()));
                rows.add(toggle(tr("harbor.ui.options.directional_audio"), options.getDirectionalAudio()));
                // ── voix de proximité : choix du micro + vu-mètre ─────
                rows.add(new Gap(6));
                rows.add(new Note(tr("harbor.ui.options.voice.note")));
                micDevices = Voice.inputDevices();   // capturé ici, jamais par frame
                rows.add(new Pick(tr("harbor.ui.options.voice.mic"),
                        this::micIndex,
                        i -> Voice.setPreferredDevice(i == 0 ? "" : micDevices.get(i - 1)),
                        micDevices.size() + 1,
                        i -> i == 0 ? tr("harbor.ui.options.voice.mic_default") : shortName(micDevices.get(i - 1))));
                rows.add(new MicMeter());
            }
            case 2 -> {   // CONTRÔLES
                rows.add(new Note(tr("harbor.ui.options.controls.note1")));
                rows.add(new Note(tr("harbor.ui.options.controls.note2")));
                rows.add(new Gap(6));
                rows.add(new Action(tr("harbor.ui.options.controls.open"),
                        () -> client.setScreen(new HarborControlsScreen(this, options))));
                rows.add(new Gap(8));
                rows.add(toggle(tr("harbor.ui.options.sneak_toggle"), options.getSneakToggled()));
                rows.add(toggle(tr("harbor.ui.options.sprint_toggle"), options.getSprintToggled()));
                rows.add(toggle(tr("harbor.ui.options.invert_y"), options.getInvertYMouse()));
                rows.add(toggle(tr("harbor.ui.options.raw_input"), options.getRawMouseInput()));
                rows.add(dblSlider(tr("harbor.ui.options.wheel_sensitivity"), options.getMouseWheelSensitivity(),
                        0.01, 10, v -> String.format("%.1f", v)));
            }
            case 3 -> {   // PACKS
                rows.add(new Note(tr("harbor.ui.options.packs.note1")));
                rows.add(new Note(tr("harbor.ui.options.packs.note2")));
                rows.add(new Gap(6));
                rows.add(new Action(tr("harbor.ui.options.packs.open"), () -> client.setScreen(new PackScreen(
                        client.getResourcePackManager(),
                        // le PackScreen ne quitte QUE via ce callback (organizer.apply) :
                        // il faut recharger les packs ET revenir ici, sinon on reste coincé.
                        manager -> { options.refreshResourcePacks(manager); client.setScreen(this); },
                        client.getResourcePackDir(), Text.translatable("harbor.ui.options.packs.screen_title")))));

                // ── ACCÈS AUX AUTRES MODS ────────────────────────────────
                // Harbor remplace l'écran titre et le menu pause : les boutons
                // que ReplayMod et Mod Menu y posent par mixin n'existent donc
                // jamais. Sans ces deux entrées, leurs réglages sont
                // littéralement inatteignables (cf. ModsBridge).
                if (ModsBridge.replayAvailable() || ModsBridge.available()) {
                    rows.add(new Gap(10));
                    rows.add(new Note(tr("harbor.ui.options.mods.note")));
                }
                if (ModsBridge.replayAvailable()) {
                    rows.add(new Action(tr("harbor.ui.options.mods.replay"),
                            ModsBridge::openReplayViewer));
                }
                if (ModsBridge.available()) {
                    rows.add(new Action(tr("harbor.ui.options.mods.open"),
                            () -> ModsBridge.open(this)));
                }
            }
            case 4 -> {   // GRAPHIQUES
                // Les écrans du mod sont dessinés pour l'échelle 4 ; 0 = AUTO varie
                // selon la résolution et cadre mal les menus. Le maximum dépend de
                // la fenêtre : MC clampe, donc on ne propose que ce qui tient.
                int maxScale = Math.max(1, client.getWindow().calculateScaleFactor(0, client.forcesUnicodeFont()));
                rows.add(new Pick(tr("harbor.ui.options.gui_scale"),
                        () -> options.getGuiScale().getValue(),
                        v -> {
                            options.getGuiScale().setValue(v);
                            options.write();
                            client.onResolutionChanged();
                        },
                        maxScale + 1,
                        v -> v == 0 ? tr("harbor.ui.options.gui_scale.auto")
                                : v == HarborClient.DEFAULT_GUI_SCALE ? tr("harbor.ui.options.gui_scale.recommended", v)
                                : String.valueOf(v)));
                rows.add(new Cycle<>(tr("harbor.ui.options.graphics"), options.getGraphicsMode(), GraphicsMode.values(),
                        g -> switch (g) { case FAST -> tr("harbor.ui.options.graphics.fast"); case FANCY -> tr("harbor.ui.options.graphics.fancy"); case FABULOUS -> tr("harbor.ui.options.graphics.fabulous"); }));
                rows.add(new Cycle<>(tr("harbor.ui.options.particles"), options.getParticles(), ParticlesMode.values(),
                        p -> switch (p) { case ALL -> tr("harbor.ui.options.particles.all"); case DECREASED -> tr("harbor.ui.options.particles.decreased"); case MINIMAL -> tr("harbor.ui.options.particles.minimal"); }));
                rows.add(toggle(tr("harbor.ui.options.vsync"), options.getEnableVsync()));
                rows.add(toggle(tr("harbor.ui.options.fullscreen"), options.getFullscreen()));
                rows.add(intSlider(tr("harbor.ui.options.max_fps"), options.getMaxFps(), 10, 260,
                        v -> v >= 260 ? tr("harbor.ui.options.max_fps.unlimited") : v + " fps"));
                rows.add(new Cycle<>(tr("harbor.ui.options.clouds"), options.getCloudRenderMode(),
                        net.minecraft.client.option.CloudRenderMode.values(),
                        c -> switch (c) { case OFF -> tr("harbor.ui.options.clouds.off");
                            case FAST -> tr("harbor.ui.options.clouds.fast");
                            case FANCY -> tr("harbor.ui.options.clouds.fancy"); }));
                rows.add(toggle(tr("harbor.ui.options.ao"), options.getAo()));
                rows.add(toggle(tr("harbor.ui.options.entity_shadows"), options.getEntityShadows()));
                rows.add(toggle(tr("harbor.ui.options.bob_view"), options.getBobView()));
                rows.add(dblSlider(tr("harbor.ui.options.entity_distance"), options.getEntityDistanceScaling(),
                        0.5, 5, v -> Math.round(v * 100) + " %"));
                rows.add(dblSlider(tr("harbor.ui.options.distortion"), options.getDistortionEffectScale(),
                        0, 1, v -> Math.round(v * 100) + " %"));
                rows.add(dblSlider(tr("harbor.ui.options.damage_tilt"), options.getDamageTiltStrength(),
                        0, 1, v -> Math.round(v * 100) + " %"));
                rows.add(intSlider(tr("harbor.ui.options.menu_blur"), options.getMenuBackgroundBlurriness(),
                        0, 10, String::valueOf));
            }
            case 5 -> {   // AFFICHAGE (HUDs custom : visibilité + échelle + éditeur)
                // éditeur à la souris (drag/molette/clic droit) — façon Lunar Client
                rows.add(new Action(tr("harbor.ui.options.huds.edit"),
                        () -> client.setScreen(new HudEditScreen(this))));
                rows.add(new Gap(4));
                rows.add(new Note(tr("harbor.ui.options.huds.note")));
                rows.add(new Gap(4));

                hudRows("harbor.ui.options.hud.toast", HudOptions.toast);
                hudRows("harbor.ui.options.hud.achievement", HudOptions.achievement);
                hudRows("harbor.ui.options.hud.quest", HudOptions.quest);
                hudRows("harbor.ui.options.hud.clan_event", HudOptions.clanEvent);
                hudRows("harbor.ui.options.hud.world_event", HudOptions.worldEvent);
                hudRows("harbor.ui.options.hud.ocean_event", HudOptions.oceanEvent);
                hudRows("harbor.ui.options.hud.voyage", HudOptions.voyage);
                hudRows("harbor.ui.options.hud.tp_request", HudOptions.tpRequest);
                hudRows("harbor.ui.options.hud.thanks", HudOptions.thanks);
                hudRows("harbor.ui.options.hud.join_feed", HudOptions.joinFeed);

                // ── overlays PvP ──
                rows.add(new Gap(6));
                rows.add(new Note(tr("harbor.ui.options.huds.pvp_note")));
                rows.add(new Gap(4));
                hudRows("harbor.ui.options.hud.fps", HudOptions.fps);
                hudRows("harbor.ui.options.hud.cps", HudOptions.cps);
                hudRows("harbor.ui.options.hud.ping", HudOptions.ping);
                hudRows("harbor.ui.options.hud.coords", HudOptions.coords);
                hudRows("harbor.ui.options.hud.speed", HudOptions.speed);
                hudRows("harbor.ui.options.hud.armor", HudOptions.armor);
                hudRows("harbor.ui.options.hud.effects", HudOptions.effects);
                hudRows("harbor.ui.options.hud.keystrokes", HudOptions.keystrokes);
                hudRows("harbor.ui.options.hud.target", HudOptions.target);
                hudRows("harbor.ui.options.hud.waypoint", HudOptions.waypoint);
            }
        }
        // le vu-mètre n'écoute le micro que sur l'onglet SON (capture à chaud).
        Voice.setMonitoring(tab == 1);
    }

    /** index de pilule du micro courant : 0 = défaut, sinon rang dans la liste. */
    private int micIndex() {
        VoiceOptions.load();
        String d = VoiceOptions.device;
        if (d == null || d.isEmpty()) return 0;
        int i = micDevices.indexOf(d);
        return i >= 0 ? i + 1 : 0;
    }

    /** noms de mixers parfois très longs : on tronque pour la pilule. */
    private static String shortName(String s) {
        s = s.replaceFirst("^(Default Audio Device|Port |Microphone )", "").trim();
        return s.length() > 30 ? s.substring(0, 29) + "…" : s;
    }

    // ── fabriques de lignes ───────────────────────────────────────────
    private interface Fmt<T> { String label(T v); }

    private Slider intSlider(String label, SimpleOption<Integer> opt, int min, int max, Fmt<Integer> fmt) {
        return new Slider(label,
                () -> (opt.getValue() - min) / (double) (max - min),
                f -> opt.setValue(min + (int) Math.round(f * (max - min))),
                () -> fmt.label(opt.getValue()));
    }

    private Slider dblSlider(String label, SimpleOption<Double> opt, double min, double max, Fmt<Double> fmt) {
        return new Slider(label,
                () -> (opt.getValue() - min) / (max - min),
                f -> opt.setValue(min + f * (max - min)),
                () -> fmt.label(opt.getValue()));
    }

    private Slider volume(String label, SoundCategory cat) {
        SimpleOption<Double> opt = options.getSoundVolumeOption(cat);
        return dblSlider(label, opt, 0, 1, v -> v <= 0.001 ? tr("harbor.ui.options.vol.muted") : Math.round(v * 100) + " %");
    }

    private Toggle toggle(String label, SimpleOption<Boolean> opt) { return new Toggle(label, opt); }

    /** slider d'échelle d'un HUD custom, plage 0.5 → 2.0 (alignée sur l'éditeur de HUD). */
    private Slider hudScale(String label, Supplier<Float> get, Consumer<Float> set) {
        return new Slider(label,
                () -> (get.get() - 0.5) / 1.5,
                f -> set.accept((float) (0.5 + f * 1.5)),
                () -> Math.round(get.get() * 100) + " %");
    }

    /** paire toggle visible + slider d'échelle pour un HUD (même source que l'éditeur). */
    private void hudRows(String keyBase, HudOptions.Hud h) {
        rows.add(new Flag(tr(keyBase + ".visible"), () -> h.visible, v -> h.visible = v));
        rows.add(hudScale(tr(keyBase + ".scale"), () -> h.scale, v -> h.scale = v));
    }

    // ── les widgets SDF ───────────────────────────────────────────────
    /** slider pilule : track arrondi bleu nuit, poignée ronde crème, valeur à droite. */
    private class Slider implements Row {
        final String label; final DoubleSupplier get; final DoubleConsumer set; final Supplier<String> value;
        int tx, ty, tw;   // géométrie du track, posée au render

        Slider(String label, DoubleSupplier get, DoubleConsumer set, Supplier<String> value) {
            this.label = label; this.get = get; this.set = set; this.value = value;
        }

        @Override public int height() { return 30; }

        @Override public void render(DrawContext ctx, int x, int y, int w, int mx, int my) {
            HarborLayout.left(ctx, textRenderer, label, x, y, HarborLayout.TEXT_H + 2, MachineSkin.CREAM_DIM);
            String val = value.get();
            HarborLayout.right(ctx, textRenderer, val, x + w, y, HarborLayout.TEXT_H, CREAM);
            tx = x; ty = y + 17; tw = w;
            float f = (float) MathHelper.clamp(get.getAsDouble(), 0, 1);
            HarborShaders.rrect(ctx, tx, ty, tw, 7, 3.5f, TRACK_BG);                 // track
            HarborShaders.rrect(ctx, tx, ty, Math.max(7, tw * f), 7, 3.5f, TRACK_FILL); // rempli
            float hx = tx + tw * f;
            boolean hov = dragging == this
                    || (mx >= tx - 4 && mx <= tx + tw + 4 && my >= ty - 6 && my <= ty + 13);
            HarborShaders.rrect(ctx, hx - 6, ty - 3, 12, 13, 6.5f, SHADOW_INK);        // ombre
            HarborShaders.rrect(ctx, hx - 6, ty - 4 - (hov ? 1 : 0), 12, 13, 6.5f,
                    hov ? CREAM_HOT : CREAM);
        }

        @Override public boolean click(double mx, double my) {
            if (mx >= tx - 6 && mx <= tx + tw + 6 && my >= ty - 8 && my <= ty + 14) {
                dragging = this;
                drag(mx);
                return true;
            }
            return false;
        }

        @Override public void drag(double mx) {
            set.accept(MathHelper.clamp((mx - tx) / tw, 0, 1));
        }
    }

    /** toggle pilule : ON crème (encre) / OFF nuit (pâle), pastille qui glisse. */
    private class Toggle implements Row {
        final String label; final SimpleOption<Boolean> opt;
        int zx, zy;

        Toggle(String label, SimpleOption<Boolean> opt) { this.label = label; this.opt = opt; }

        @Override public int height() { return 26; }

        @Override public void render(DrawContext ctx, int x, int y, int w, int mx, int my) {
            boolean on = opt.getValue();
            HarborLayout.left(ctx, textRenderer, label, x, y + 1, 18, MachineSkin.CREAM_DIM);
            zx = x + w - 46; zy = y + 1;
            boolean hov = mx >= zx && mx <= zx + 46 && my >= zy && my <= zy + 18;
            HarborShaders.rrect(ctx, zx + 1, zy + 2, 46, 18, 9, SHADOW_INK);
            HarborShaders.rrect(ctx, zx, zy, 46, 18, 9, on ? (hov ? CREAM_HOT : CREAM) : OFF_BG,
                    0, 0, 0.05f);
            HarborShaders.embossTop(ctx, zx, zy, 46, 18, 9);
            if (!on) HarborShaders.outline(ctx, zx, zy, 46, 18, 9, 1.2f, OFF_LINE);
            float kx = on ? zx + 46 - 16 : zx + 3;
            HarborShaders.rrect(ctx, kx, zy + 2.5f, 13, 13, 6.5f, on ? INK : OFF_KNOB);
            Text st = t(on ? "ON" : "OFF");
            if (on) HarborLayout.left(ctx, textRenderer, st, zx + 7, zy, 18, INK);
            else HarborLayout.right(ctx, textRenderer, st, zx + 43, zy, 18, OFF_TEXT);
        }

        @Override public boolean click(double mx, double my) {
            if (mx >= zx && mx <= zx + 46 && my >= zy && my <= zy + 18) {
                opt.setValue(!opt.getValue());
                sfx(gg.echelon.harbor.HarborSounds.UI_SELECT, opt.getValue() ? 1.2f : 0.9f);
                return true;
            }
            return false;
        }
    }

    /** toggle sur un booléen quelconque (options du mod, hors GameOptions). */
    private class Flag implements Row {
        final String label; final BooleanSupplier get; final Consumer<Boolean> set;
        int zx, zy;

        Flag(String label, BooleanSupplier get, Consumer<Boolean> set) {
            this.label = label; this.get = get; this.set = set;
        }

        @Override public int height() { return 26; }

        @Override public void render(DrawContext ctx, int x, int y, int w, int mx, int my) {
            boolean on = get.getAsBoolean();
            HarborLayout.left(ctx, textRenderer, label, x, y + 1, 18, MachineSkin.CREAM_DIM);
            zx = x + w - 46; zy = y + 1;
            boolean hov = mx >= zx && mx <= zx + 46 && my >= zy && my <= zy + 18;
            HarborShaders.rrect(ctx, zx + 1, zy + 2, 46, 18, 9, SHADOW_INK);
            HarborShaders.rrect(ctx, zx, zy, 46, 18, 9, on ? (hov ? CREAM_HOT : CREAM) : OFF_BG,
                    0, 0, 0.05f);
            HarborShaders.embossTop(ctx, zx, zy, 46, 18, 9);
            if (!on) HarborShaders.outline(ctx, zx, zy, 46, 18, 9, 1.2f, OFF_LINE);
            float kx = on ? zx + 46 - 16 : zx + 3;
            HarborShaders.rrect(ctx, kx, zy + 2.5f, 13, 13, 6.5f, on ? INK : OFF_KNOB);
            Text st = t(on ? "ON" : "OFF");
            if (on) HarborLayout.left(ctx, textRenderer, st, zx + 7, zy, 18, INK);
            else HarborLayout.right(ctx, textRenderer, st, zx + 43, zy, 18, OFF_TEXT);
        }

        @Override public boolean click(double mx, double my) {
            if (mx >= zx && mx <= zx + 46 && my >= zy && my <= zy + 18) {
                boolean v = !get.getAsBoolean();
                set.accept(v);
                sfx(gg.echelon.harbor.HarborSounds.UI_SELECT, v ? 1.2f : 0.9f);
                return true;
            }
            return false;
        }
    }

    /** cycle sur un index libre (pilule identique à {@link Cycle}). */
    private class Pick implements Row {
        final String label; final IntSupplier get; final IntConsumer set;
        final int count; final IntFunction<String> fmt;
        int zx, zy, zw;

        Pick(String label, IntSupplier get, IntConsumer set, int count, IntFunction<String> fmt) {
            this.label = label; this.get = get; this.set = set; this.count = count; this.fmt = fmt;
        }

        @Override public int height() { return 26; }

        @Override public void render(DrawContext ctx, int x, int y, int w, int mx, int my) {
            HarborLayout.left(ctx, textRenderer, label, x, y + 1, 18, MachineSkin.CREAM_DIM);
            String val = fmt.apply(get.getAsInt());
            zw = Math.max(88, textRenderer.getWidth(t(val)) + 26);
            zx = x + w - zw; zy = y + 1;
            boolean hov = mx >= zx && mx <= zx + zw && my >= zy && my <= zy + 18;
            HarborShaders.rrect(ctx, zx + 1, zy + 2, zw, 18, 9, SHADOW_INK);
            HarborShaders.rrect(ctx, zx, zy - (hov ? 1 : 0), zw, 18, 9,
                    hov ? CREAM_HOT : CREAM, 0, 0, 0.05f);
            HarborShaders.embossTop(ctx, zx, zy - (hov ? 1 : 0), zw, 18, 9);
            HarborLayout.label(ctx, textRenderer, t(val), zx, zy - (hov ? 1 : 0), zw, 18, INK);
        }

        @Override public boolean click(double mx, double my) {
            if (mx >= zx && mx <= zx + zw && my >= zy && my <= zy + 18) {
                set.accept((get.getAsInt() + 1) % count);
                sfx(gg.echelon.harbor.HarborSounds.UI_SELECT, 1.1f);
                return true;
            }
            return false;
        }
    }

    /** réglage enum : pilule qui cycle au clic. */
    private class Cycle<T extends Enum<T>> implements Row {
        final String label; final SimpleOption<T> opt; final T[] all; final Fmt<T> fmt;
        int zx, zy, zw;

        Cycle(String label, SimpleOption<T> opt, T[] all, Fmt<T> fmt) {
            this.label = label; this.opt = opt; this.all = all; this.fmt = fmt;
        }

        @Override public int height() { return 26; }

        @Override public void render(DrawContext ctx, int x, int y, int w, int mx, int my) {
            HarborLayout.left(ctx, textRenderer, label, x, y + 1, 18, MachineSkin.CREAM_DIM);
            String val = fmt.label(opt.getValue());
            zw = Math.max(88, textRenderer.getWidth(t(val)) + 26);
            zx = x + w - zw; zy = y + 1;
            boolean hov = mx >= zx && mx <= zx + zw && my >= zy && my <= zy + 18;
            HarborShaders.rrect(ctx, zx + 1, zy + 2, zw, 18, 9, SHADOW_INK);
            HarborShaders.rrect(ctx, zx, zy - (hov ? 1 : 0), zw, 18, 9,
                    hov ? CREAM_HOT : CREAM, 0, 0, 0.05f);
            HarborShaders.embossTop(ctx, zx, zy - (hov ? 1 : 0), zw, 18, 9);
            HarborLayout.label(ctx, textRenderer, t(val), zx, zy - (hov ? 1 : 0), zw, 18, INK);
        }

        @Override public boolean click(double mx, double my) {
            if (mx >= zx && mx <= zx + zw && my >= zy && my <= zy + 18) {
                opt.setValue(all[(opt.getValue().ordinal() + 1) % all.length]);
                sfx(gg.echelon.harbor.HarborSounds.UI_SELECT, 1.1f);
                return true;
            }
            return false;
        }
    }

    /** gros bouton pilule crème (ouvre un écran vanilla). */
    private class Action implements Row {
        final String label; final Runnable run;
        int zx, zy, zw;

        Action(String label, Runnable run) { this.label = label; this.run = run; }

        @Override public int height() { return 36; }

        @Override public void render(DrawContext ctx, int x, int y, int w, int mx, int my) {
            zx = x; zy = y; zw = w;
            boolean hov = mx >= x && mx <= x + w && my >= y && my <= y + 28;
            int lift = hov ? 2 : 0;
            HarborShaders.rrect(ctx, x + 2, y + 3, w - 2, 28, 14, SHADOW_INK);
            HarborShaders.rrect(ctx, x, y - lift, w - 2, 28, 14, hov ? CREAM_HOT : CREAM, 0, 0, 0.05f);
            HarborShaders.embossTop(ctx, x, y - lift, w - 2, 28, 14); // bouton bombé
            HarborLayout.label(ctx, textRenderer, t(label), x, y - lift, w - 2, 28, INK);
        }

        @Override public boolean click(double mx, double my) {
            if (mx >= zx && mx <= zx + zw && my >= zy && my <= zy + 28) {
                sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.0f);
                run.run();
                return true;
            }
            return false;
        }
    }

    private class Note implements Row {
        final String text;
        Note(String text) { this.text = text; }
        @Override public int height() { return 14; }
        @Override public void render(DrawContext ctx, int x, int y, int w, int mx, int my) {
            ctx.drawText(textRenderer, t(text), x, y + 2, MachineSkin.CREAM_DIM, false);
        }
    }

    /** vu-mètre d'entrée : barre pilule qui bouge quand on parle (formes + texte séparés). */
    private class MicMeter implements Row {
        @Override public int height() { return 26; }

        @Override public void render(DrawContext ctx, int x, int y, int w, int mx, int my) {
            HarborLayout.left(ctx, textRenderer, tr("harbor.ui.options.voice.input_level"), x, y + 1, 18,
                    MachineSkin.CREAM_DIM);
            int bw = 130, bx = x + w - bw, by = y + 6;
            HarborShaders.rrect(ctx, bx, by, bw, 8, 4, TRACK_BG);   // track
            if (Voice.isMicError()) {
                HarborLayout.right(ctx, textRenderer, tr("harbor.ui.options.voice.mic_error"), x + w, y - 2,
                        HarborLayout.TEXT_H, RED);
                return;
            }
            float lvl = MathHelper.clamp(Voice.inputLevel() * 1.4f, 0f, 1f);
            int col = lvl < 0.6f ? TRACK_FILL : lvl < 0.85f ? YELLOW : RED;
            if (lvl > 0.001f) HarborShaders.rrect(ctx, bx, by, Math.max(3f, bw * lvl), 8, 4, col);
        }
    }

    private record Gap(int height) implements Row {
        @Override public void render(DrawContext ctx, int x, int y, int w, int mx, int my) {}
    }

    // ── rendu ─────────────────────────────────────────────────────────
    @Override
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        // NO-OP : fond peint en tête de render() ; en 1.21.1 super.render()
        // rappelle renderBackground() — s'il peignait ici il couvrirait le dossier.
    }

    private int _hoverTab = -1;

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        FrostedBackground.draw(ctx, width, height);
        long now = Util.getMeasuringTimeMs();
        float open = MathHelper.clamp((now - openedAt) / 260f, 0f, 1f);
        open = 1 - (1 - open) * (1 - open);
        // le cadre descend du demi-débord réservé au mot-symbole (cf. VoteScreen)
        int over = MachineSkin.wordOverhang(W);
        int x = width / 2 - W / 2;
        int y = Math.max(over + 2, height / 2 - H / 2 + over / 2) + (int) ((1 - open) * 26);

        _hoverTab = MachineSkin.folder(ctx, textRenderer, x, y, W, H, tabLabels(), tab, mouseX, mouseY);
        int bodyY = HarborUi.bodyY(y);

        HarborLayout.title(ctx, textRenderer, x + HarborLayout.PAD, HarborLayout.titleY(bodyY),
                tr("harbor.ui.options.headline"), W - 2 * HarborLayout.PAD - 150, CREAM);
        HarborLayout.badge(ctx, textRenderer, tr("harbor.ui.options.badge"),
                x + W - HarborLayout.PAD, HarborLayout.titleY(bodyY), 18, CREAM);

        // panneau des lignes (conteneur creusé, calé sur PAD des quatre côtés)
        int px = x + HarborLayout.PAD + 8, pw = W - 2 * (HarborLayout.PAD + 8);
        int py = HarborLayout.contentY(bodyY);
        int boxH = (y + H - HarborLayout.PAD) - (py - 8);
        HarborShaders.rrect(ctx, px - 8, py - 8, pw + 16, boxH, HarborLayout.RADIUS, HarborLayout.PANEL_BG);
        HarborShaders.embossInset(ctx, px - 8, py - 8, pw + 16, boxH, HarborLayout.RADIUS); // panneau creusé

        // hauteur réelle du contenu + défilement lissé et CLAMPÉ (patron WikiScreen)
        int total = 0;
        for (Row r : rows) total += r.height();
        contentH = total;
        viewH = boxH - 16;
        viewX = px - 8; viewY = py - 4; viewW = pw + 16;
        int maxScroll = Math.max(0, contentH - viewH);
        scrollTarget = MathHelper.clamp(scrollTarget, 0, maxScroll);
        scroll += (scrollTarget - scroll) * 0.35f;
        if (Math.abs(scrollTarget - scroll) < 0.5f) scroll = scrollTarget;

        ctx.enableScissor(viewX, viewY, viewX + viewW, viewY + viewH);
        int ry = py - (int) scroll;
        for (Row r : rows) {
            r.render(ctx, px + 6, ry, pw - 12, mouseX, mouseY);
            ry += r.height();
        }
        ctx.disableScissor();

        // barre de défilement du kit (rien si tout tient)
        HarborLayout.scrollbar(ctx, px + pw + 2, viewY, viewH, contentH, viewH, (int) scroll);

        super.render(ctx, mouseX, mouseY, delta);
        // mot-symbole HARBOR : EN DERNIER (règle projet)
        MachineSkin.wordmark(ctx, x, y, W);
    }

    // ── entrées ───────────────────────────────────────────────────────
    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (_hoverTab >= 0 && _hoverTab != tab) {
            tab = _hoverTab;
            rebuild();
            sfx(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, 1.0f);
            return true;
        }
        // les lignes mémorisent leur géométrie AU RENDU : une ligne poussée hors de
        // la fenêtre par le défilement garde des coordonnées valides mais invisibles.
        // On filtre donc sur la fenêtre de contenu avant de dispatcher le clic.
        if (HarborLayout.hit(mx, my, viewX, viewY, viewW, viewH)) {
            for (Row r : rows) {
                if (r.click(mx, my)) return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double hx, double vy) {
        scrollTarget = MathHelper.clamp(scrollTarget - (float) vy * 22f, 0,
                Math.max(0, contentH - viewH));
        return true;
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (dragging != null) {
            dragging.drag(mx);
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (dragging != null) {
            dragging = null;
            sfx(gg.echelon.harbor.HarborSounds.UI_SELECT, 1.3f);
            return true;
        }
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public void close() {
        options.write();
        WailaOptions.save();
        HudOptions.save();
        Voice.setMonitoring(false);
        MinecraftClient c = client != null ? client : MinecraftClient.getInstance();
        c.setScreen(parent);
    }

    @Override
    public void removed() {
        options.write();
        WailaOptions.save();
        HudOptions.save();
        Voice.setMonitoring(false);
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) {
            client.player.playSound(e, 0.5f, pitch);
        } else if (client != null) {
            client.getSoundManager().play(
                    net.minecraft.client.sound.PositionedSoundInstance.master(e, pitch, 0.5f));
        }
    }

    @Override public boolean shouldPause() { return false; }
}
