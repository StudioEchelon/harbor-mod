package gg.echelon.harbor.client;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.util.math.MathHelper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import gg.echelon.harbor.util.SafeIO;

/**
 * Réglages du HUD WAILA, persistés dans {@code config/harbor-waila.json}
 * (JSON écrit à la main, même recette que {@link ChatLayout} — pas de lib).
 */
public final class WailaOptions {

    /** positions possibles du panneau. */
    public enum Pos {
        TOP("harbor.ui.options.waila.pos.top"), BOTTOM("harbor.ui.options.waila.pos.bottom"), TOP_LEFT("harbor.ui.options.waila.pos.top_left"), TOP_RIGHT("harbor.ui.options.waila.pos.top_right");

        /** clé de traduction du label. */
        public final String label;
        Pos(String label) { this.label = label; }
    }

    public static boolean enabled = true;
    public static Pos pos = Pos.TOP;
    /** opacité globale du panneau, 0.2 → 1.0. */
    public static float opacity = 1.0f;
    /** échelle du panneau, 0.6 → 1.8 (1.0 = taille de référence). */
    public static float scale = 1.0f;

    private static boolean loaded = false;

    private WailaOptions() {}

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("harbor-waila.json");
    }

    public static void load() {
        if (loaded) return;
        loaded = true;
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            String json = Files.readString(f);
            enabled = num(json, "enabled", 1) >= 0.5;
            int p = (int) num(json, "pos", 0);
            pos = Pos.values()[MathHelper.clamp(p, 0, Pos.values().length - 1)];
            opacity = (float) MathHelper.clamp(num(json, "opacity", 1.0), 0.2, 1.0);
            scale = (float) MathHelper.clamp(num(json, "scale", 1.0), 0.6, 1.8);
        } catch (IOException | RuntimeException ignored) {}
    }

    public static void save() {
        String json = "{\n"
                + "  \"enabled\": " + (enabled ? 1 : 0) + ",\n"
                + "  \"pos\": " + pos.ordinal() + ",\n"
                + "  \"opacity\": " + String.format(java.util.Locale.ROOT, "%.3f", opacity) + ",\n"
                + "  \"scale\": " + String.format(java.util.Locale.ROOT, "%.3f", scale) + "\n"
                + "}\n";
        try {
            SafeIO.writeString(file(), json);
        } catch (IOException ignored) {}
    }

    private static double num(String json, String key, double def) {
        Matcher m = Pattern.compile("\"" + key + "\"\\s*:\\s*(-?[0-9.]+)").matcher(json);
        return m.find() ? Double.parseDouble(m.group(1)) : def;
    }
}
