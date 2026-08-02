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
 * Réglages des HUDs custom, persistés dans {@code config/harbor-huds.json}
 * (JSON écrit à la main, même recette que {@link WailaOptions} — pas de lib).
 * Depuis l'éditeur de HUD ({@link HudEditScreen}), chaque HUD porte en plus de
 * visible/échelle : une ANCRE (9 points de l'écran), un OFFSET en px GUI
 * relatif à l'ancre, et une TEINTE optionnelle (RGB, -1 = couleur DA par
 * défaut) appliquée aux fonds/pastilles — jamais au texte.
 *
 * <p>Les clés JSON {@code <id>_visible} / {@code <id>_scale} sont inchangées :
 * un ancien fichier migre tout seul (ancre/offset/teinte prennent leurs
 * défauts). La teinte du chat vit ici aussi ({@link #tint_chat}) — sa position
 * reste dans {@link ChatLayout} (config/harbor-chat.json).
 */
public final class HudOptions {

    // ── les 9 ancres : colonne = a % 3 (0 gauche, 1 centre, 2 droite),
    //                    ligne  = a / 3 (0 haut, 1 milieu, 2 bas) ──
    public static final int TL = 0, TC = 1, TR = 2,
                            ML = 3, MC = 4, MR = 5,
                            BL = 6, BC = 7, BR = 8;

    /** réglages d'UN hud : visible + échelle + ancre/offset + teinte. */
    public static final class Hud {
        public final String id;
        public final int defAnchor;
        /** visible à l'installation ? (les overlays PvP sont opt-in : on n'impose
         *  rien à l'écran d'un joueur qui ne les a pas demandés). */
        public final boolean defVisible;
        public boolean visible;
        public float scale = 1.0f;
        public int anchor;
        public float offX = 0, offY = 0;
        /** RGB (0xRRGGBB) ou -1 = couleur DA par défaut. */
        public int tint = -1;

        Hud(String id, int defAnchor) { this(id, defAnchor, true); }

        Hud(String id, int defAnchor, boolean defVisible) {
            this.id = id;
            this.defAnchor = defAnchor;
            this.defVisible = defVisible;
            this.visible = defVisible;
            this.anchor = defAnchor;
        }

        public void reset() {
            visible = defVisible; scale = 1.0f;
            anchor = defAnchor; offX = 0; offY = 0; tint = -1;
        }

        /** couleur de fond effective : teinte du joueur, sinon la couleur DA. */
        public int rgb(int defRgb) {
            return tint == -1 ? (defRgb & 0xFFFFFF) : (tint & 0xFFFFFF);
        }
    }

    public static final Hud toast       = new Hud("toast", BC);
    public static final Hud achievement = new Hud("achievement", TR);
    public static final Hud quest       = new Hud("quest", TL);
    public static final Hud clanEvent   = new Hud("clanEvent", TR);
    public static final Hud worldEvent  = new Hud("worldEvent", TC);
    public static final Hud oceanEvent  = new Hud("oceanEvent", TC);
    public static final Hud voyage      = new Hud("voyage", TR);
    public static final Hud tpRequest   = new Hud("tpRequest", TC);
    public static final Hud thanks      = new Hud("thanks", BC);
    public static final Hud joinFeed    = new Hud("joinFeed", BR);
    /** FIL D'INFOS : tout le bruit systémique détourné du chat ({@link InfoFeedHud}). */
    public static final Hud infoFeed    = new Hud("infoFeed", ML);
    public static final Hud jobToast    = new Hud("jobToast", TR);
    public static final Hud jobXp       = new Hud("jobXp", BC);
    public static final Hud sidebar     = new Hud("sidebar", MR);
    public static final Hud combo       = new Hud("combo", MC);
    /** FIRESTREAK : barre de série de CONNEXIONS ({@link FirestreakHud}).
     *  Rien à voir avec la série de votes. */
    public static final Hud firestreak  = new Hud("firestreak", TL);

    // ── overlays PvP (classiques Lunar/Badlion, DA Harbor) ──
    // Tous MASQUÉS par défaut sauf `effects` : on n'impose rien à l'écran d'un
    // joueur qui ne les a pas demandés. Ils se rangent en colonne en haut-gauche
    // (offsets naturels 4/20/36/52/68) et ne se recouvrent donc pas entre eux.
    public static final Hud fps        = new Hud("fps", TL, false);
    public static final Hud cps        = new Hud("cps", TL, false);
    public static final Hud ping       = new Hud("ping", TL, false);
    public static final Hud coords     = new Hud("coords", TL, false);
    public static final Hud speed      = new Hud("speed", TL, false);
    /** résumé armure + mains — VISIBLE par défaut (demande direction). */
    public static final Hud armor      = new Hud("armor", BR, true);
    /** SEUL overlay PvP visible par défaut (remplace l'affichage vanilla). */
    public static final Hud effects    = new Hud("effects", TR, true);
    public static final Hud keystrokes = new Hud("keystrokes", ML, false);
    public static final Hud target     = new Hud("target", TC, false);
    /** billboard MONDE : ni ancre ni offset ne veulent dire quoi que ce soit. */
    public static final Hud waypoint   = new Hud("waypoint", MC, true);

    /** teinte du fond de panneau du chat (RGB, -1 = navy DA). Position → ChatLayout. */
    public static int tint_chat = -1;

    static final Hud[] ALL = {
            toast, achievement, quest, clanEvent, worldEvent, oceanEvent,
            voyage, tpRequest, thanks, joinFeed, infoFeed, jobToast, jobXp, sidebar, combo,
            firestreak,
            fps, cps, ping, coords, speed, armor, effects, keystrokes, target, waypoint
    };

    private static boolean loaded = false;

    private HudOptions() {}

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("harbor-huds.json");
    }

    public static void load() {
        if (loaded) return;
        loaded = true;
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            String json = Files.readString(f);
            for (Hud h : ALL) {
                // tolérance PAR HUD : un token corrompu (fichier édité à la main)
                // ne doit pas remettre aux défauts tous les HUDs SUIVANTS — que
                // save() (Échap de l'éditeur) aurait ensuite écrits pour de bon.
                try {
                    h.visible = num(json, h.id + "_visible", h.defVisible ? 1 : 0) >= 0.5;
                    h.scale = clampScale(num(json, h.id + "_scale", 1.0));
                    h.anchor = MathHelper.clamp((int) num(json, h.id + "_anchor", h.defAnchor), 0, 8);
                    h.offX = (float) num(json, h.id + "_x", 0);
                    h.offY = (float) num(json, h.id + "_y", 0);
                    h.tint = (int) num(json, h.id + "_tint", -1);
                    if (h.tint != -1) h.tint &= 0xFFFFFF;
                } catch (RuntimeException ignored) {}
            }
            tint_chat = (int) num(json, "chat_tint", -1);
            if (tint_chat != -1) tint_chat &= 0xFFFFFF;
        } catch (IOException | RuntimeException ignored) {}
    }

    public static void save() {
        StringBuilder sb = new StringBuilder("{\n");
        for (Hud h : ALL) {
            sb.append(kv(h.id + "_visible", h.visible ? 1 : 0))
              .append(kvF(h.id + "_scale", h.scale))
              .append(kv(h.id + "_anchor", h.anchor))
              .append(kvF(h.id + "_x", h.offX))
              .append(kvF(h.id + "_y", h.offY))
              .append(kv(h.id + "_tint", h.tint));
        }
        sb.append(kv("chat_tint", tint_chat));
        sb.append("  \"_end\": 0\n}\n");
        try {
            SafeIO.writeString(file(), sb.toString());
        } catch (IOException ignored) {}
    }

    public static float clampScale(double v) {
        return (float) MathHelper.clamp(v, 0.5, 2.0);
    }

    private static String kv(String key, int v) {
        return "  \"" + key + "\": " + v + ",\n";
    }

    private static String kvF(String key, float v) {
        return "  \"" + key + "\": " + String.format(java.util.Locale.ROOT, "%.3f", v) + ",\n";
    }

    private static double num(String json, String key, double def) {
        Matcher m = Pattern.compile("\"" + key + "\"\\s*:\\s*(-?[0-9.]+)").matcher(json);
        return m.find() ? Double.parseDouble(m.group(1)) : def;
    }
}
