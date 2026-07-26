package gg.echelon.harbor.client;

import gg.echelon.harbor.network.WeatherPayload;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;

/**
 * État météo côté client (sync par WeatherPayload) :
 * — BRUME : force de brume lissée dans le temps, lue par MistFogMixin (fog réduit).
 * — MER D'HUILE : échelle de houle exposée (waveScale) pour aplatir la mer.
 * — HUD : bandeau nom de l'événement + temps restant.
 */
public final class WeatherFx {

    public static final int CALM = 0, SQUALL = 1, STORM = 2, MIST = 3, GLASS_SEA = 4,
            LEAD_SKY = 5, HURRICANE = 6, AURORA = 7;

    private static volatile int type = CALM;
    private static volatile int secondsLeft = 0;

    // lissages temporels (indépendants du tick : avancés à la lecture)
    private static float mist = 0f;
    private static float glass = 0f;
    private static long lastNanos = 0;

    private WeatherFx() {}

    /** receiver du WeatherPayload (à brancher dans HarborClient). */
    public static void handle(WeatherPayload payload) {
        type = payload.type();
        secondsLeft = payload.secondsLeft();
    }

    /** reset à la déconnexion (sinon la brume suit sur un autre serveur). */
    public static void reset() {
        type = CALM;
        secondsLeft = 0;
        mist = 0f;
        glass = 0f;
    }

    public static int type() { return type; }

    /** 0..1 : force de la brume, fondu ~2 s (consommé par MistFogMixin). */
    public static float mistStrength() {
        advance();
        return mist;
    }

    /** 1 = houle normale, →0.15 en mer d'huile (à brancher sur Waves/OceanRenderer). */
    public static float waveScale() {
        advance();
        return 1f - glass * 0.85f;
    }

    private static void advance() {
        long now = System.nanoTime();
        float dt = lastNanos == 0 ? 0.016f : Math.min(0.1f, (now - lastNanos) / 1e9f);
        lastNanos = now;
        float k = Math.min(1f, dt * 0.9f);   // constante ~1.1 s
        mist += ((type == MIST ? 1f : 0f) - mist) * k;
        glass += ((type == GLASS_SEA ? 1f : 0f) - glass) * k;
        if (mist < 0.002f) mist = 0f;
        if (glass < 0.002f) glass = 0f;
    }

    /** HUD : petit bandeau en haut de l'écran pendant un événement. */
    public static void renderHud(DrawContext ctx) {
        if (type == CALM) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.options.hudHidden) return;
        String name = switch (type) {
            case SQUALL    -> "§9🌧 Grain";
            case STORM     -> "§1⛈ §fTempête";
            case MIST      -> "§7🌫 Brume";
            case GLASS_SEA -> "§b🪞 Mer d'huile";
            case LEAD_SKY  -> "§8☁ Ciel de plomb";
            case HURRICANE -> "§4🌀 §fOuragan";
            case AURORA    -> "§a✨ Aurore";
            default        -> "";
        };
        int s = Math.max(0, secondsLeft);
        String time = String.format("§7%d:%02d", s / 60, s % 60);
        ctx.drawCenteredTextWithShadow(mc.textRenderer, Text.literal(name + " " + time),
                ctx.getScaledWindowWidth() / 2, 5, 0xFFFFFFFF);
    }

    /** teinte des gouttes légèrement plus sombre pendant l'orage. */
    public static float rainBrightness() {
        MinecraftClient mc = MinecraftClient.getInstance();
        return mc.world != null && mc.world.isThundering() ? 0.85f : 1f;
    }

    /** util : clamp 0..1 exposé pour les mixins. */
    public static float clamp01(float v) { return MathHelper.clamp(v, 0f, 1f); }
}
