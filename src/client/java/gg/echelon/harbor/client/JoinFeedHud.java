package gg.echelon.harbor.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Text;
import net.minecraft.text.TranslatableTextContent;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * FIL DE CONNEXIONS : les messages système « X a rejoint / a quitté la partie »
 * sont détournés du chat (bas-gauche) vers un petit fil discret en bas-DROITE,
 * au-dessus de la hotbar — « de l'autre côté ». Chaque entrée est une pastille
 * navy translucide arrondie « → Pseudo » (vert doux) ou « ← Pseudo » (rouge
 * doux), fondu d'entrée + léger glissement, ~6 s de vie puis fondu de sortie,
 * 5 lignes max (les vieilles poussent vers le haut). Text mis en cache à la
 * réception : zéro allocation par frame (patron {@link ToastHud}).
 *
 * <p>Le détournement vit dans {@code ChatHudMixin#harbor$joinFeed} : si le fil
 * est désactivé ({@link HudOptions#visible_joinFeed}), rien n'est intercepté et
 * les messages restent dans le chat vanilla — on ne les perd jamais.
 */
public final class JoinFeedHud {

    private static final long LIFE_MS = 6000, FADE_IN_MS = 180, FADE_OUT_MS = 300;
    private static final int MAX = 5;
    private static final int GREEN = 0x7FD8A0, RED = 0xE08A8A, NAVY = 0x0D181E;

    private static final class Entry {
        final Text label;      // « → Pseudo » / « ← Pseudo », traduit une fois
        final int accent;
        final long spawnMs;
        Entry(Text label, int accent) {
            this.label = label; this.accent = accent;
            this.spawnMs = System.currentTimeMillis();
        }
    }

    private static final Deque<Entry> FEED = new ArrayDeque<>();

    private JoinFeedHud() {}

    public static void init() {
        ClientPerf.hud("join-feed-hud", (ctx, tick) -> render(ctx));
    }

    /**
     * Reconnaît un message système join/leave par sa CLÉ de traduction (jamais
     * par regex sur la chaîne : les pseudos sont arbitraires). Si oui et que le
     * fil est actif, l'entrée est empilée ici et le message est consommé
     * (retour {@code true} → le mixin annule l'ajout au chat).
     */
    public static boolean intercept(Text message) {
        if (!HudOptions.joinFeed.visible) return false;
        if (!(message.getContent() instanceof TranslatableTextContent tc)) return false;
        String key = tc.getKey();
        boolean joined = key.equals("multiplayer.player.joined")
                || key.equals("multiplayer.player.joined.renamed");
        boolean left = key.equals("multiplayer.player.left");
        if (!joined && !left) return false;

        Object[] args = tc.getArgs();
        String name = args.length > 0
                ? (args[0] instanceof Text t ? t.getString() : String.valueOf(args[0]))
                : "?";
        push(name, joined);
        return true;
    }

    public static void push(String name, boolean joined) {
        Text label = Text.literal((joined ? "→ " : "← ") + name).setStyle(HarborUi.FONT);
        synchronized (FEED) {
            FEED.addLast(new Entry(label, joined ? GREEN : RED));
            while (FEED.size() > MAX) FEED.removeFirst();
        }
    }

    /** aperçu pour l'éditeur de HUD : 3 lignes factices, retourne la boîte écran. */
    public static float[] renderPreview(DrawContext ctx) {
        MinecraftClient mc = MinecraftClient.getInstance();
        var tr = mc.textRenderer;
        Text[] labels = {
                Text.literal("→ Capitaine").setStyle(HarborUi.FONT),
                Text.literal("← Corsaire").setStyle(HarborUi.FONT),
                Text.literal("→ Matelot").setStyle(HarborUi.FONT),
        };
        int[] accents = {GREEN, RED, GREEN};
        int sw = ctx.getScaledWindowWidth(), sh = ctx.getScaledWindowHeight();

        HudAnchors.push(ctx, HudOptions.joinFeed);
        float minX = sw, minY = sh, maxX = 0, maxY = 0;
        for (int i = 0; i < labels.length; i++) {
            float[] b = drawEntry(ctx, tr, labels[i], accents[i], i, 1f, sw, sh);
            minX = Math.min(minX, b[0]); minY = Math.min(minY, b[1]);
            maxX = Math.max(maxX, b[0] + b[2]); maxY = Math.max(maxY, b[1] + b[3]);
        }
        HudAnchors.pop(ctx);
        return HudAnchors.mapBox(HudOptions.joinFeed, sw, sh, minX, minY, maxX - minX, maxY - minY);
    }

    /** une pastille du fil (repère par défaut) ; retourne sa boîte {x,y,w,h}. */
    private static float[] drawEntry(DrawContext ctx, net.minecraft.client.font.TextRenderer tr,
                                     Text label, int accent, int i, float a, int sw, int sh) {
        // bas-droite, au-dessus de la hotbar ; la sidebar (droite, centrée
        // verticalement) reste bien au-dessus des 5 lignes max du fil.
        int baseY = sh - 54;
        int w = tr.getWidth(label) + 12;
        int h = 13;
        float x = sw - w - 6 + (1f - a) * 8;   // léger glissement depuis la droite
        float y = baseY - i * (h + 3);

        // style HUD unifié : pastille noire translucide arrondie, aucun ornement
        HarborShaders.rrect(ctx, x, y, w, h, 6f,
                ((int) (0x99 * a) << 24) | HudOptions.joinFeed.rgb(0x000000));
        ctx.drawText(tr, label, (int) (x + 6), (int) (y + 3),
                ((int) (0xFF * a) << 24) | accent, false);
        return new float[]{x, y, w, h};
    }

    private static void render(DrawContext ctx) {
        if (!HudOptions.joinFeed.visible) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.options.hudHidden) return;
        var tr = mc.textRenderer;
        long now = System.currentTimeMillis();

        synchronized (FEED) {
            FEED.removeIf(e -> now - e.spawnMs > LIFE_MS);
            if (FEED.isEmpty()) return;

            int sw = ctx.getScaledWindowWidth(), sh = ctx.getScaledWindowHeight();
            HudAnchors.push(ctx, HudOptions.joinFeed);

            int i = 0;                      // 0 = plus récente, en bas de pile
            var it = FEED.descendingIterator();
            while (it.hasNext()) {
                Entry e = it.next();
                long age = now - e.spawnMs;
                float a = age < FADE_IN_MS ? age / (float) FADE_IN_MS
                        : (age > LIFE_MS - FADE_OUT_MS ? (LIFE_MS - age) / (float) FADE_OUT_MS : 1f);
                a = MathHelper.clamp(a, 0f, 1f);
                if (a <= 0.05f) { i++; continue; }   // alpha ~0 : le drawText vanilla le rendrait opaque

                drawEntry(ctx, tr, e.label, e.accent, i, a, sw, sh);
                i++;
            }
            HudAnchors.pop(ctx);
        }
    }
}
