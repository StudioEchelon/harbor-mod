package gg.echelon.harbor.client;

import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import gg.echelon.harbor.util.SafeIO;

/**
 * Réglages de la voix de proximité, persistés dans {@code config/harbor-voice.json}
 * (JSON écrit à la main, même recette que {@link WailaOptions}/{@link ChatLayout}).
 *
 * <p>Pour l'instant : le nom lisible du mixer d'entrée choisi ({@code ""} = micro
 * par défaut du système). {@link Voice} tente d'ouvrir ce mixer ; s'il a disparu
 * (débranché), il retombe proprement sur le défaut.</p>
 */
public final class VoiceOptions {

    /** nom du mixer d'entrée choisi ; vide = périphérique par défaut. */
    public static String device = "";

    private static boolean loaded = false;

    private VoiceOptions() {}

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("harbor-voice.json");
    }

    public static void load() {
        if (loaded) return;
        loaded = true;
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            String json = Files.readString(f);
            device = str(json, "device", "");
        } catch (IOException | RuntimeException ignored) {}
    }

    public static void save() {
        String json = "{\n  \"device\": \"" + esc(device == null ? "" : device) + "\"\n}\n";
        try {
            SafeIO.writeString(file(), json);
        } catch (IOException ignored) {}
    }

    private static String esc(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String str(String json, String key, String def) {
        Matcher m = Pattern.compile("\"" + key + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(json);
        return m.find() ? m.group(1).replace("\\\"", "\"").replace("\\\\", "\\") : def;
    }
}
