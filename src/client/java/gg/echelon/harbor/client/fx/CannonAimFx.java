package gg.echelon.harbor.client.fx;

import gg.echelon.harbor.client.CannonScreen;
import gg.echelon.harbor.client.ClientPerf;
import gg.echelon.harbor.client.HarborUi;
import gg.echelon.harbor.game.Cannons;
import gg.echelon.harbor.network.CannonActionPayload;
import gg.echelon.harbor.network.CannonAimPayload;
import gg.echelon.harbor.network.CannonUiPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;

/**
 * POSTE DE TIR DU CANON (client) — visée libre + APERÇU DE TRAJECTOIRE.
 *
 * <p>Tant que le joueur tient un poste :
 * <ul>
 *   <li>sa souris pilote le canon : le cap et l'élévation partent au serveur
 *       ({@link CannonAimPayload}) deux fois par tick au plus, et seulement si
 *       la visée a bougé — le serveur reste seul juge des bornes ;</li>
 *   <li>la <b>parabole</b> est dessinée en chapelet de points, du cyan (bouche)
 *       à l'ambre (chute), avec une croix de visée au point d'impact. Elle est
 *       intégrée par {@link Cannons#trajectory}, la MÊME fonction que le
 *       serveur : ce qu'on voit est ce qui partira ;</li>
 *   <li>un bandeau HUD rappelle la munition, le stock, l'élévation, la portée
 *       estimée et le rechargement en cours.</li>
 * </ul>
 * Molette = changer de munition (cf. {@code WandWheelMixin}), clic droit = feu,
 * ⇧ = quitter le poste.
 */
public final class CannonAimFx {

    private CannonAimFx() {}

    private static volatile boolean manning;
    private static volatile BlockPos cannon;
    private static volatile int[] ammo = new int[Cannons.AMMO_COUNT];
    private static volatile int selected, powder, reloadTicks, range;
    private static long reloadStamp;

    private static float lastYaw = Float.NaN, lastPitch = Float.NaN;
    private static int aimCooldown;

    /** parabole recalculée au tick (pas à la frame). */
    private static List<Vec3d> path = new ArrayList<>();

    private static final float[] NEAR = rgb(0x2AA88C);
    private static final float[] FAR = rgb(0xF2B33D);

    private static float[] rgb(int c) {
        return new float[]{((c >> 16) & 0xFF) / 255f, ((c >> 8) & 0xFF) / 255f, (c & 0xFF) / 255f};
    }

    public static boolean isManning() { return manning; }
    public static BlockPos cannonPos() { return cannon; }

    // ══════════════════════════════════════════════════════════════════
    public static void init() {
        ClientPlayNetworking.registerGlobalReceiver(CannonUiPayload.ID, (payload, ctx) ->
                ctx.client().execute(() -> accept(ctx.client(), payload)));
        ClientPlayConnectionEvents.DISCONNECT.register((h, c) -> { manning = false; cannon = null; });
        ClientPerf.tick("cannon-aim", CannonAimFx::tick);
        ClientPerf.world("cannon-trajectory", CannonAimFx::render);
        ClientPerf.hud("cannon-hud", (ctx, t) -> hud(ctx));
    }

    private static void accept(MinecraftClient mc, CannonUiPayload p) {
        cannon = p.pos();
        ammo = p.ammo();
        selected = p.selected();
        powder = p.powder();
        reloadTicks = p.reload();
        range = p.range();
        reloadStamp = System.currentTimeMillis();
        switch (p.mode()) {
            case CannonUiPayload.MODE_OPEN -> {
                if (mc.currentScreen instanceof CannonScreen cs) cs.update(p);
                else mc.setScreen(new CannonScreen(p));
            }
            case CannonUiPayload.MODE_MAN_ON -> manning = true;
            case CannonUiPayload.MODE_MAN_OFF -> manning = false;
            default -> { if (mc.currentScreen instanceof CannonScreen cs) cs.update(p); }
        }
    }

    /** ticks de rechargement restants, extrapolés depuis la dernière synchro. */
    private static int reloadLeft() {
        int elapsed = (int) ((System.currentTimeMillis() - reloadStamp) / 50L);
        return Math.max(0, reloadTicks - elapsed);
    }

    // ── tick client : visée, feu, sortie de poste, parabole ────────────
    private static void tick(MinecraftClient mc) {
        if (!manning || mc.player == null || mc.world == null || cannon == null) {
            if (!path.isEmpty()) path = new ArrayList<>();
            return;
        }
        // trop loin de la pièce → le serveur nous éjectera, on anticipe
        if (!mc.player.getBlockPos().isWithinDistance(cannon, Cannons.POST_RANGE + 2)) {
            ClientPlayNetworking.send(new CannonActionPayload(CannonActionPayload.OP_LEAVE, (byte) 0, 0));
            manning = false;
            return;
        }
        if (mc.currentScreen != null) return;

        // ⇧ = quitter le poste
        if (mc.options.sneakKey.isPressed()) {
            ClientPlayNetworking.send(new CannonActionPayload(CannonActionPayload.OP_LEAVE, (byte) 0, 0));
            manning = false;
            return;
        }
        // (le FEU est déclenché par CannonFireMixin, sur la pression souris
        //  elle-même : sonder useKey ici serait trop tard, vanilla a déjà vidé
        //  la file de pressions au moment où END_CLIENT_TICK s'exécute)

        // visée : au plus 1 paquet tous les 2 ticks, et seulement si ça bouge
        float yaw = MathHelper.wrapDegrees(mc.player.getYaw());
        float pitch = mc.player.getPitch();
        if (--aimCooldown <= 0
                && (Float.isNaN(lastYaw) || Math.abs(yaw - lastYaw) > 0.6f || Math.abs(pitch - lastPitch) > 0.6f)) {
            ClientPlayNetworking.send(new CannonAimPayload(yaw, pitch));
            lastYaw = yaw;
            lastPitch = pitch;
            aimCooldown = 2;
        }

        // parabole locale (visée souris immédiate, sans attendre l'aller-retour)
        float elev = MathHelper.clamp(-pitch,
                gg.echelon.harbor.block.CannonBlockEntity.PITCH_MIN,
                gg.echelon.harbor.block.CannonBlockEntity.PITCH_MAX);
        path = Cannons.trajectory(mc.world, cannon, yaw, elev, selected, 140);
    }

    // ── rendu de la parabole ──────────────────────────────────────────
    private static void render(WorldRenderContext context) {
        if (!manning || path.isEmpty()) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.world == null) return;

        MatrixStack matrices = context.matrixStack();
        Vec3d cam = context.camera().getPos();
        matrices.push();
        matrices.translate(-cam.x, -cam.y, -cam.z);
        VertexConsumer vc = context.consumers().getBuffer(RenderLayer.getLightning());
        Matrix4f mat = matrices.peek().getPositionMatrix();

        int n = path.size();
        for (int i = 0; i < n; i += 2) {            // 1 point sur 2 : chapelet lisible
            Vec3d p = path.get(i);
            float t = n <= 1 ? 0f : (float) i / (n - 1);
            float[] c = new float[]{
                    NEAR[0] + (FAR[0] - NEAR[0]) * t,
                    NEAR[1] + (FAR[1] - NEAR[1]) * t,
                    NEAR[2] + (FAR[2] - NEAR[2]) * t};
            float s = 0.045f + 0.035f * t;          // le point grossit en s'éloignant
            cube(vc, mat, p, s, c, 0.85f);
        }
        // croix de visée au point de chute
        Vec3d end = path.get(n - 1);
        cross(vc, mat, end, 0.55f, FAR, 0.95f);
        matrices.pop();
    }

    /** petit cube plein centré sur {@code p} (6 quads, zéro allocation lourde). */
    private static void cube(VertexConsumer vc, Matrix4f m, Vec3d p, float s, float[] c, float a) {
        float x0 = (float) p.x - s, y0 = (float) p.y - s, z0 = (float) p.z - s;
        float x1 = (float) p.x + s, y1 = (float) p.y + s, z1 = (float) p.z + s;
        quad(vc, m, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, c, a);
        quad(vc, m, x0, y1, z0, x0, y1, z1, x1, y1, z1, x1, y1, z0, c, a);
        quad(vc, m, x0, y0, z0, x0, y1, z0, x1, y1, z0, x1, y0, z0, c, a);
        quad(vc, m, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, c, a);
        quad(vc, m, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, c, a);
        quad(vc, m, x1, y0, z0, x1, y1, z0, x1, y1, z1, x1, y0, z1, c, a);
    }

    /** croix horizontale posée au point d'impact (deux barres fines croisées). */
    private static void cross(VertexConsumer vc, Matrix4f m, Vec3d p, float r, float[] c, float a) {
        float x = (float) p.x, y = (float) p.y + 0.02f, z = (float) p.z, t = 0.06f;
        quad(vc, m, x - r, y, z - t, x + r, y, z - t, x + r, y, z + t, x - r, y, z + t, c, a);
        quad(vc, m, x - t, y, z - r, x + t, y, z - r, x + t, y, z + r, x - t, y, z + r, c, a);
    }

    private static void quad(VertexConsumer vc, Matrix4f m,
                             float ax, float ay, float az, float bx, float by, float bz,
                             float cx, float cy, float cz, float dx, float dy, float dz,
                             float[] c, float a) {
        vc.vertex(m, ax, ay, az).color(c[0], c[1], c[2], a);
        vc.vertex(m, bx, by, bz).color(c[0], c[1], c[2], a);
        vc.vertex(m, cx, cy, cz).color(c[0], c[1], c[2], a);
        vc.vertex(m, dx, dy, dz).color(c[0], c[1], c[2], a);
    }

    // ── bandeau HUD (au-dessus de la barre d'action) ───────────────────
    private static void hud(DrawContext ctx) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (!manning || mc.player == null || mc.currentScreen != null) return;
        int w = ctx.getScaledWindowWidth(), h = ctx.getScaledWindowHeight();
        int left = reloadLeft();

        Text line = Text.translatable("harbor.cannon.hud",
                Text.translatable(Cannons.NAME_KEY[Cannons.clampType(selected)]),
                ammo[Cannons.clampType(selected)], powder, range);
        Text sub = left > 0
                ? Text.translatable("harbor.cannon.hud.reload", String.format("%.1f", left / 20f))
                : Text.translatable("harbor.cannon.hud.ready");

        int tw = Math.max(mc.textRenderer.getWidth(line), mc.textRenderer.getWidth(sub)) + 16;
        int x = w / 2 - tw / 2, y = h - 78;
        ctx.fill(x, y, x + tw, y + 26, 0xB00D181E);
        ctx.fill(x, y, x + tw, y + 1, HarborUi.CYAN);
        ctx.drawText(mc.textRenderer, line, x + 8, y + 5, HarborUi.CREAM, false);
        ctx.drawText(mc.textRenderer, sub, x + 8, y + 15, left > 0 ? HarborUi.YELLOW : HarborUi.TEAL, false);
    }
}
