package gg.echelon.harbor.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;

/**
 * PONT VERS MOD MENU — accès aux réglages des AUTRES mods.
 *
 * <p>Le problème qu'il résout : Mod Menu pose son bouton « Mods » par mixin sur
 * {@code TitleScreen} et {@code GameMenuScreen} (cf. {@code MixinTitleScreen} /
 * {@code MixinGameMenu} de son jar). Or Harbor REMPLACE ces deux écrans par
 * {@link HarborTitleScreen} et {@link HarborPauseScreen} — les mixins ne
 * s'appliquent donc jamais et le bouton disparaît. Conséquence concrète : tout
 * mod qui expose sa config via l'entrypoint {@code modmenu} (ReplayMod,
 * notamment) devient INCONFIGURABLE tant que Harbor est installé.</p>
 *
 * <p>Plutôt que de rendre les écrans vanilla (ce qui coûterait la DA), on
 * rouvre la porte nous-mêmes : une entrée « Mods » dans le menu pause qui
 * instancie l'écran de Mod Menu par réflexion.</p>
 *
 * <p>DÉPENDANCE OPTIONNELLE : rien n'est compilé contre Mod Menu, et
 * {@link #available()} est faux quand il n'est pas installé — l'entrée est
 * alors simplement absente du menu. Aucun crash, aucune dépendance ajoutée au
 * modpack.</p>
 */
public final class ModsBridge {

    private static final String MODS_SCREEN = "com.terraformersmc.modmenu.gui.ModsScreen";

    /** null = pas encore cherché, sinon le résultat de la recherche (cache). */
    private static Boolean present;

    private ModsBridge() {}

    /** vrai si Mod Menu est chargé : l'entrée « Mods » n'a de sens que là. */
    public static boolean available() {
        if (present == null) {
            try {
                Class.forName(MODS_SCREEN);
                present = true;
            } catch (Throwable t) {
                present = false;
            }
        }
        return present;
    }

    /** ouvre l'écran de Mod Menu ; ne fait rien s'il est absent ou en erreur. */
    public static void open(Screen parent) {
        if (!available()) return;
        MinecraftClient client = MinecraftClient.getInstance();
        try {
            Screen screen = (Screen) Class.forName(MODS_SCREEN)
                    .getConstructor(Screen.class)
                    .newInstance(parent);
            client.setScreen(screen);
        } catch (Throwable t) {
            // une version de Mod Menu au constructeur différent ne doit jamais
            // faire tomber le menu pause : on renonce en le disant au log.
            gg.echelon.harbor.Harbor.LOGGER.warn(
                    "Harbor — ouverture de Mod Menu impossible : {}", t.toString());
        }
    }

    // ══ REPLAYMOD ═════════════════════════════════════════════════════════
    // Même problème, autre porte : ReplayMod pose son bouton « Replay Viewer »
    // sur le TitleScreen vanilla. C'est l'écran d'où l'on charge un
    // enregistrement, où l'on pose les trajectoires de caméra et d'où l'on
    // lance le rendu MP4 — sans lui, ReplayMod enregistre mais on ne peut rien
    // en faire. On l'ouvre donc depuis le menu Harbor.

    private static final String RM_MODULE = "com.replaymod.replay.ReplayModReplay";
    private static final String RM_VIEWER = "com.replaymod.replay.gui.screen.GuiReplayViewer";

    private static Boolean replayPresent;

    /** vrai si ReplayMod est chargé. */
    public static boolean replayAvailable() {
        if (replayPresent == null) {
            try {
                Class.forName(RM_VIEWER);
                replayPresent = true;
            } catch (Throwable t) {
                replayPresent = false;
            }
        }
        return replayPresent;
    }

    /**
     * Ouvre le Replay Viewer de ReplayMod.
     *
     * <p>{@code new GuiReplayViewer(ReplayModReplay.instance).toMinecraft()}
     * rend un {@link Screen} standard : la GUI de ReplayMod n'hérite pas de
     * {@code Screen}, elle en fabrique un. Signature relevée sur le jar
     * 1.21-2.6.27, pas devinée.</p>
     */
    // ── CONTRÔLES D'ENREGISTREMENT ────────────────────────────────────────
    // Mécanique RELEVÉE AU BYTECODE de GuiRecordingControls (2.6.27) : les
    // boutons officiels ne font qu'ajouter des MARQUEURS DE COUPE via
    // PacketListener.addMarker (méthode PUBLIQUE) — « _RM_END_CUT » suspend,
    // « _RM_START_CUT » reprend ; la coupe est appliquée à la sauvegarde.
    // L'état pause/stop est purement UI : on tient le nôtre, remis à zéro
    // quand l'enregistrement change (nouvelle session = nouveau listener).

    private static final String RM_RECORDING = "com.replaymod.recording.ReplayModRecording";
    private static java.lang.ref.WeakReference<Object> lastListener = new java.lang.ref.WeakReference<>(null);
    private static boolean recPaused;
    /** total déjà coupé (ms) + début de la coupe en cours — pour afficher la
     *  durée EFFECTIVE du film (le brut continue de tourner pendant une
     *  suspension, c'est la coupe à la sauvegarde qui l'enlève : le chrono,
     *  lui, doit se figer, sinon « ça ne suspend pas » à l'œil). */
    private static long cutTotalMs, pauseStartMs;

    /** PacketListener de l'enregistrement en cours, null si aucun. */
    private static Object listener() {
        if (!replayAvailable()) return null;
        try {
            Object module = Class.forName(RM_RECORDING).getField("instance").get(null);
            if (module == null) return null;
            Object handler = module.getClass().getMethod("getConnectionEventHandler").invoke(module);
            Object listener = handler.getClass().getMethod("getPacketListener").invoke(handler);
            if (listener != lastListener.get()) {   // nouvelle session → état neuf
                lastListener = new java.lang.ref.WeakReference<>(listener);
                recPaused = false;
                cutTotalMs = pauseStartMs = 0L;
            }
            return listener;
        } catch (Throwable t) {
            return null;
        }
    }

    /** vrai si une session est en cours d'enregistrement. */
    public static boolean recordingActive() { return listener() != null; }

    /**
     * Les CONTRÔLES OFFICIELS de ReplayMod ({@code GuiRecordingControls}) —
     * c'est LEUR champ {@code paused} que lit l'indicateur « Recording » du
     * mod. Poser nos marqueurs sans basculer cet état laissait l'indicateur
     * tourner : « ça ne fait rien sur le mod ». On pilote donc l'état officiel
     * (champ privé + updateState, via réflexion gardée) EN PLUS des marqueurs.
     */
    private static Object controls() {
        if (!replayAvailable()) return null;
        try {
            Object module = Class.forName(RM_RECORDING).getField("instance").get(null);
            if (module == null) return null;
            Object handler = module.getClass().getMethod("getConnectionEventHandler").invoke(module);
            var f = handler.getClass().getDeclaredField("guiControls");
            f.setAccessible(true);
            return f.get(handler);
        } catch (Throwable t) {
            return null;
        }
    }

    /** vrai si l'enregistrement est suspendu — lu chez ReplayMod (source de
     *  vérité unique), repli sur notre drapeau si l'accès échoue. */
    public static boolean recordingPaused() {
        Object c = controls();
        if (c != null) {
            try { return (Boolean) c.getClass().getMethod("isPaused").invoke(c); }
            catch (Throwable ignored) { }
        }
        return recPaused;
    }

    private static long rawDuration(Object l) {
        try {
            return (Long) l.getClass().getMethod("getCurrentDuration").invoke(l);
        } catch (Throwable t) {
            return 0L;
        }
    }

    /** durée EFFECTIVE du film (ms) : brut − coupes — figée en suspension. */
    public static long recordingDuration() {
        Object l = listener();
        if (l == null) return 0L;
        long raw = rawDuration(l);
        long cut = cutTotalMs + (recPaused ? Math.max(0, raw - pauseStartMs) : 0);
        return Math.max(0, raw - cut);
    }

    /** suspend / reprend l'enregistrement (marqueurs de coupe officiels). */
    public static void toggleRecordingPause() {
        Object l = listener();
        if (l == null) return;
        try {
            boolean paused = recordingPaused();
            long raw = rawDuration(l);
            l.getClass().getMethod("addMarker", String.class)
                    .invoke(l, paused ? "_RM_START_CUT" : "_RM_END_CUT");
            if (paused) cutTotalMs += Math.max(0, raw - pauseStartMs);   // fin de coupe
            else pauseStartMs = raw;                                     // début de coupe
            recPaused = !paused;
            // bascule de l'ÉTAT OFFICIEL : l'indicateur du mod suit, ses
            // boutons injectés aussi — c'est ça, « agir sur le mod ».
            Object c = controls();
            if (c != null) {
                try {
                    var fp = c.getClass().getDeclaredField("paused");
                    fp.setAccessible(true);
                    fp.setBoolean(c, !paused);
                    var us = c.getClass().getDeclaredMethod("updateState");
                    us.setAccessible(true);
                    us.invoke(c);
                } catch (Throwable t) {
                    gg.echelon.harbor.Harbor.LOGGER.warn(
                            "Harbor — état ReplayMod non basculé : {}", t.toString());
                }
            }
            MinecraftClient client = MinecraftClient.getInstance();
            if (client.player != null) {
                client.player.sendMessage(net.minecraft.text.Text.literal(
                        recPaused ? "§e⏸ Enregistrement suspendu — /replay pour reprendre"
                                  : "§a▶ Enregistrement repris"), true);
            }
        } catch (Throwable t) {
            gg.echelon.harbor.Harbor.LOGGER.warn(
                    "Harbor — pause d'enregistrement impossible : {}", t.toString());
        }
    }

    /**
     * DÉFAUT HARBOR : l'enregistrement automatique est COUPÉ (décision patron).
     * ReplayMod filmait toute session dès la connexion — d'où des fichiers
     * inachevés à chaque fermeture, et la fenêtre « voulez-vous récupérer cet
     * enregistrement ? » au lancement suivant. Le joueur démarre désormais son
     * film quand il le décide, depuis la page Replay.
     *
     * <p>Appliqué UNE SEULE FOIS (marqueur {@code config/harbor-replay.done})
     * : si le joueur réactive l'enregistrement auto dans les réglages, on ne le
     * réécrase jamais.</p>
     */
    public static void applyRecordingDefaults() {
        if (!replayAvailable()) return;
        java.nio.file.Path marker = java.nio.file.Path.of("config", "harbor-replay.done");
        if (java.nio.file.Files.exists(marker)) return;
        try {
            Object mod = Class.forName("com.replaymod.core.ReplayMod").getField("instance").get(null);
            if (mod == null) return;
            Object reg = mod.getClass().getMethod("getSettingsRegistry").invoke(mod);
            Object key = Class.forName("com.replaymod.recording.Setting")
                    .getField("AUTO_START_RECORDING").get(null);
            var set = reg.getClass().getMethod("set",
                    Class.forName("com.replaymod.core.SettingsRegistry$SettingKey"), Object.class);
            set.invoke(reg, key, Boolean.FALSE);
            reg.getClass().getMethod("save").invoke(reg);
            java.nio.file.Files.createDirectories(marker.getParent());
            java.nio.file.Files.writeString(marker, "auto-record off (Harbor)");
            gg.echelon.harbor.Harbor.LOGGER.info(
                    "Harbor — enregistrement automatique de ReplayMod désactivé (défaut Harbor).");
        } catch (Throwable t) {
            gg.echelon.harbor.Harbor.LOGGER.warn(
                    "Harbor — défaut d'enregistrement non appliqué : {}", t.toString());
        }
    }

    /** démarre un enregistrement sur la connexion en cours (page Replay). */
    public static void startRecording() {
        if (!replayAvailable() || recordingActive()) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.getNetworkHandler() == null) return;
        try {
            Object module = Class.forName(RM_RECORDING).getField("instance").get(null);
            if (module == null) return;
            Object conn = client.getNetworkHandler().getConnection();
            module.getClass().getMethod("initiateRecording",
                    net.minecraft.network.ClientConnection.class).invoke(module, conn);
            cutTotalMs = pauseStartMs = 0L;
            recPaused = false;
            if (client.player != null) {
                client.player.sendMessage(net.minecraft.text.Text.literal(
                        "§c● §fEnregistrement démarré"), true);
            }
        } catch (Throwable t) {
            gg.echelon.harbor.Harbor.LOGGER.warn(
                    "Harbor — démarrage d'enregistrement impossible : {}", t.toString());
        }
    }

    public static void openReplayViewer() {
        if (!replayAvailable()) return;
        MinecraftClient client = MinecraftClient.getInstance();
        try {
            Object module = Class.forName(RM_MODULE).getField("instance").get(null);
            if (module == null) return;
            Object gui = Class.forName(RM_VIEWER)
                    .getConstructors()[0].newInstance(module);
            Screen screen = (Screen) gui.getClass().getMethod("toMinecraft").invoke(gui);
            client.setScreen(screen);
        } catch (Throwable t) {
            gg.echelon.harbor.Harbor.LOGGER.warn(
                    "Harbor — ouverture du Replay Viewer impossible : {}", t.toString());
        }
    }
}
