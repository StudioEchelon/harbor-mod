package gg.echelon.harbor.client;

/** État client partagé Harbor : visée, recul, dynamique d'arme/outil. */
public final class ClientState {

    public static float aimProgress = 0f;
    public static boolean aiming = false;
    public static boolean aimingScoped = false;
    public static float recoilStrength = 1f;
    public static long lastShotVisualNanos = 0;
    public static long inspectNanos = 0;
    public static boolean hudEnabled = true;
    public static int crosshairColor = 0xF4FFF9;
    public static byte skin = 0;

    /** Dynamique d'outil (bob, sway, sprint, sneak, atterrissage). */
    public static long lastFrameNanos = 0;
    public static float smoothSpeed = 0, bobPhase = 0, sprintProg = 0, sneakProg = 0;
    public static float swayYaw = 0, swayPitch = 0, lastYaw = 0, lastPitch = 0;
    public static boolean wasAir = false;
    public static float airVy = 0, landStrength = 0;
    public static long landNanos = 0;
    public static boolean firingLaser = false;

    private ClientState() {}

    public static void tickAim(boolean wantAim) { aiming = wantAim; }

    public static float smoothAim(float dt) {
        float target = aiming ? 1f : 0f;
        aimProgress += (target - aimProgress) * Math.min(1f, dt * 12f);
        return aimProgress;
    }
}
