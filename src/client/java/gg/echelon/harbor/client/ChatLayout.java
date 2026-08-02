package gg.echelon.harbor.client;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.MathHelper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import gg.echelon.harbor.util.SafeIO;

/**
 * Position + taille du chat, librement choisies par le joueur (drag direct
 * dans ChatScreenMixin). Persisté dans config/harbor-chat.json (JSON écrit à
 * la main, pas de lib). La taille pilote les options vanilla chatWidth /
 * chatHeightFocused ; l'offset est appliqué par ChatHudMixin.
 */
public final class ChatLayout {

    /** décalage (px GUI) par rapport à la position vanilla (2, bas-40). */
    public static float offX = 0, offY = 0;

    /**
     * Redimensionnement à la souris. Désactivé par défaut : les poignées
     * (bords + coin + pilule) étaient dessinées en permanence au-dessus du
     * chat, ce qui encombrait l'écran pour un réglage qu'on touche une fois.
     * Activé depuis le panneau ⚙ de la barre de chat.
     */
    public static boolean mouseResize = false;

    private static boolean loaded = false;
    private static double pendingWidth = -1, pendingHeight = -1;

    private ChatLayout() {}

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("harbor-chat.json");
    }

    /** lecture paresseuse ; les tailles sont poussées dans les options vanilla. */
    public static void load() {
        if (loaded) return;
        loaded = true;
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            String json = Files.readString(f);
            offX = (float) num(json, "x", 0);
            offY = (float) num(json, "y", 0);
            mouseResize = num(json, "mouseResize", 0) != 0;
            pendingWidth = num(json, "width", -1);
            pendingHeight = num(json, "height", -1);
        } catch (IOException ignored) {}
        applyPendingSize();
    }

    /** applique width/height chargés aux options vanilla (si dispo). */
    private static void applyPendingSize() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || mc.options == null) return;
        if (pendingWidth >= 0) mc.options.getChatWidth().setValue(MathHelper.clamp(pendingWidth, 0.0, 1.0));
        if (pendingHeight >= 0) mc.options.getChatHeightFocused().setValue(MathHelper.clamp(pendingHeight, 0.0, 1.0));
        pendingWidth = pendingHeight = -1;
    }

    public static void save() {
        MinecraftClient mc = MinecraftClient.getInstance();
        String json = "{\n"
                + "  \"x\": " + fmt(offX) + ",\n"
                + "  \"y\": " + fmt(offY) + ",\n"
                + "  \"mouseResize\": " + (mouseResize ? 1 : 0) + ",\n"
                + "  \"width\": " + fmt(mc.options.getChatWidth().getValue().floatValue()) + ",\n"
                + "  \"height\": " + fmt(mc.options.getChatHeightFocused().getValue().floatValue()) + "\n"
                + "}\n";
        try {
            SafeIO.writeString(file(), json);
        } catch (IOException ignored) {}
    }

    /** garde le panneau visible : clamp de l'offset selon la fenêtre. */
    public static void clamp(int screenW, int screenH, float panelW, float panelH) {
        // position vanilla du panneau : x=2, bas = screenH-40
        offX = MathHelper.clamp(offX, -2, screenW - panelW - 2);
        offY = MathHelper.clamp(offY, -(screenH - 40 - panelH) + 2, 38);
    }

    // ── mini-parseur : "clé": nombre ─────────────────────────────────────────
    private static double num(String json, String key, double def) {
        Matcher m = Pattern.compile("\"" + key + "\"\\s*:\\s*(-?[0-9.]+)").matcher(json);
        return m.find() ? Double.parseDouble(m.group(1)) : def;
    }

    private static String fmt(float v) {
        return String.format(java.util.Locale.ROOT, "%.3f", v);
    }
}
