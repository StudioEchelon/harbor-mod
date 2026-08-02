package gg.echelon.harbor.client.fx;

import gg.echelon.harbor.client.ClientPerf;
import gg.echelon.harbor.client.CoinIcon;
import gg.echelon.harbor.client.HarborShaders;
import gg.echelon.harbor.client.HarborUi;
import gg.echelon.harbor.client.HudOptions;
import gg.echelon.harbor.network.ThanksPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * ÉVÉNEMENT de soutien (achat boutique / vote) — DA Harbor SDF.
 *
 * <p>Ce n'est PAS un HUD de fond : l'arrivée d'un achat payant a le droit d'être
 * riche. Les HUD ordinaires restent au style unifié (noir translucide, zéro
 * ornement) ; ici on assume une séquence en plusieurs temps.
 *
 * <h3>Séquence acheteur (~5,2 s, {@code kind="shop"})</h3>
 * <ol>
 *   <li><b>0 → 300 ms</b> — le panneau se déplie horizontalement depuis le
 *       centre (ease-out) + ombre douce GPU. Son : cloche.</li>
 *   <li><b>220 → 520 ms</b> — le titre « MERCI ‹Pseudo› » monte en fondu.</li>
 *   <li><b>520 → 2020 ms</b> — le COMPTEUR défile de 0 au montant (ease-out),
 *       halo lilas pulsé derrière, tic sonore discret tous les 150 ms.</li>
 *   <li><b>2020 ms</b> — la pose : flash blanc bref + level-up, la barre
 *       d'accent se remplit d'un bord à l'autre.</li>
 *   <li><b>2100 → 2450 ms</b> — le nom du pack glisse depuis le bas.</li>
 *   <li><b>… → fin</b> — la barre de vie accent se rétracte, puis sortie en
 *       fondu + glissement vers le haut (420 ms).</li>
 * </ol>
 *
 * <h3>Vote ({@code kind="vote"})</h3>
 * Même moteur, intensité réduite : 3,8 s, accent or, pas de compteur (le
 * libellé se pose directement), une seule cloche, pas de flash.
 *
 * <h3>Les autres joueurs</h3>
 * Toast discret en haut à droite : gemme ❖ lilas, « ‹Pseudo› soutient le
 * serveur », fin liseré d'accent qui se rétracte. Aucun montant, aucun euro.
 *
 * <p><b>Zéro allocation par frame</b> : tous les {@link Text} (titre, sous-titre,
 * pack, et les {@link #COUNTER_STEPS} paliers du compteur) sont construits UNE
 * fois à la réception du paquet, ainsi que les largeurs mesurées. Le rendu ne
 * fait que de l'arithmétique sur des int/float.
 *
 * <p><b>Rafales</b> : les bandeaux acheteur sont mis en FILE (max 3) et joués
 * l'un après l'autre — jamais deux séquences superposées. Les toasts des autres
 * s'empilent verticalement, plafonnés à 4.
 */
public final class ThanksHud {

    // ── DA ──────────────────────────────────────────────────────────────
    private static final int LILAC = 0xB2A2E8;   // accent CoinZ
    private static final int GOLD  = 0xFFD060;   // accent vote
    private static final int CREAM = 0xF2E9DA;

    // ── minutage (ms) ───────────────────────────────────────────────────
    private static final long IN_MS       = 300L;
    private static final long TITLE_IN    = 220L, TITLE_MS = 300L;
    private static final long COUNT_START = 520L, COUNT_MS = 1500L;
    private static final long POSE_MS     = COUNT_START + COUNT_MS;   // 2020
    private static final long PACK_IN     = POSE_MS + 80L, PACK_MS = 350L;
    private static final long OUT_MS      = 420L;
    private static final long LIFE_SHOP   = 5200L;
    private static final long LIFE_VOTE   = 3800L;
    private static final long TOAST_MS    = 4200L;
    private static final long TICK_MS     = 150L;   // tic sonore du compteur

    /** paliers pré-calculés du compteur (assez fins pour paraître continus). */
    private static final int COUNTER_STEPS = 28;

    // (le ❖ textuel a laissé place au blit de CoinIcon — cf. renderEvent/renderToasts)

    /** un événement acheteur : tout est pré-calculé ici, le rendu ne fait que lire. */
    private static final class Event {
        final Text title;          // « MERCI ‹Pseudo› »
        final Text sub;            // sous-titre
        final Text pack;           // nom du pack (peut être null)
        final Text[] counter;      // paliers du compteur ; [dernier] = libellé final
        final int[] counterW;      // largeurs mesurées UNE fois (pas de getWidth par frame)
        final int accent;
        final long life;
        final boolean vote;
        final int wTitle, wSub, wPack, wCounter, boxW;
        long spawnMs = 0L;         // 0 = pas encore promu en tête de file
        boolean sndIn, sndPose;
        int ticksPlayed;

        Event(Text title, Text sub, Text pack, Text[] counter, int accent, boolean vote,
              net.minecraft.client.font.TextRenderer tr) {
            this.title = title; this.sub = sub; this.pack = pack; this.counter = counter;
            this.accent = accent; this.vote = vote;
            this.life = vote ? LIFE_VOTE : LIFE_SHOP;
            this.wTitle   = tr.getWidth(title);
            this.wSub     = tr.getWidth(sub);
            this.wPack    = pack == null ? 0 : tr.getWidth(pack);
            this.counterW = new int[counter.length];
            int wMax = 0;
            for (int i = 0; i < counter.length; i++) {
                counterW[i] = tr.getWidth(counter[i]);
                if (counterW[i] > wMax) wMax = counterW[i];
            }
            this.wCounter = wMax;
            int inner = Math.max(Math.max(wTitle, wSub), Math.max(wPack, wCounter));
            this.boxW = Math.min(360, inner + 64);
        }
    }

    /** toast de soutien d'un autre joueur. */
    private static final class SupportToast {
        final Text label;
        final int accent, width;
        final long spawnMs = System.currentTimeMillis();
        SupportToast(Text label, int accent, net.minecraft.client.font.TextRenderer tr) {
            this.label = label; this.accent = accent; this.width = tr.getWidth(label);
        }
    }

    private static final Deque<Event> QUEUE = new ArrayDeque<>();
    private static final Deque<SupportToast> TOASTS = new ArrayDeque<>();

    private ThanksHud() {}

    public static void init() {
        ClientPlayNetworking.registerGlobalReceiver(ThanksPayload.ID, (payload, ctx) ->
                ctx.client().execute(() -> receive(payload)));
        ClientPerf.hud("thanks-hud", (ctx, tick) -> render(ctx));
    }

    // ── réception : TOUTE l'allocation se fait ici, une seule fois ───────
    private static void receive(ThanksPayload p) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.textRenderer == null) return;
        var tr = mc.textRenderer;
        boolean vote = "vote".equals(p.kind());
        int accent = vote ? GOLD : LILAC;

        if (p.self()) {
            Text title = Text.translatable(vote ? "hud.harbor.thanks.title_vote"
                                                : "hud.harbor.thanks.title_shop", p.pseudo())
                    .setStyle(HarborUi.TITLE);
            Text sub = Text.translatable(vote ? "hud.harbor.thanks.sub_vote"
                                              : "hud.harbor.thanks.sub_shop")
                    .setStyle(HarborUi.FONT);
            Text pack = p.pack().isEmpty() ? null
                    : Text.translatable("hud.harbor.thanks.pack", p.pack()).setStyle(HarborUi.FONT);
            Text[] counter = buildCounter(p.rewardLabel(), p.amount());

            synchronized (QUEUE) {
                QUEUE.addLast(new Event(title, sub, pack, counter, accent, vote, tr));
                while (QUEUE.size() > 3) QUEUE.removeFirst();
            }
        } else {
            Text label = Text.translatable("hud.harbor.thanks.support", p.pseudo())
                    .setStyle(HarborUi.FONT);
            synchronized (TOASTS) {
                TOASTS.addLast(new SupportToast(label, accent, tr));
                while (TOASTS.size() > 4) TOASTS.removeFirst();
            }
            if (!vote) mc.getSoundManager().play(PositionedSoundInstance.master(
                    SoundEvents.BLOCK_NOTE_BLOCK_CHIME.value(), 1.5f, 0.28f));
        }
    }

    /**
     * Paliers du compteur. {@code amount <= 0} (vote, récompense non chiffrée) →
     * un seul palier : le libellé tel quel, aucun défilement.
     */
    private static Text[] buildCounter(String rewardLabel, long amount) {
        if (amount <= 0) return new Text[]{ Text.literal(stripGem(rewardLabel)).setStyle(HarborUi.TITLE) };
        Text[] out = new Text[COUNTER_STEPS];
        for (int i = 0; i < COUNTER_STEPS - 1; i++) {
            long v = amount * (i + 1) / COUNTER_STEPS;
            // pas de ❖ ici : la pièce est blittée à gauche du compteur (CoinIcon)
            out[i] = Text.literal("+" + group(v) + " CoinZ").setStyle(HarborUi.TITLE);
        }
        // dernier palier = le libellé exact envoyé par le serveur, dont on retire
        // le ❖ (le serveur le garde pour le chat, ici c'est la pièce qui parle)
        out[COUNTER_STEPS - 1] = Text.literal(stripGem(rewardLabel)).setStyle(HarborUi.TITLE);
        return out;
    }

    /**
     * Retire le ❖ d'un libellé serveur. Appelé UNE fois à la création de
     * l'événement, jamais par frame. Le serveur continue d'envoyer le ❖ : il
     * reste correct pour le chat, seul l'affichage HUD lui préfère la pièce.
     */
    private static String stripGem(String s) {
        if (s == null || s.indexOf('❖') < 0) return s;
        return s.replace("❖ ", "").replace(" ❖", "").replace("❖", "").trim();
    }

    /** séparateur de milliers, identique au format serveur (espace fine). */
    private static String group(long n) {
        String s = Long.toString(Math.abs(n));
        StringBuilder b = new StringBuilder(s.length() + 4);
        int c = 0;
        for (int i = s.length() - 1; i >= 0; i--) {
            b.append(s.charAt(i));
            if (++c % 3 == 0 && i > 0) b.append(' ');
        }
        return (n < 0 ? "-" : "") + b.reverse();
    }

    // ── rendu ───────────────────────────────────────────────────────────
    private static void render(DrawContext ctx) {
        if (!HudOptions.thanks.visible) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.options.hudHidden) return;
        var tr = mc.textRenderer;
        long now = System.currentTimeMillis();

        int sw0 = ctx.getScaledWindowWidth();
        float scale = HudOptions.thanks.scale;
        ctx.getMatrices().push();
        ctx.getMatrices().translate(sw0 / 2f, 0, 0);
        ctx.getMatrices().scale(scale, scale, 1f);
        ctx.getMatrices().translate(-sw0 / 2f, 0, 0);

        renderEvent(ctx, tr, mc, now);
        renderToasts(ctx, tr, now);

        ctx.getMatrices().pop();
    }

    private static void renderEvent(DrawContext ctx, net.minecraft.client.font.TextRenderer tr,
                                    MinecraftClient mc, long now) {
        Event e;
        synchronized (QUEUE) {
            e = QUEUE.peekFirst();
            if (e == null) return;
            if (e.spawnMs == 0L) e.spawnMs = now;            // promotion = départ de la séquence
            if (now - e.spawnMs > e.life) {                  // terminé → au suivant
                QUEUE.pollFirst();
                return;
            }
        }
        long age = now - e.spawnMs;

        // ── sons (une seule fois chacun, drapeaux portés par l'événement) ──
        var sm = mc.getSoundManager();
        if (!e.sndIn) {
            e.sndIn = true;
            sm.play(PositionedSoundInstance.master(SoundEvents.BLOCK_NOTE_BLOCK_BELL.value(),
                    e.vote ? 1.2f : 1.4f, 0.55f));
        }
        boolean counting = e.counter.length > 1;
        if (counting && age >= COUNT_START && age < POSE_MS) {
            int want = (int) ((age - COUNT_START) / TICK_MS);
            if (want > e.ticksPlayed) {
                e.ticksPlayed = want;
                sm.play(PositionedSoundInstance.master(SoundEvents.BLOCK_NOTE_BLOCK_HAT.value(),
                        1.6f, 0.16f));
            }
        }
        if (!e.sndPose && age >= (counting ? POSE_MS : COUNT_START)) {
            e.sndPose = true;
            sm.play(PositionedSoundInstance.master(SoundEvents.ENTITY_PLAYER_LEVELUP,
                    e.vote ? 1.5f : 1.25f, e.vote ? 0.45f : 0.7f));
        }

        // ── progressions (0..1), sans allocation ──
        float in   = ease(clamp01(age / (float) IN_MS));
        float out  = clamp01((e.life - age) / (float) OUT_MS);
        float a    = Math.min(in > 0.15f ? 1f : in / 0.15f, out);
        if (a <= 0f) return;

        int h = e.pack == null ? 58 : 72;
        int wFull = e.boxW;
        int w = Math.max(24, (int) (wFull * (0.35f + 0.65f * in)));   // dépliage horizontal
        int cx = ctx.getScaledWindowWidth() / 2;
        int x = cx - w / 2;
        int y = 20 - (int) ((1f - out) * 12);                          // sortie vers le haut

        int accent = e.accent;
        float pulse = 0.5f + 0.5f * MathHelper.sin(age / 260f);

        // ═══ passe 1 : FORMES ═══
        HarborShaders.rrect(ctx, x, y + 2, w, h, 12, mulA(0x000000, 0.45f * a), 9f, 0f);      // ombre douce
        HarborShaders.rrect(ctx, x, y, w, h, 10,
                (((int) (0xE8 * a)) << 24) | HudOptions.thanks.rgb(0x000000));                // panneau
        HarborShaders.rrect(ctx, x, y, w, h, 10, mulA(accent, 0.5f * a), 0f, 1.4f);           // liseré

        if (in >= 1f) {
            // halo de l'accent derrière le montant (respire pendant le comptage)
            float haloA = (age < POSE_MS ? 0.16f + 0.10f * pulse : 0.10f) * a;
            HarborShaders.rrect(ctx, cx - 60, y + 24, 120, 18, 9, mulA(accent, haloA), 12f, 0f);

            // balayage lumineux qui traverse le panneau (280 → 1100 ms)
            if (age > 280 && age < 1100) {
                float sh = (age - 280) / 820f;
                int sx = x - 26 + (int) (sh * (w + 52));
                ctx.enableScissor(x, y, x + w, y + h);
                HarborShaders.rrect(ctx, sx, y - 6, 14, h + 12, 8, mulA(0xFFFFFF, 0.30f * a), 8f, 0f);
                ctx.disableScissor();
            }

            // la pose : flash blanc bref (achat uniquement)
            if (!e.vote && age >= POSE_MS && age < POSE_MS + 220) {
                float f = 1f - (age - POSE_MS) / 220f;
                HarborShaders.rrect(ctx, x, y, w, h, 10, mulA(0xFFFFFF, 0.28f * f * a));
            }

            // barre : se remplit jusqu'à la pose, puis se rétracte = temps restant
            float bar;
            if (age < POSE_MS) bar = ease(clamp01((age - COUNT_START) / (float) COUNT_MS));
            else bar = clamp01((e.life - age) / (float) (e.life - POSE_MS));
            int bw = (int) ((w - 24) * bar);
            if (bw > 2) HarborShaders.rrect(ctx, x + 12, y + h - 6, bw, 2.5f, 1.2f, mulA(accent, 0.9f * a));
        }
        ctx.draw();

        // ═══ passe 2 : TEXTE ═══
        if (in < 1f) return;   // pendant le dépliage, aucune ligne (le panneau est trop étroit)

        float ta = clamp01((age - TITLE_IN) / (float) TITLE_MS);
        if (ta > 0f) {
            int ty = y + 10 - (int) ((1f - ta) * 4);
            ctx.drawText(tr, e.title, cx - e.wTitle / 2, ty, mulA(0xFFFFFF, ta * a), false);
            ctx.drawText(tr, e.sub, cx - e.wSub / 2, y + 22, mulA(CREAM, 0.75f * ta * a), false);
        }

        // compteur : palier choisi par une courbe ease-out, texte pré-alloué
        if (age >= COUNT_START) {
            float cp = counting ? ease(clamp01((age - COUNT_START) / (float) COUNT_MS)) : 1f;
            int idx = Math.min(e.counter.length - 1, (int) (cp * (e.counter.length - 1) + 0.0001f));
            Text line = e.counter[idx];
            int gx = cx - (e.counterW[idx] + 12) / 2;
            float ca = clamp01((age - COUNT_START) / 160f) * a;
            // pièce CoinZ : une TEXTURE au milieu de la passe texte → encadrée
            // par ctx.draw(), exactement comme les drawItem des écrans.
            ctx.draw();
            CoinIcon.blitFaded(ctx, gx, y + 32, 10, ca);
            ctx.draw();
            ctx.drawText(tr, line, gx + 12, y + 32,
                    mulA(cp >= 1f ? 0xFFFFFF : CREAM, ca), false);
        }

        // nom du pack : glisse depuis le bas après la pose
        if (e.pack != null && age >= PACK_IN) {
            float pa = clamp01((age - PACK_IN) / (float) PACK_MS);
            int py = y + 52 + (int) ((1f - pa) * 6);
            ctx.drawText(tr, e.pack, cx - e.wPack / 2, py, mulA(accent, pa * a), false);
        }
    }

    private static void renderToasts(DrawContext ctx, net.minecraft.client.font.TextRenderer tr, long now) {
        synchronized (TOASTS) {
            TOASTS.removeIf(t -> now - t.spawnMs > TOAST_MS);
            if (TOASTS.isEmpty()) return;
            int right = ctx.getScaledWindowWidth() - 6;
            int i = 0;
            for (SupportToast t : TOASTS) {
                long age = now - t.spawnMs;
                float in = ease(clamp01(age / 240f));
                float out = clamp01((TOAST_MS - age) / 320f);
                float a = MathHelper.clamp(Math.min(in, out), 0f, 1f);
                if (a <= 0f) { i++; continue; }

                int w = t.width + 30;
                int h = 18;
                int x = right - w + (int) ((1f - in) * 26) + (int) ((1f - out) * 18);
                int y = 70 + i * 22;

                HarborShaders.rrect(ctx, x, y, w, h, 7,
                        (((int) (0xB0 * a)) << 24) | HudOptions.thanks.rgb(0x000000));
                HarborShaders.rrect(ctx, x, y, w, h, 7, mulA(t.accent, 0.35f * a), 0f, 1f);
                // fin liseré vertical d'accent qui se rétracte = temps restant
                int lh = (int) ((h - 8) * clamp01((TOAST_MS - age) / (float) TOAST_MS));
                if (lh > 1) HarborShaders.rrect(ctx, x + 4, y + 4, 1.6f, lh, 0.8f, mulA(t.accent, 0.9f * a));
                ctx.draw();

                // le ctx.draw() ci-dessus a déjà vidé la passe formes : la pièce
                // se blitte ici, puis on reflushe avant le texte du toast.
                CoinIcon.blitFaded(ctx, x + 10, y + 4, 10, a);
                ctx.draw();
                ctx.drawText(tr, t.label, x + 22, y + 5, mulA(0xFFFFFF, 0.92f * a), false);
                i++;
            }
        }
    }

    // ── utilitaires (arithmétique pure, aucune allocation) ──────────────
    private static float clamp01(float v) { return v < 0f ? 0f : (v > 1f ? 1f : v); }

    /** ease-out cubique. */
    private static float ease(float t) { float u = 1f - t; return 1f - u * u * u; }

    /** rgb + alpha [0..1] → ARGB. */
    private static int mulA(int rgb, float a) {
        int al = (int) (255f * clamp01(a));
        return (al << 24) | (rgb & 0x00FFFFFF);
    }
}
