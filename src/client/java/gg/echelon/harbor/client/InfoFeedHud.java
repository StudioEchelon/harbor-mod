package gg.echelon.harbor.client;

import gg.echelon.harbor.network.InfoFeedPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.List;

/**
 * FIL D'INFOS : tout le bruit systémique du mod (progression, événements,
 * gains, récompenses, machines…) s'affiche ICI et plus dans le chat, qui
 * redevient un canal de discussion lisible. Même principe que
 * {@link JoinFeedHud}, généralisé : pastille navy arrondie, liseré accent,
 * fondu d'entrée + glissement, ~7 s de vie puis fondu de sortie, 6 lignes
 * visibles max, et REGROUPEMENT des messages identiques répétés (« ×3 ») au
 * lieu de les empiler.
 *
 * <p>Alimenté par {@link InfoFeedPayload}, poussé côté serveur par
 * {@code game.Notify} — le point de passage unique qui classe chaque message
 * (chat / fil d'infos / barre d'action / titre).
 *
 * <p>PERF : zéro allocation par frame. Le {@link OrderedText} de chaque entrée
 * et sa largeur sont calculés à la réception (et re-calculés uniquement quand le
 * compteur « ×N » change) ; le rendu ne fait que lire. Tant qu'aucune entrée
 * n'entre ni ne sort, rien n'est reconstruit.
 *
 * <p>Réglages : élément à part entière de l'éditeur de HUD
 * ({@link HudEditScreen}) — visibilité, position, échelle, teinte, via
 * {@link HudOptions#infoFeed}.
 */
public final class InfoFeedHud {

    private static final long LIFE_MS = 7000, FADE_IN_MS = 180, FADE_OUT_MS = 400;
    private static final int MAX = 6;
    /** largeur max d'une pastille (le texte est replié, on garde la 1re ligne). */
    private static final int MAX_TEXT_W = 190;
    private static final int NAVY = 0x0D181E, INK = 0xD7E3EA, ACCENT = 0x54C8E6;
    private static final int PAD_X = 7, LINE_H = 13, GAP = 3, BAR_W = 2;

    private static final class Entry {
        final Text raw;            // texte d'origine, sert à dédupliquer
        final String key;          // getString() figé, comparaison sans alloc au push
        final int accent;
        OrderedText line;          // rendu mis en cache
        int width;
        int count = 1;
        long spawnMs;

        Entry(Text raw, String key, int accent) {
            this.raw = raw; this.key = key; this.accent = accent;
            this.spawnMs = System.currentTimeMillis();
        }
    }

    /** liste (pas de Deque) : l'accès indexé évite un itérateur par frame. */
    private static final List<Entry> FEED = new ArrayList<>(MAX + 1);

    private InfoFeedHud() {}

    public static void init() {
        ClientPlayNetworking.registerGlobalReceiver(InfoFeedPayload.ID, (payload, ctx) ->
                ctx.client().execute(() -> push(payload.text(), payload.accent())));
        ClientPerf.hud("info-feed-hud", (c, tick) -> render(c));
    }

    /**
     * Empile une entrée. Si le MÊME texte est déjà affiché, on ne l'empile pas :
     * on incrémente son « ×N » et on relance sa durée de vie — c'est ce qui
     * empêche le fil de se remplir de doublons (gains d'Or en rafale, machines).
     */
    public static void push(Text text, int accent) {
        if (text == null) return;
        String key = text.getString();
        if (key.isEmpty()) return;
        long now = System.currentTimeMillis();

        synchronized (FEED) {
            for (int i = 0; i < FEED.size(); i++) {
                Entry e = FEED.get(i);
                if (!e.key.equals(key)) continue;
                e.count++;
                e.spawnMs = now;
                e.line = null;                       // invalidé : rebuild au prochain rendu
                if (i != FEED.size() - 1) {          // remonte en bas de pile (plus récente)
                    FEED.remove(i);
                    FEED.add(e);
                }
                return;
            }
            FEED.add(new Entry(text, key, accent == 0 ? ACCENT : (accent & 0xFFFFFF)));
            while (FEED.size() > MAX) FEED.remove(0);
        }
    }

    /** (re)construit le rendu d'une entrée — appelé UNIQUEMENT au changement. */
    private static void build(Entry e, TextRenderer tr) {
        Text t = e.count > 1
                ? Text.empty().setStyle(HarborUi.FONT).append(e.raw).append(" ×" + e.count)
                : Text.empty().setStyle(HarborUi.FONT).append(e.raw);
        List<OrderedText> lines = tr.wrapLines(t, MAX_TEXT_W);
        e.line = lines.isEmpty() ? OrderedText.EMPTY : lines.get(0);
        e.width = tr.getWidth(e.line);
    }

    private static void drawEntry(DrawContext ctx, TextRenderer tr, OrderedText line, int textW,
                                  int accent, int i, float a, int sw, int sh) {
        // repère PAR DÉFAUT : bord gauche, hauteur milieu d'écran (ancre ML).
        // La pile descend : la ligne 0 (plus ancienne) est en haut, la plus
        // récente en bas — sens de lecture, et l'arrivée ne décale rien.
        int w = textW + PAD_X * 2 + BAR_W;
        float x = 6 - (1f - a) * 8;                    // léger glissement depuis la gauche
        float y = sh / 2f - 46 + i * (LINE_H + GAP);

        HarborShaders.rrect(ctx, x, y, w, LINE_H, 5.5f,
                ((int) (0xB4 * a) << 24) | HudOptions.infoFeed.rgb(NAVY));
        HarborShaders.rrect(ctx, x + 2, y + 3, BAR_W, LINE_H - 6, 1f,
                ((int) (0xFF * a) << 24) | accent);
        ctx.drawText(tr, line, (int) (x + PAD_X + BAR_W), (int) (y + 3),
                ((int) (0xFF * a) << 24) | INK, false);
    }

    /** aperçu pour l'éditeur de HUD : 3 lignes factices, retourne la boîte écran. */
    public static float[] renderPreview(DrawContext ctx) {
        MinecraftClient mc = MinecraftClient.getInstance();
        TextRenderer tr = mc.textRenderer;
        Text[] demo = {
                Text.translatable("harbor.ui.hudedit.demo.info1").setStyle(HarborUi.FONT),
                Text.translatable("harbor.ui.hudedit.demo.info2").setStyle(HarborUi.FONT),
                Text.translatable("harbor.ui.hudedit.demo.info3").setStyle(HarborUi.FONT),
        };
        int[] accents = {ACCENT, 0xFFD060, 0x5AE68C};
        int sw = ctx.getScaledWindowWidth(), sh = ctx.getScaledWindowHeight();

        HudAnchors.push(ctx, HudOptions.infoFeed);
        float minX = sw, minY = sh, maxX = 0, maxY = 0;
        for (int i = 0; i < demo.length; i++) {
            List<OrderedText> lines = tr.wrapLines(demo[i], MAX_TEXT_W);
            OrderedText line = lines.isEmpty() ? OrderedText.EMPTY : lines.get(0);
            int textW = tr.getWidth(line);
            drawEntry(ctx, tr, line, textW, accents[i], i, 1f, sw, sh);
            float x = 6, y = sh / 2f - 46 + i * (LINE_H + GAP), w = textW + PAD_X * 2 + BAR_W;
            minX = Math.min(minX, x); minY = Math.min(minY, y);
            maxX = Math.max(maxX, x + w); maxY = Math.max(maxY, y + LINE_H);
        }
        HudAnchors.pop(ctx);
        return HudAnchors.mapBox(HudOptions.infoFeed, sw, sh, minX, minY, maxX - minX, maxY - minY);
    }

    private static void render(DrawContext ctx) {
        if (!HudOptions.infoFeed.visible) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.options.hudHidden) return;
        TextRenderer tr = mc.textRenderer;
        long now = System.currentTimeMillis();

        synchronized (FEED) {
            if (FEED.isEmpty()) return;
            // purge sans lambda ni itérateur (removeIf alloue un Predicate ici)
            for (int i = FEED.size() - 1; i >= 0; i--) {
                if (now - FEED.get(i).spawnMs > LIFE_MS) FEED.remove(i);
            }
            if (FEED.isEmpty()) return;

            int sw = ctx.getScaledWindowWidth(), sh = ctx.getScaledWindowHeight();
            HudAnchors.push(ctx, HudOptions.infoFeed);
            for (int i = 0; i < FEED.size(); i++) {
                Entry e = FEED.get(i);
                if (e.line == null) build(e, tr);
                long age = now - e.spawnMs;
                float a = age < FADE_IN_MS ? age / (float) FADE_IN_MS
                        : (age > LIFE_MS - FADE_OUT_MS ? (LIFE_MS - age) / (float) FADE_OUT_MS : 1f);
                a = MathHelper.clamp(a, 0f, 1f);
                if (a <= 0.05f) continue;   // alpha ~0 : le drawText vanilla le rendrait opaque
                drawEntry(ctx, tr, e.line, e.width, e.accent, i, a, sw, sh);
            }
            HudAnchors.pop(ctx);
        }
    }
}
