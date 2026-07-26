package gg.echelon.harbor.client;

import net.minecraft.text.OrderedText;
import net.minecraft.text.Style;
import net.minecraft.text.Text;
import net.minecraft.text.TextColor;

import java.util.ArrayList;
import java.util.List;

/**
 * Modèle de texte riche de la barre de chat (100 % client). Maintient une liste
 * d'intervalles colorés [start, end) alignés sur le texte tapé, remise à jour à
 * chaque édition (insertion / suppression au milieu → décalage propre des
 * intervalles). Fournit le rendu WYSIWYG (le joueur voit ses couleurs pendant
 * qu'il tape) et l'encodage envoyé au serveur.
 *
 * <p>Zéro allocation quand rien ne bouge : le rendu est mis en cache tant que le
 * texte visible et la version des intervalles ne changent pas.
 */
public final class ChatColors {

    /** couleur par défaut du texte de saisie (clair sur la pilule navy). */
    private static final int DEFAULT = 0xEDECE6;
    private static final Style FONT = HarborUi.FONT;

    /** palette soignée (harmonieuse) — inclut le vert Harbor 0x5AE68C. */
    public static final int[] PALETTE = {
            0xFFFFFF, 0xB8C2CC, 0x8A8073, 0xEAE2FF, 0xF0EAD8,
            0x5AE68C, 0x9AE66E, 0x7CFFE8, 0x2AA88C, 0x54C8E6,
            0x8FD8FF, 0x2B5BE2, 0xB2A2E8, 0xC88AFF, 0xE24A6A,
            0xD64538, 0xFF7A5A, 0xF25C2A, 0xF2B33D, 0xFFD060,
    };

    /** intervalle coloré : [start, end) → rgb. */
    private static final class Run {
        int start, end, rgb;
        Run(int s, int e, int c) { start = s; end = e; rgb = c; }
    }

    private static final List<Run> RUNS = new ArrayList<>();
    private static String lastText = "";
    private static int version = 0;

    /** droit de colorer (OP 2+ / 3 derniers rangs), poussé par le serveur. */
    public static volatile boolean allowed = false;

    private ChatColors() {}

    public static boolean hasColors() { return !RUNS.isEmpty(); }

    /** repart de zéro (ouverture de l'écran de chat / message envoyé). */
    public static void reset() {
        RUNS.clear();
        lastText = "";
        version++;
    }

    // ── ÉDITION : suivi du texte, décalage des intervalles ───────────────────

    /**
     * Aligne les intervalles sur le nouveau texte. Diff mono-bloc (préfixe +
     * suffixe communs) : un caractère inséré/supprimé au milieu décale les zones
     * colorées suivantes au lieu de les casser.
     */
    public static void sync(String cur) {
        if (cur == null) cur = "";
        if (cur.equals(lastText)) return;
        String old = lastText;
        int oldLen = old.length(), newLen = cur.length();
        int max = Math.min(oldLen, newLen);
        int p = 0;
        while (p < max && old.charAt(p) == cur.charAt(p)) p++;
        int s = 0;
        while (s < max - p && old.charAt(oldLen - 1 - s) == cur.charAt(newLen - 1 - s)) s++;
        int oldEnd = oldLen - s;              // fin de la zone modifiée (ancien repère)
        int delta = newLen - oldLen;

        for (int i = RUNS.size() - 1; i >= 0; i--) {
            Run r = RUNS.get(i);
            r.start = mapIndex(r.start, p, oldEnd, delta);
            r.end = mapIndex(r.end, p, oldEnd, delta);
            if (r.end <= r.start) RUNS.remove(i);
        }
        lastText = cur;
        version++;
    }

    private static int mapIndex(int x, int p, int oldEnd, int delta) {
        if (x <= p) return x;
        if (x >= oldEnd) return x + delta;
        return p;   // à l'intérieur de la zone éditée → replié sur son début
    }

    // ── APPLICATION D'UNE COULEUR ────────────────────────────────────────────

    public static void apply(int a, int b, int rgb) {
        if (!allowed) return;
        a = Math.max(0, Math.min(a, lastText.length()));
        b = Math.max(0, Math.min(b, lastText.length()));
        if (b <= a) return;
        clearRange(a, b);
        RUNS.add(new Run(a, b, rgb & 0xFFFFFF));
        normalize();
        version++;
    }

    public static void clear(int a, int b) {
        a = Math.max(0, Math.min(a, lastText.length()));
        b = Math.max(0, Math.min(b, lastText.length()));
        if (b <= a) return;
        clearRange(a, b);
        version++;
    }

    /** retire toute couleur dans [a, b) (troncature / découpe des runs). */
    private static void clearRange(int a, int b) {
        List<Run> add = new ArrayList<>();
        for (int i = RUNS.size() - 1; i >= 0; i--) {
            Run r = RUNS.get(i);
            if (r.end <= a || r.start >= b) continue;   // disjoint
            RUNS.remove(i);
            if (r.start < a) add.add(new Run(r.start, a, r.rgb));
            if (r.end > b) add.add(new Run(b, r.end, r.rgb));
        }
        RUNS.addAll(add);
    }

    private static void normalize() {
        RUNS.sort((x, y) -> Integer.compare(x.start, y.start));
        for (int i = RUNS.size() - 1; i > 0; i--) {
            Run prev = RUNS.get(i - 1), cur = RUNS.get(i);
            if (prev.rgb == cur.rgb && prev.end >= cur.start) {
                prev.end = Math.max(prev.end, cur.end);
                RUNS.remove(i);
            }
        }
    }

    // ── ENCODAGE POUR LE SERVEUR ─────────────────────────────────────────────

    private static final int NONE = Integer.MIN_VALUE;

    /**
     * Encode "start:end:rgb;…" ALIGNÉ sur le message tel que le serveur le
     * recevra. Vanilla normalise avant l'envoi (trim + espaces multiples
     * réduits à un + troncature à 256) : on rejoue exactement cette
     * transformation en transportant la couleur de chaque caractère, sinon les
     * intervalles se décaleraient d'un cran à la moindre double espace.
     */
    public static String encodeFor(String raw) {
        if (RUNS.isEmpty() || raw == null || raw.isEmpty()) return "";
        int n = raw.length();
        StringBuilder out = new StringBuilder(n);
        int[] col = new int[n];
        boolean pendingSpace = false, started = false;
        for (int i = 0; i < n; i++) {
            char c = raw.charAt(i);
            if (Character.isWhitespace(c)) { if (started) pendingSpace = true; continue; }
            if (pendingSpace) { out.append(' '); col[out.length() - 1] = NONE; pendingSpace = false; }
            out.append(c);
            col[out.length() - 1] = colorOrNone(i);
            started = true;
        }
        int len = Math.min(out.length(), 256);
        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (i < len) {
            int c = col[i];
            int j = i + 1;
            while (j < len && col[j] == c) j++;
            if (c != NONE) {
                if (sb.length() > 0) sb.append(';');
                sb.append(i).append(':').append(j).append(':').append(c);
            }
            i = j;
        }
        return sb.toString();
    }

    private static int colorOrNone(int abs) {
        for (int i = 0; i < RUNS.size(); i++) {
            Run r = RUNS.get(i);
            if (abs >= r.start && abs < r.end) return r.rgb;
        }
        return NONE;
    }

    // ── RENDU WYSIWYG (setRenderTextProvider) ────────────────────────────────

    private static String cacheSub = null;
    private static int cacheFirst = -1, cacheVer = -1;
    private static OrderedText cacheOut = OrderedText.EMPTY;

    /** couleur absolue d'un caractère (index dans le texte complet). */
    private static int colorAt(int abs) {
        for (int i = 0; i < RUNS.size(); i++) {
            Run r = RUNS.get(i);
            if (abs >= r.start && abs < r.end) return r.rgb;
        }
        return DEFAULT;
    }

    /**
     * Fourni à TextFieldWidget.setRenderTextProvider : reçoit la sous-chaîne
     * visible et l'index absolu de son premier caractère. Renvoie le texte
     * colorté run par run. Résultat caché tant que rien ne change.
     */
    public static OrderedText render(String sub, int firstIndex) {
        if (sub.equals(cacheSub) && firstIndex == cacheFirst && version == cacheVer) return cacheOut;
        build(sub, firstIndex);
        return cacheOut;
    }

    private static void build(String sub, int firstIndex) {
        net.minecraft.text.MutableText out = Text.empty();
        int n = sub.length();
        int i = 0;
        while (i < n) {
            int c = colorAt(firstIndex + i);
            int j = i + 1;
            while (j < n && colorAt(firstIndex + j) == c) j++;
            final String seg = sub.substring(i, j);
            final int rgb = c;
            out.append(Text.literal(seg).setStyle(FONT.withColor(TextColor.fromRgb(rgb))));
            i = j;
        }
        cacheSub = sub;
        cacheFirst = firstIndex;
        cacheVer = version;
        cacheOut = out.asOrderedText();
    }
}
