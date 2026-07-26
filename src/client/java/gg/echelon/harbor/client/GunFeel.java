package gg.echelon.harbor.client;

import gg.echelon.harbor.item.PirateGunItem;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;

/**
 * État client de la maniabilité des armes à feu : progression ADS (~150 ms),
 * zoom FOV, kick de caméra au tir, bloom du réticule. Purement visuel —
 * les dégâts restent le raycast serveur de {@link PirateGunItem#fire}.
 *
 * Mis à jour par frame via {@code frame()} (ré-entrant, dt réel) appelé par
 * les mixins de rendu ; le tir est détecté en observant
 * {@link HarborClient#lastShotNanos} (posé au départ du FirePayload).
 */
public final class GunFeel {

    /** progression ADS 0..1 (montée/descente ≈ 150 ms). */
    public static float ads = 0f;
    /** écartement additionnel du réticule dû aux tirs récents (px GUI). */
    public static float bloom = 0f;

    private static long lastFrameNanos = 0;
    private static long lastSeenShot = 0;
    private static long lastFxNanos = 0;
    private static long kickNanos = -1;
    private static float kickAmp = 0f;

    private GunFeel() {}

    /** l'arme pirate en main principale, ou null. */
    public static PirateGunItem heldGun() {
        var mc = MinecraftClient.getInstance();
        if (mc.player == null) return null;
        return mc.player.getMainHandStack().getItem() instanceof PirateGunItem g ? g : null;
    }

    /** vrai si le joueur maintient la visée (CLIC GAUCHE, arme en main, pas en recharge). */
    public static boolean adsHeld() {
        var mc = MinecraftClient.getInstance();
        if (heldGun() == null || mc.player == null || mc.currentScreen != null) return false;
        if (!mc.options.attackKey.isPressed()) return false;
        // pas d'ADS pendant la bascule de recharge (NBT sync serveur)
        var data = mc.player.getMainHandStack().get(DataComponentTypes.CUSTOM_DATA);
        return data == null || mc.world == null
                || data.copyNbt().getLong("reload_until") <= mc.world.getTime();
    }

    /** mise à jour par frame — ré-entrante (dt réel), appelable depuis n'importe quel hook de rendu. */
    public static void frame() {
        long now = System.nanoTime();
        float dt = lastFrameNanos == 0 ? 0.016f : Math.min(0.05f, (now - lastFrameNanos) / 1e9f);
        lastFrameNanos = now;
        if (dt <= 0f) return;

        // ADS : lissage exponentiel, ~95 % atteints en 150 ms (k = 20)
        float target = adsHeld() ? 1f : 0f;
        ads += (target - ads) * Math.min(1f, dt * 20f);

        // bloom du réticule : décroissance
        bloom *= Math.max(0f, 1f - dt * 6f);

        // détection de tir : lastShotNanos bouge quand HarborClient envoie un FirePayload
        long shot = HarborClient.lastShotNanos;
        if (shot != lastSeenShot) {
            lastSeenShot = shot;
            onShot(now);
        }
    }

    /** kick + bloom + fx monde — débounce 250 ms (le client peut renvoyer le payload
     *  1-2 ticks avant que le cooldown serveur ne soit sync). */
    private static void onShot(long now) {
        if (now - lastFxNanos < 250_000_000L) return;
        PirateGunItem gun = heldGun();
        if (gun == null) return;
        lastFxNanos = now;
        kickNanos = now;
        kickAmp = gun.isBoom() ? 2.0f : 1.2f;
        bloom = Math.min(14f, bloom + (gun.isBoom() ? 9f : 5f));
        ClientState.lastShotVisualNanos = now;
        gg.echelon.harbor.client.fx.GunFx.shot(gun);
    }

    /** easing smoothstep de la progression ADS. */
    public static float adsEased() {
        return ads * ads * (3f - 2f * ads);
    }

    /** multiplicateur de FOV : zoom par arme à fond d'ADS (mixin GameRenderer.getFov).
     *  Le sniper zoome fort (0.55) — pas d'overlay de lunette, juste le FOV. */
    public static float fovMultiplier() {
        frame();
        PirateGunItem g = heldGun();
        float zoom = g != null ? g.adsZoom() : 0.30f;
        return 1f - zoom * adsEased();
    }

    /** kick de pitch (°) : montée sèche 25 ms, récupération 120 ms (mixin Camera.update). */
    public static float cameraKick() {
        if (kickNanos < 0) return 0f;
        double t = (System.nanoTime() - kickNanos) / 1e9;
        if (t > 0.145) return 0f;
        float p = t < 0.025 ? (float) (t / 0.025) : 1f - (float) ((t - 0.025) / 0.12);
        return kickAmp * MathHelper.clamp(p, 0f, 1f);
    }

    /** demi-écartement des traits du réticule (px GUI) : s'ouvre avec le
     *  mouvement + les tirs, se resserre en ADS. */
    public static float crosshairGap() {
        var mc = MinecraftClient.getInstance();
        float move = 0f;
        if (mc.player != null) {
            move = (float) mc.player.getVelocity().horizontalLength() * 26f;
            if (!mc.player.isOnGround()) move += 3f;
        }
        float g = 3.5f + move + bloom;
        return Math.max(1.2f, g * (1f - 0.65f * adsEased()));
    }

    /** offset ADS du modèle en main : vient AU CENTRE de l'écran (centre-bas),
     *  façon ADS FPS. Appelé juste après applyGunfeel() dans le rendu builtin. */
    public static void applyAds(MatrixStack m) {
        float e = adsEased();
        if (e < 0.01f) return;
        // base FP translate(0.70, 0.40, 0.45) → cible centrée ≈ (0.50, 0.32, 0.56)
        m.translate(-0.20f * e, -0.08f * e, 0.11f * e);
        m.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(-2f * e));
    }
}
