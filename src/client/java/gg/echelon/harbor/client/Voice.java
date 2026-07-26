package gg.echelon.harbor.client;

import gg.echelon.harbor.network.VoiceDownPayload;
import gg.echelon.harbor.network.VoiceUpPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.Util;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.Mixer;
import javax.sound.sampled.SourceDataLine;
import javax.sound.sampled.TargetDataLine;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Moteur voix client : capture micro 16 kHz mono en push-to-talk, encode µ-law
 * (G.711, 2× plus léger que le PCM), envoie sur le canal du mod. À la
 * réception : une ligne audio par orateur, volume distance (serveur) +
 * passe-bas "sous l'eau". Aucune dépendance externe.
 */
public final class Voice {

    private static final AudioFormat FMT = new AudioFormat(16000f, 16, 1, true, false);
    private static final int FRAME = 640;            // 20 ms de PCM 16 bits

    private static volatile boolean talking = false;
    private static volatile boolean micError = false;
    /** capture "à chaud" hors PTT : alimente le vu-mètre de l'écran d'options. */
    private static volatile boolean monitor = false;
    private static TargetDataLine mic;
    private static Thread captureThread;

    private record Speaker(SourceDataLine line, float[] lowpass) {}
    private static final Map<UUID, Speaker> SPEAKERS = new ConcurrentHashMap<>();
    /** uuid → {dernier paquet ms} + nom, pour le HUD. */
    public static final Map<UUID, Long> ACTIVE = new ConcurrentHashMap<>();
    public static final Map<UUID, String> NAMES = new ConcurrentHashMap<>();
    /** uuid → niveau vocal 0..1 (RMS lissé) pour les barres de l'overlay. */
    public static final Map<UUID, Float> LEVEL = new ConcurrentHashMap<>();
    /** joueurs coupés localement depuis le menu des salons. */
    public static final java.util.Set<UUID> MUTED = java.util.concurrent.ConcurrentHashMap.newKeySet();
    public static volatile float selfLevel = 0f;

    private static final ExecutorService PLAYBACK = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "harbor-voice-out");
        t.setDaemon(true);
        return t;
    });

    private Voice() {}

    public static boolean isTalking() { return talking && !micError; }
    public static boolean isMicError() { return micError; }

    // ── sélection du périphérique d'entrée ─────────────────────────────
    /** noms lisibles des mixers qui exposent un micro au format {@link #FMT}. */
    public static List<String> inputDevices() {
        List<String> out = new ArrayList<>();
        DataLine.Info info = new DataLine.Info(TargetDataLine.class, FMT);
        for (Mixer.Info mi : AudioSystem.getMixerInfo()) {
            try {
                if (AudioSystem.getMixer(mi).isLineSupported(info)) {
                    String name = mi.getName();
                    if (name != null && !name.isBlank() && !out.contains(name)) out.add(name);
                }
            } catch (Exception ignored) {}
        }
        return out;
    }

    /** ouvre la ligne micro depuis le mixer choisi (VoiceOptions), sinon le défaut. */
    private static TargetDataLine openLine() throws Exception {
        DataLine.Info info = new DataLine.Info(TargetDataLine.class, FMT);
        VoiceOptions.load();
        String pref = VoiceOptions.device;
        if (pref != null && !pref.isEmpty()) {
            for (Mixer.Info mi : AudioSystem.getMixerInfo()) {
                if (pref.equals(mi.getName())) {
                    Mixer mixer = AudioSystem.getMixer(mi);
                    if (mixer.isLineSupported(info)) return (TargetDataLine) mixer.getLine(info);
                }
            }
            gg.echelon.harbor.Harbor.LOGGER.info(
                    "[Harbor Voice] micro « {} » introuvable, repli sur le périphérique par défaut", pref);
        }
        return (TargetDataLine) AudioSystem.getLine(info);
    }

    /** choisit un micro (nom de mixer, "" = défaut), persiste et ré-ouvre à chaud. */
    public static void setPreferredDevice(String name) {
        VoiceOptions.device = name == null ? "" : name;
        VoiceOptions.save();
        reopenMic();
    }

    /** ferme la ligne courante et en ré-ouvre une (nouveau mixer) si utile. */
    public static synchronized void reopenMic() {
        TargetDataLine old = mic;
        mic = null;               // fait sortir la boucle du thread de capture existant
        micError = false;
        if (old != null) {
            try { old.stop(); old.close(); } catch (Exception ignored) {}
        }
        if (talking || monitor) ensureCapture();
    }

    /** vu-mètre des options : capture à chaud sans envoyer, pour vérifier le micro. */
    public static void setMonitoring(boolean on) {
        monitor = on;
        if (on) ensureCapture();
    }

    /** niveau d'entrée courant 0..1 (RMS lissé du micro local). */
    public static float inputLevel() { return selfLevel; }

    /** appelé chaque tick avec l'état de la touche PTT. */
    public static void setTalking(boolean t) {
        if (t != talking) {
            var mc = net.minecraft.client.MinecraftClient.getInstance();
            if (mc.player != null) {
                mc.player.playSound(t ? gg.echelon.harbor.HarborSounds.VOICE_MIC_ON
                        : gg.echelon.harbor.HarborSounds.VOICE_MIC_OFF, 0.35f, t ? 1.3f : 1.1f);
            }
        }
        if (t && !talking) ensureCapture();
        talking = t;
    }

    private static synchronized void ensureCapture() {
        if (mic != null || micError) return;
        try {
            mic = openLine();
            mic.open(FMT, FRAME * 8);
            mic.start();
        } catch (Exception e) {
            micError = true;
            gg.echelon.harbor.Harbor.LOGGER.warn("[Harbor Voice] micro indisponible : {}", e.toString());
            return;
        }
        captureThread = new Thread(() -> {
            byte[] buf = new byte[FRAME];
            while (mic != null && mic.isOpen()) {
                int n = mic.read(buf, 0, FRAME);       // bloque ~20 ms
                if (n < FRAME) continue;
                if (!talking) {
                    // hors PTT : on mesure quand même le niveau si le vu-mètre
                    // des options écoute (monitor), sinon la jauge redescend.
                    selfLevel = monitor ? selfLevel * 0.6f + rms(buf) * 0.4f : selfLevel * 0.8f;
                    continue;
                }
                selfLevel = selfLevel * 0.6f + rms(buf) * 0.4f;
                if (ClientPlayNetworking.canSend(VoiceUpPayload.ID)) {
                    ClientPlayNetworking.send(new VoiceUpPayload(encode(buf)));
                }
            }
        }, "harbor-voice-in");
        captureThread.setDaemon(true);
        captureThread.start();
    }

    /** réception d'une trame d'un joueur proche. */
    public static void receive(VoiceDownPayload p) {
        if (MUTED.contains(p.sender())) return;
        ACTIVE.put(p.sender(), Util.getMeasuringTimeMs());
        NAMES.put(p.sender(), p.name());
        PLAYBACK.execute(() -> {
            try {
                Speaker sp = SPEAKERS.computeIfAbsent(p.sender(), id -> {
                    try {
                        SourceDataLine l = (SourceDataLine) AudioSystem.getLine(
                                new DataLine.Info(SourceDataLine.class, FMT));
                        l.open(FMT, FRAME * 12);       // ~240 ms de tampon
                        l.start();
                        return new Speaker(l, new float[]{0});
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                });
                byte[] pcm = decode(p.data(), p.volume(), p.underwater(), sp.lowpass());
                float prev = LEVEL.getOrDefault(p.sender(), 0f);
                LEVEL.put(p.sender(), prev * 0.6f + rms(pcm) * 0.4f);
                // tampon plein = latence qui s'accumule → on jette la trame
                if (sp.line().available() >= pcm.length) sp.line().write(pcm, 0, pcm.length);
            } catch (Exception ignored) {
                // sortie audio indisponible : on reste silencieux
            }
        });
    }

    /** ménage : lignes des orateurs silencieux depuis > 5 s. */
    public static void tickCleanup() {
        long now = Util.getMeasuringTimeMs();
        for (Iterator<Map.Entry<UUID, Long>> it = ACTIVE.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            if (now - e.getValue() > 5000) {
                Speaker sp = SPEAKERS.remove(e.getKey());
                if (sp != null) PLAYBACK.execute(() -> { sp.line().stop(); sp.line().close(); });
                LEVEL.remove(e.getKey());
                it.remove();
            }
        }
        MinecraftClient c = MinecraftClient.getInstance();
        if (c.world == null && mic != null) {          // déco : on relâche le micro
            mic.stop();
            mic.close();
            mic = null;
        }
    }

    /** niveau 0..1 d'une trame PCM 16 bits LE (racine de la moyenne des carrés). */
    private static float rms(byte[] pcm) {
        long sum = 0;
        int n = pcm.length / 2;
        for (int i = 0; i < n; i++) {
            int s = (short) ((pcm[i * 2] & 0xFF) | (pcm[i * 2 + 1] << 8));
            sum += (long) s * s;
        }
        float v = (float) Math.sqrt(sum / (double) Math.max(1, n)) / 6500f;
        return Math.min(1f, v);
    }

    // ── codec µ-law (G.711) ───────────────────────────────────────────
    private static byte[] encode(byte[] pcm) {
        byte[] out = new byte[pcm.length / 2];
        for (int i = 0; i < out.length; i++) {
            short s = (short) ((pcm[i * 2] & 0xFF) | (pcm[i * 2 + 1] << 8));
            out[i] = linearToUlaw(s);
        }
        return out;
    }

    private static byte[] decode(byte[] ulaw, float vol, boolean underwater, float[] lp) {
        byte[] out = new byte[ulaw.length * 2];
        for (int i = 0; i < ulaw.length; i++) {
            float s = ulawToLinear(ulaw[i]) * vol;
            if (underwater) {                          // passe-bas simple : voix engloutie
                lp[0] += (s - lp[0]) * 0.12f;
                s = lp[0] * 1.4f;
            }
            int v = (int) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, s));
            out[i * 2] = (byte) v;
            out[i * 2 + 1] = (byte) (v >> 8);
        }
        return out;
    }

    private static byte linearToUlaw(short sample) {
        final int BIAS = 0x84, CLIP = 32635;
        int sign = (sample >> 8) & 0x80;
        int s = sign != 0 ? -sample : sample;
        if (s > CLIP) s = CLIP;
        s += BIAS;
        int exp = 7;
        for (int mask = 0x4000; (s & mask) == 0 && exp > 0; exp--, mask >>= 1) { /* rien */ }
        int mant = (s >> (exp + 3)) & 0x0F;
        return (byte) ~(sign | (exp << 4) | mant);
    }

    private static short ulawToLinear(byte u) {
        int v = ~u & 0xFF;
        int sign = v & 0x80, exp = (v >> 4) & 0x07, mant = v & 0x0F;
        int s = (((mant << 3) + 0x84) << exp) - 0x84;
        return (short) (sign != 0 ? -s : s);
    }
}
