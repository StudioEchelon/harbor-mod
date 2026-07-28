package gg.echelon.harbor.client.fx;

import gg.echelon.harbor.client.ClientPerf;
import gg.echelon.harbor.network.ZirconBeamPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * LE RAYON DU BÂTON EN ZIRCON (rendu monde, client).
 *
 * <p>Le rayon est un hitscan côté serveur : aucune entité ne le porte, donc
 * sans ce fichier le joueur ne verrait <b>rien</b> — juste des mobs qui perdent
 * de la vie. On dessine ici le trait lui-même, à partir des deux extrémités
 * envoyées par {@link ZirconBeamPayload}.</p>
 *
 * <p>Technique : deux quads croisés face caméra (même pattern que les tracers
 * de {@code GunFx}) poussés dans la couche additive {@code getLightning()} —
 * un cœur blanc étroit dans une gaine colorée plus large, qui s'amincit et
 * s'estompe sur {@link #LIFE} secondes.</p>
 */
public final class ZirconBeamFx {

    private record Beam(Vec3d from, Vec3d to, float r, float g, float b, long startNanos) {}

    private static final List<Beam> BEAMS = new ArrayList<>();
    /** durée de vie du trait, en secondes. */
    private static final double LIFE = 0.42;
    /** garde-fou mémoire (un rayon toutes les 5 s par joueur, ça ne s'empile pas). */
    private static final int MAX = 32;

    private ZirconBeamFx() {}

    public static void init() {
        ClientPlayNetworking.registerGlobalReceiver(ZirconBeamPayload.ID, (payload, ctx) ->
                ctx.client().execute(() -> add(payload)));
        ClientPerf.world("zircon-beam", ZirconBeamFx::render);
    }

    private static void add(ZirconBeamPayload p) {
        if (BEAMS.size() >= MAX) BEAMS.remove(0);
        // ordinal du thème : 0 = FIRE, 1 = ICE, 2 = MAGIC (ZirconElement.El)
        float r, g, b;
        switch (p.el()) {
            case 0 -> { r = 1.00f; g = 0.45f; b = 0.16f; }
            case 1 -> { r = 0.31f; g = 0.76f; b = 0.91f; }
            default -> { r = 0.71f; g = 0.35f; b = 0.88f; }
        }
        BEAMS.add(new Beam(new Vec3d(p.x1(), p.y1(), p.z1()), new Vec3d(p.x2(), p.y2(), p.z2()),
                r, g, b, System.nanoTime()));
    }

    private static void render(WorldRenderContext context) {
        if (BEAMS.isEmpty()) return;
        MatrixStack matrices = context.matrixStack();
        if (matrices == null || context.consumers() == null) return;
        Vec3d cam = context.camera().getPos();

        matrices.push();
        matrices.translate(-cam.x, -cam.y, -cam.z);
        Matrix4f mat = matrices.peek().getPositionMatrix();
        VertexConsumer vc = context.consumers().getBuffer(RenderLayer.getLightning());
        long now = System.nanoTime();

        for (Iterator<Beam> it = BEAMS.iterator(); it.hasNext(); ) {
            Beam beam = it.next();
            double age = (now - beam.startNanos) / 1e9;
            if (age > LIFE) { it.remove(); continue; }
            draw(vc, mat, cam, beam, (float) (age / LIFE));
        }
        matrices.pop();
    }

    /** gaine colorée + cœur blanc, tous deux face caméra, qui s'amincissent. */
    private static void draw(VertexConsumer vc, Matrix4f mat, Vec3d cam, Beam beam, float p) {
        Vec3d full = beam.to.subtract(beam.from);
        double len = full.length();
        if (len < 0.05) return;
        Vec3d dir = full.multiply(1.0 / len);
        Vec3d mid = beam.from.add(dir.multiply(len * 0.5));
        Vec3d side = dir.crossProduct(cam.subtract(mid));
        if (side.lengthSquared() < 1e-6) return;
        side = side.normalize();

        float fade = 1f - p;
        float alpha = fade * fade;                 // extinction douce
        double sheath = 0.11 * (0.35 + 0.65 * fade);
        double core = sheath * 0.34;

        Vec3d s1 = side.multiply(sheath), s2 = side.multiply(core);
        // gaine : teintée, plus transparente
        quad(vc, mat, beam.from.subtract(s1), beam.from.add(s1), beam.to.add(s1), beam.to.subtract(s1),
                beam.r, beam.g, beam.b, alpha * 0.55f);
        // cœur : blanc chaud, opaque tant que le trait est jeune
        quad(vc, mat, beam.from.subtract(s2), beam.from.add(s2), beam.to.add(s2), beam.to.subtract(s2),
                1f, 1f, 1f, alpha * 0.95f);
    }

    /** quad double face (recto + verso) — sinon le trait disparaît de profil. */
    private static void quad(VertexConsumer vc, Matrix4f mat, Vec3d p1, Vec3d p2, Vec3d p3, Vec3d p4,
                             float r, float g, float b, float a) {
        v(vc, mat, p1, r, g, b, a); v(vc, mat, p2, r, g, b, a);
        v(vc, mat, p3, r, g, b, a); v(vc, mat, p4, r, g, b, a);
        v(vc, mat, p4, r, g, b, a); v(vc, mat, p3, r, g, b, a);
        v(vc, mat, p2, r, g, b, a); v(vc, mat, p1, r, g, b, a);
    }

    private static void v(VertexConsumer vc, Matrix4f mat, Vec3d p, float r, float g, float b, float a) {
        vc.vertex(mat, (float) p.x, (float) p.y, (float) p.z).color(r, g, b, a);
    }
}
