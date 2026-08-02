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
