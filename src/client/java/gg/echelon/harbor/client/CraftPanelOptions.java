package gg.echelon.harbor.client;

import gg.echelon.harbor.util.SafeIO;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Repli de la grille de craft 2×2 de l'inventaire survie, persisté dans
 * {@code config/harbor-craft-panel.json} — même recette que
 * {@link WikiPanelOptions} / {@link WailaOptions} (JSON écrit à la main, aucune
 * lib, écriture atomique {@link SafeIO}).
 *
 * <p>Le réglage DOIT survivre à la fermeture de l'écran : un joueur qui replie
 * le craft ne veut pas le redemander à chaque touche E, ni à chaque session.
 * D'où un fichier de config plutôt qu'un champ d'écran (l'{@code InventoryScreen}
 * est reconstruit à chaque ouverture).</p>
 */
public final class CraftPanelOptions {

    /** grille 2×2 repliée (le bloc est remplacé par la plaque d'état). */
    public static boolean collapsed = false;

    private static boolean loaded = false;

    private CraftPanelOptions() {}

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("harbor-craft-panel.json");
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
