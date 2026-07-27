package gg.echelon.harbor.client;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.text.Text;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import gg.echelon.harbor.util.SafeIO;

/**
 * REGROUPEMENT DES MESSAGES IDENTIQUES.
 *
 * <p>Quand la même ligne se répète dans un canal, on n'empile pas N lignes :
 * l'entrée existante remonte en bas du chat et porte un badge {@code ×N}.
 * Ce fichier ne contient que l'état/les réglages + le cache de rendu ; la
 * détection vit dans {@link ClientChat#onMessage} et le dessin dans
 * {@code ChatHudMixin}.
 *
 * <p>Réglage persisté dans {@code config/harbor-chat.json} (même recette que
 * {@link WailaOptions} — JSON à la main, pas de lib).
 */
public final class ChatStack {

    /** regroupement actif (réglable dans l'écran d'options, onglet GÉNÉRAL). */
    public static boolean enabled = true;

    /** nb d'entrées récentes examinées pour trouver un doublon (attrape A A B A). */
    public static final int WINDOW = 3;
    /** au-delà, un message identique repart sur une nouvelle ligne (ms). */
    public static final long WINDOW_MS = 60_000L;

    /** date du dernier incrément (pilote le flash du badge). */
    public static volatile long flashAt = Long.MIN_VALUE;
    /** durée du pulse (ms). */
    public static final long FLASH_MS = 420L;

    // ── DA ────────────────────────────────────────────────────────────────
    public static final int NAVY = 0x0D181E;
    public static final int GREEN = 0x5AE68C;

    private static boolean loaded = false;

    private ChatStack() {}

    // ── cache des libellés « ×N » ────────────────────────────────────────
    // Zéro allocation par frame : le Text et sa largeur ne sont recalculés
    // qu'au changement de compteur (le chat, lui, se redessine en permanence).
    private static final int CACHE = 64;              // ×2 … ×65
    private static final Text[] LABELS = new Text[CACHE];
    private static final int[] WIDTHS = new int[CACHE];

    /** libellé du badge pour un compteur donné (mémoïsé). */
    public static Text label(int count) {
        int i = count - 2;
        if (i < 0) i = 0;
        if (i >= CACHE) return HarborUi.t("×" + count);   // spam extrême : hors cache
        Text t = LABELS[i];
        if (t == null) {
            t = HarborUi.t("×" + count);
            LABELS[i] = t;
        }
        return t;
    }

    /** largeur du badge, mesurée une seule fois par valeur de compteur. */
    public static int width(net.minecraft.client.font.TextRenderer tr, int count) {
        int i = count - 2;
        if (i < 0) i = 0;
        if (i >= CACHE) return tr.getWidth(label(count));
        int w = WIDTHS[i];
        if (w == 0) {
            w = tr.getWidth(label(count));
            WIDTHS[i] = w;
        }
        return w;
    }

    // ── persistance ──────────────────────────────────────────────────────
    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("harbor-chat.json");
    }

    public static void load() {
        if (loaded) return;
        loaded = true;
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            enabled = num(Files.readString(f), "stack", 1) >= 0.5;
        } catch (IOException | RuntimeException ignored) {}
    }

    public static void save() {
        try {
            SafeIO.writeString(file(), "{\n  \"stack\": " + (enabled ? 1 : 0) + "\n}\n");
        } catch (IOException ignored) {}
    }

    private static double num(String json, String key, double def) {
        Matcher m = Pattern.compile("\"" + key + "\"\\s*:\\s*(-?[0-9.]+)").matcher(json);
        return m.find() ? Double.parseDouble(m.group(1)) : def;
    }
}
