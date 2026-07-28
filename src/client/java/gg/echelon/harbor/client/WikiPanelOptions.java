package gg.echelon.harbor.client;

import gg.echelon.harbor.util.SafeIO;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Réglage du panneau wiki latéral, persisté dans
 * {@code config/harbor-wiki-panel.json} — même recette que
 * {@link WailaOptions} (JSON écrit à la main, pas de lib).
 *
 * <p>Un seul réglage : le repli. Certains joueurs veulent l'inventaire nu, et
 * ils ne veulent pas le redemander à chaque session.</p>
 */
public final class WikiPanelOptions {

    /** panneau replié (seul l'onglet de rappel reste visible). */
    public static boolean collapsed = false;

    private static boolean loaded = false;

    private WikiPanelOptions() {}

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("harbor-wiki-panel.json");
    }

    public static void load() {
        if (loaded) return;
        loaded = true;
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            collapsed = num(Files.readString(f), "collapsed", 0) >= 0.5;
        } catch (IOException | RuntimeException ignored) {}
    }

    public static void save() {
        try {
            SafeIO.writeString(file(), "{\n  \"collapsed\": " + (collapsed ? 1 : 0) + "\n}\n");
        } catch (IOException ignored) {}
    }

    private static double num(String json, String key, double def) {
        Matcher m = Pattern.compile("\"" + key + "\"\\s*:\\s*(-?[0-9.]+)").matcher(json);
        return m.find() ? Double.parseDouble(m.group(1)) : def;
    }
}
