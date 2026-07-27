package gg.echelon.harbor.client.fx;

import gg.echelon.harbor.client.ClientPortals;
import gg.echelon.harbor.client.render.MeshRenderer;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.text.Style;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

/**
 * Portail de donjon : vortex spirale animé dans le plan de la porte, anneaux de
 * runes en orbite, cercle runique au sol, pilier de charge, particules, et
 * hologramme flottant (nom en vague dégradée, difficulté, jauge d'ouverture).
 * Le mesh Meshy « dungeon_portal » est rendu automatiquement s'il est présent.
 */
public final class PortalRenderer {

    private static final Style FONT = Style.EMPTY.withFont(Identifier.of("harbor", "smooth"));

    /** couleurs par difficulté : lagon / abysses / maudit. */
    private static final int[] COLORS = {0x37E6C8, 0x37E6C8, 0xB44CFF, 0xFF5A3C};

    // mesh optionnel : dungeon_portal.mesh.json + dungeon_portal_palette.png
    private static float[][] mesh;
    private static Identifier meshTex;
    private static boolean meshTried;

    /** état d'anim par portail : [0]=dernière charge vue, [1]=instant du burst d'ouverture (s). */
    private static final java.util.Map<net.minecraft.util.math.BlockPos, double[]> STATE = new java.util.HashMap<>();

    /** découpage lettre-à-lettre d'un nom de portail, mémoïsé (cf. hologram()). */
    private record Glyphs(Text[] chars, float[] widths, float total) {}

    private static final java.util.Map<String, Glyphs> GLYPHS = new java.util.HashMap<>();

    /** au-delà, l'hologramme est illisible : on ne paie plus son texte ni sa plaque. */
    private static final double HOLO_DIST = 48;

    private PortalRenderer() {}

    private static void tryLoadMesh() {
        if (meshTried) return;
        meshTried = true;
        try {
            mesh = MeshRenderer.load("dungeon_portal");
            meshTex = Identifier.of("harbor", "textures/item/dungeon_portal_palette.png");
        } catch (Exception e) {
            mesh = null;   // pas encore de modèle : le vortex procédural porte le portail seul
        }
    }

    public static void render(WorldRenderContext context) {
        var list = ClientPortals.LIST;
        if (list.isEmpty()) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.world == null || client.player == null) return;
        tryLoadMesh();

        MatrixStack matrices = context.matrixStack();
        Vec3d cam = context.camera().getPos();
        double t = System.nanoTime() / 1e9;

        matrices.push();
        matrices.translate(-cam.x, -cam.y, -cam.z);

        // FUITE (corrigée) : STATE n'était jamais purgé — une entrée par portail
        // jamais retirée, ni quand un portail disparaît, ni à la déconnexion.
        if (STATE.size() > list.size()) {
            java.util.Set<net.minecraft.util.math.BlockPos> live = new java.util.HashSet<>();
            for (ClientPortals.P p : list) live.add(p.pos());
            STATE.keySet().retainAll(live);
        }

        for (ClientPortals.P p : list) {
            Vec3d base = Vec3d.ofCenter(p.pos()).add(0, -0.5, 0);   // sol du portail
            double dist = cam.distanceTo(base);
            if (dist > 96) continue;
            float fade = (float) MathHelper.clamp(1.4 - dist / 72.0, 0, 1);

            int color = COLORS[MathHelper.clamp(p.difficulty(), 1, 3)];
            float cr = ((color >> 16) & 0xFF) / 255f;
            float cg = ((color >> 8) & 0xFF) / 255f;
            float cb = (color & 0xFF) / 255f;

            double rad = Math.toRadians(p.yaw());
            Vec3d right = new Vec3d(Math.cos(rad), 0, Math.sin(rad));
            Vec3d up = new Vec3d(0, 1, 0);
            Vec3d gate = base.add(0, 2.0, 0);   // centre de l'ouverture de la porte

            float charge = p.charge();
            float pulse = 0.75f + 0.25f * (float) Math.sin(t * 3.1);

            // détection de l'OUVERTURE : la charge retombe d'un coup → burst
            double[] st = STATE.computeIfAbsent(p.pos(), k -> new double[]{0, -10});
            if (st[0] > 0.85 && charge < 0.1f) st[1] = t;
            st[0] = charge;
            double burstAge = t - st[1];

            // ── mesh Meshy (porte 4,5 blocs) — rendu AVANT le fetch lightning
            // (changer de layer sur l'Immediate clôt le buffer précédent)
            if (mesh != null) {
                // lévitation lente + tangage doux + tremblement qui monte avec la charge
                float bobM = (float) Math.sin(t * 1.1) * 0.045f + 0.05f;
                float sway = (float) Math.sin(t * 0.55) * 1.3f;
                float tremX = charge > 0.01f ? (float) Math.sin(t * 43) * 0.022f * charge : 0f;
                float tremZ = charge > 0.01f ? (float) Math.sin(t * 37 + 1.7) * 0.022f * charge : 0f;
                float grow = 1f + charge * 0.025f * (float) Math.sin(t * 16);
                matrices.push();
                matrices.translate(base.x + tremX, base.y + bobM, base.z + tremZ);
                matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(-p.yaw() + sway));
                matrices.scale(grow, grow, grow);
                MeshRenderer.renderRaw(matrices, context.consumers(), 0xF000F0, mesh, meshTex, false);
                matrices.pop();
            }

            VertexConsumer vc = context.consumers().getBuffer(RenderLayer.getLightning());
            Matrix4f mat = matrices.peek().getPositionMatrix();

            // ── VORTEX : 3 bras spiraux dans le plan de la porte, aspirés vers le centre
            int arms = 3, segs = 22;
            float spin = (float) (t * (2.0 + charge * 5.0));
            float maxR = 0.95f + charge * 0.15f;   // reste dans l'ouverture de l'arche
            for (int arm = 0; arm < arms; arm++) {
                double a0 = arm * (Math.PI * 2 / arms);
                for (int s2 = 0; s2 < segs; s2++) {
                    float f0 = s2 / (float) segs, f1 = (s2 + 1) / (float) segs;
                    double r0 = 0.12 + f0 * maxR, r1 = 0.12 + f1 * maxR;
                    double an0 = a0 + f0 * 4.6 - spin, an1 = a0 + f1 * 4.6 - spin;
                    float w0 = 0.10f * (1f - f0 * 0.55f), w1 = 0.10f * (1f - f1 * 0.55f);
                    Vec3d c0 = gate.add(right.multiply(Math.cos(an0) * r0)).add(up.multiply(Math.sin(an0) * r0));
                    Vec3d c1 = gate.add(right.multiply(Math.cos(an1) * r1)).add(up.multiply(Math.sin(an1) * r1));
                    Vec3d n0 = c0.subtract(gate).normalize().multiply(w0);
                    Vec3d n1 = c1.subtract(gate).normalize().multiply(w1);
                    // centre chauffé à blanc, bord couleur de difficulté, alpha qui meurt au bord
                    float heat0 = 1f - f0, heat1 = 1f - f1;
                    float a0f = (0.55f * (1f - f0) + 0.10f) * fade * pulse;
                    float a1f = (0.55f * (1f - f1) + 0.10f) * fade * pulse;
                    quad(vc, mat,
                            c0.subtract(n0), c1.subtract(n1), c1.add(n1), c0.add(n0),
                            MathHelper.lerp(heat0, cr, 1f), MathHelper.lerp(heat0, cg, 1f), MathHelper.lerp(heat0, cb, 1f), a0f,
                            MathHelper.lerp(heat1, cr, 1f), MathHelper.lerp(heat1, cg, 1f), MathHelper.lerp(heat1, cb, 1f), a1f);
                }
            }

            // ── ASPIRATION : traits radiaux avalés vers le cœur pendant la charge
            if (charge > 0.03f) {
                int streaks = 12;
                for (int i = 0; i < streaks; i++) {
                    double ang = i * 2.399963 + Math.floor(t * 1.6 + i * 0.37);   // angle pseudo-aléatoire stable
                    double ph = (t * (1.5 + charge * 1.6) + i * 0.83) % 1.0;
                    double rr = (2.6 - ph * 2.35);
                    double len = 0.55 * (0.4 + ph);
                    Vec3d dir = right.multiply(Math.cos(ang)).add(up.multiply(Math.sin(ang)));
                    Vec3d aIn = gate.add(dir.multiply(rr));
                    Vec3d aOut = gate.add(dir.multiply(rr + len));
                    Vec3d side = dir.crossProduct(right.crossProduct(up)).normalize().multiply(0.028);
                    float aA = (float) (charge * ph * 0.85) * fade;
                    quad(vc, mat, aIn.subtract(side), aOut.subtract(side), aOut.add(side), aIn.add(side),
                            1f, 1f, 1f, aA, cr, cg, cb, aA * 0.15f);
                }
            }

            // ── BURST d'ouverture : onde de choc + flash au moment du départ
            if (burstAge >= 0 && burstAge < 0.85) {
                float bp = (float) (burstAge / 0.85);
                float eOut = 1f - (1f - bp) * (1f - bp);   // ease-out
                float bAlpha = (1f - bp) * fade;
                // onde dans le plan de la porte
                double wr = 0.2 + eOut * 3.6;
                int n = 26;
                for (int i = 0; i < n; i++) {
                    double a0 = Math.PI * 2 * i / n, a1 = Math.PI * 2 * (i + 1) / n;
                    Vec3d q1 = gate.add(right.multiply(Math.cos(a0) * wr)).add(up.multiply(Math.sin(a0) * wr));
                    Vec3d q2 = gate.add(right.multiply(Math.cos(a1) * wr)).add(up.multiply(Math.sin(a1) * wr));
                    Vec3d q3 = gate.add(right.multiply(Math.cos(a1) * (wr + 0.22))).add(up.multiply(Math.sin(a1) * (wr + 0.22)));
                    Vec3d q4 = gate.add(right.multiply(Math.cos(a0) * (wr + 0.22))).add(up.multiply(Math.sin(a0) * (wr + 0.22)));
                    quad(vc, mat, q1, q2, q3, q4, 1f, 1f, 1f, bAlpha, cr, cg, cb, bAlpha * 0.2f);
                }
                // onde au sol
                ringFlat(vc, mat, base.add(0, 0.06, 0), 0.4 + eOut * 4.4, 0.3, cr, cg, cb, bAlpha * 0.8f);
                // flash du cœur
                diamond(vc, mat, gate, cam, 1.6f * (1f - bp) + 0.3f, 1f, 1f, 1f, bAlpha);
            }

            // ── cœur : éventail de losanges concentriques qui respirent
            for (int ring = 0; ring < 3; ring++) {
                double r = (0.14 + ring * 0.10) * (1 + 0.12 * Math.sin(t * 4 + ring));
                float a = (0.75f - ring * 0.2f) * fade * pulse;
                int n = 8;
                for (int i = 0; i < n; i++) {
                    double b0 = Math.PI * 2 * i / n + spin * 0.5, b1 = Math.PI * 2 * (i + 1) / n + spin * 0.5;
                    Vec3d q1 = gate.add(right.multiply(Math.cos(b0) * r)).add(up.multiply(Math.sin(b0) * r));
                    Vec3d q2 = gate.add(right.multiply(Math.cos(b1) * r)).add(up.multiply(Math.sin(b1) * r));
                    quad(vc, mat, gate, q1, q2, gate,
                            1f, 1f, 1f, a, MathHelper.lerp(0.5f, cr, 1f), MathHelper.lerp(0.5f, cg, 1f),
                            MathHelper.lerp(0.5f, cb, 1f), a * 0.4f);
                }
            }

            // ── ANNEAUX DE RUNES : 2 orbites horizontales contrarotatives (losanges)
            for (int ringI = 0; ringI < 2; ringI++) {
                double h = ringI == 0 ? 0.5 : 4.75;    // bas des piliers / au-dessus du linteau
                // les runes CONVERGENT vers la porte et accélèrent pendant la charge
                double orbR = (ringI == 0 ? 2.25 : 1.1) * (1 - 0.42 * charge);
                double dir = ringI == 0 ? 1 : -1;
                int n = 9;
                for (int i = 0; i < n; i++) {
                    double a = Math.PI * 2 * i / n + t * 0.9 * dir * (1 + 2.6 * charge);
                    Vec3d c = base.add(Math.cos(a) * orbR, h + Math.sin(t * 2.2 + i) * 0.07, Math.sin(a) * orbR);
                    diamond(vc, mat, c, cam, 0.075f + charge * 0.03f,
                            MathHelper.lerp(0.35f, cr, 1f), MathHelper.lerp(0.35f, cg, 1f),
                            MathHelper.lerp(0.35f, cb, 1f), (0.55f + 0.3f * (float) Math.sin(t * 3 + i * 1.3)) * fade);
                }
            }

            // ── CERCLE RUNIQUE AU SOL : anneau + tirets tournants
            Vec3d ground = base.add(0, 0.04, 0);
            ringFlat(vc, mat, ground, 2.55, 0.12, cr, cg, cb, 0.5f * fade);
            int dashes = 14;
            for (int i = 0; i < dashes; i++) {
                double a = Math.PI * 2 * i / dashes - t * 0.6;
                double r0 = 2.85, r1 = 3.1;
                Vec3d q1 = ground.add(Math.cos(a) * r0, 0, Math.sin(a) * r0);
                Vec3d q2 = ground.add(Math.cos(a + 0.16) * r0, 0, Math.sin(a + 0.16) * r0);
                Vec3d q3 = ground.add(Math.cos(a + 0.16) * r1, 0, Math.sin(a + 0.16) * r1);
                Vec3d q4 = ground.add(Math.cos(a) * r1, 0, Math.sin(a) * r1);
                quad(vc, mat, q1, q2, q3, q4, cr, cg, cb, 0.38f * fade, cr, cg, cb, 0.08f * fade);
            }

            // ── PILIER DE CHARGE : colonne de lumière croisée qui monte avec l'ouverture
            if (charge > 0.01f) {
                float ph = 3.4f * charge;
                float pa = 0.5f * charge * fade;
                for (int k = 0; k < 2; k++) {
                    Vec3d dirV = k == 0 ? right : new Vec3d(-right.z, 0, right.x);
                    Vec3d w = dirV.multiply(0.42);
                    Vec3d b1 = base.add(w.negate()), b2 = base.add(w);
                    quad(vc, mat, b1, b2, b2.add(0, ph, 0), b1.add(0, ph, 0),
                            1f, 1f, 1f, pa, cr, cg, cb, 0f);
                }
            }

            // ── PARTICULES : spirale montante aspirée (client-side, léger)
            if (client.world.random.nextFloat() < 0.7f * fade) {
                double a = client.world.random.nextDouble() * Math.PI * 2;
                double r = 1.9 + client.world.random.nextDouble() * 0.8;
                client.world.addParticle(ParticleTypes.END_ROD,
                        base.x + Math.cos(a) * r, base.y + 0.1, base.z + Math.sin(a) * r,
                        -Math.cos(a) * 0.02, 0.055 + charge * 0.08, -Math.sin(a) * 0.02);
            }
            if (charge > 0.3f && client.world.random.nextFloat() < charge) {
                client.world.addParticle(ParticleTypes.REVERSE_PORTAL,
                        gate.x + (client.world.random.nextDouble() - 0.5) * 1.6,
                        gate.y + (client.world.random.nextDouble() - 0.5) * 1.6,
                        gate.z + (client.world.random.nextDouble() - 0.5) * 1.6,
                        0, 0.02, 0);
            }

            // ── HOLOGRAMME (illisible de loin : on coupe au lieu de le payer)
            if (dist <= HOLO_DIST) {
                hologram(context, matrices, client, p, base, cam, t, fade, color, charge, dist);
            }
        }

        matrices.pop();
    }

    // ── hologramme flottant : plaque, nom en vague dégradée, difficulté, jauge ──
    private static void hologram(WorldRenderContext context, MatrixStack matrices, MinecraftClient client,
                                 ClientPortals.P p, Vec3d base, Vec3d cam, double t,
                                 float fade, int color, float charge, double dist) {
        TextRenderer tr = client.textRenderer;
        float bob = (float) Math.sin(t * 1.4) * 0.06f;
        Vec3d holo = base.add(0, 5.35 + bob, 0);   // au-dessus de la porte de 4,5 blocs

        // plaque translucide billboard (quads face caméra)
        Vec3d toCam = cam.subtract(holo).normalize();
        Vec3d hRight = toCam.crossProduct(new Vec3d(0, 1, 0)).normalize().multiply(-1);
        Vec3d hUp = hRight.crossProduct(toCam).normalize();
        VertexConsumer vc = context.consumers().getBuffer(RenderLayer.getLightning());
        Matrix4f mat = matrices.peek().getPositionMatrix();

        float pw = Math.max(1.15f, tr.getWidth(p.name().toUpperCase()) * 0.014f * 1.35f + 0.5f);
        float phh = 0.62f;
        plate(vc, mat, holo, hRight, hUp, pw, phh, 0.02f, 0.03f, 0.06f, 0.55f * fade);
        // liseré couleur en haut et bas de plaque
        float cr = ((color >> 16) & 0xFF) / 255f, cg = ((color >> 8) & 0xFF) / 255f, cb = (color & 0xFF) / 255f;
        plate(vc, mat, holo.add(hUp.multiply(phh / 2 + 0.015)), hRight, hUp, pw, 0.03f, cr, cg, cb, 0.85f * fade);
        plate(vc, mat, holo.add(hUp.multiply(-phh / 2 - 0.015)), hRight, hUp, pw, 0.03f, cr, cg, cb, 0.85f * fade);

        // textes
        matrices.push();
        matrices.translate(holo.x, holo.y, holo.z);
        matrices.multiply(context.camera().getRotation());
        float sc = 0.019f;
        matrices.scale(-sc, -sc, sc);
        Matrix4f tm = matrices.peek().getPositionMatrix();
        int aTxt = (int) (fade * 255) << 24;

        // nom : vague lettre à lettre + dégradé blanc → couleur difficulté
        String name = p.name().toUpperCase();
        // PERF : on construisait 2×N objets Text et on faisait 2×N mesures de
        // texte PAR PORTAIL PAR FRAME, pour un nom qui ne change jamais. Le
        // découpage lettre-à-lettre (Text + largeur) est mémoïsé par nom.
        Glyphs gl = GLYPHS.computeIfAbsent(name, n -> {
            Text[] chars = new Text[n.length()];
            float[] widths = new float[n.length()];
            float sum = 0;
            for (int i = 0; i < n.length(); i++) {
                chars[i] = Text.literal(String.valueOf(n.charAt(i))).setStyle(FONT);
                widths[i] = tr.getWidth(chars[i]) * 1.35f;
                sum += widths[i];
            }
            return new Glyphs(chars, widths, sum);
        });
        float x = -gl.total() / 2;
        for (int i = 0; i < name.length(); i++) {
            Text ch = gl.chars()[i];
            float wch = gl.widths()[i];
            float wave = (float) Math.sin(t * 4.2 + i * 0.55) * 1.4f;
            float g = name.length() <= 1 ? 0 : i / (float) (name.length() - 1);
            int col = lerpColor(0xFFFFFF, color, g);
            matrices.push();
            matrices.translate(x + wch / 2, -13 + wave, 0);
            matrices.scale(1.35f, 1.35f, 1f);
            tr.draw(ch, -(wch / 1.35f) / 2f, 0, col | aTxt, false,
                    matrices.peek().getPositionMatrix(), context.consumers(),
                    TextRenderer.TextLayerType.SEE_THROUGH, 0, 0xF000F0);
            matrices.pop();
            x += wch;
        }

        // difficulté : étoiles dorées + libellé
        String diffName = switch (p.difficulty()) { case 2 -> "ABYSSES"; case 3 -> "MAUDIT"; default -> "LAGON"; };
        Text diff = Text.literal("✦".repeat(p.difficulty()) + "  " + diffName + "  " + "✦".repeat(p.difficulty()))
                .setStyle(FONT);
        tr.draw(diff, -tr.getWidth(diff) / 2f, 1, 0xFFD060 | aTxt, false, tm, context.consumers(),
                TextRenderer.TextLayerType.SEE_THROUGH, 0, 0xF000F0);

        // bas : invite pulsante OU jauge d'ouverture
        if (charge > 0.01f) {
            Text open = Text.literal("OUVERTURE  " + (int) (charge * 100) + "%").setStyle(FONT);
            tr.draw(open, -tr.getWidth(open) / 2f, 12, 0xFFFFFF | aTxt, false, tm, context.consumers(),
                    TextRenderer.TextLayerType.SEE_THROUGH, 0, 0xF000F0);
        } else {
            float blink = 0.55f + 0.45f * (float) Math.sin(t * 2.6);
            int aB = (int) (fade * blink * 255) << 24;
            Text hint = Text.literal("◈  ENTRE DANS LE CERCLE  ◈").setStyle(FONT);
            tr.draw(hint, -tr.getWidth(hint) / 2f, 12, 0xBFEFFF | aB, false, tm, context.consumers(),
                    TextRenderer.TextLayerType.SEE_THROUGH, 0, 0xF000F0);
        }

        // distance discrète sous la plaque
        Text d = Text.literal((int) dist + "m").setStyle(FONT);
        tr.draw(d, -tr.getWidth(d) / 2f, 24, 0x88CFE8FF & 0x00FFFFFF | ((int) (fade * 130) << 24), false,
                tm, context.consumers(), TextRenderer.TextLayerType.SEE_THROUGH, 0, 0xF000F0);
        matrices.pop();

        // jauge d'ouverture : barre sous la plaque (quads monde)
        if (charge > 0.01f) {
            // le rendu texte a clos le buffer lightning : re-fetch obligatoire
            vc = context.consumers().getBuffer(RenderLayer.getLightning());
            mat = matrices.peek().getPositionMatrix();
            Vec3d barC = holo.add(hUp.multiply(-phh / 2 - 0.13));
            float bw = 1.1f;
            plate(vc, mat, barC, hRight, hUp, bw + 0.04f, 0.09f, 0.02f, 0.03f, 0.06f, 0.7f * fade);
            Vec3d fillC = barC.add(hRight.multiply(-(bw / 2) * (1 - charge)));
            plate(vc, mat, fillC, hRight, hUp, bw * charge, 0.06f, cr, cg, cb, 0.95f * fade);
        }
    }

    // ── helpers géométrie ─────────────────────────────────────────────
    private static void quad(VertexConsumer vc, Matrix4f mat, Vec3d p1, Vec3d p2, Vec3d p3, Vec3d p4,
                             float r1, float g1, float b1, float a1,
                             float r2, float g2, float b2, float a2) {
        v(vc, mat, p1, r1, g1, b1, a1); v(vc, mat, p2, r2, g2, b2, a2);
        v(vc, mat, p3, r2, g2, b2, a2); v(vc, mat, p4, r1, g1, b1, a1);
        v(vc, mat, p4, r1, g1, b1, a1); v(vc, mat, p3, r2, g2, b2, a2);
        v(vc, mat, p2, r2, g2, b2, a2); v(vc, mat, p1, r1, g1, b1, a1);
    }

    /** losange billboard face caméra. */
    private static void diamond(VertexConsumer vc, Matrix4f mat, Vec3d c, Vec3d cam, float s,
                                float r, float g, float b, float a) {
        Vec3d toCam = cam.subtract(c).normalize();
        Vec3d ri = toCam.crossProduct(new Vec3d(0, 1, 0)).normalize().multiply(s);
        Vec3d up = ri.crossProduct(toCam).normalize().multiply(s);
        quad(vc, mat, c.add(up), c.add(ri), c.subtract(up), c.subtract(ri), r, g, b, a, r, g, b, a * 0.35f);
    }

    /** anneau plat au sol. */
    private static void ringFlat(VertexConsumer vc, Matrix4f mat, Vec3d c, double rad, double w,
                                 float r, float g, float b, float a) {
        int n = 24;
        for (int i = 0; i < n; i++) {
            double a0 = Math.PI * 2 * i / n, a1 = Math.PI * 2 * (i + 1) / n;
            Vec3d q1 = c.add(Math.cos(a0) * rad, 0, Math.sin(a0) * rad);
            Vec3d q2 = c.add(Math.cos(a1) * rad, 0, Math.sin(a1) * rad);
            Vec3d q3 = c.add(Math.cos(a1) * (rad + w), 0, Math.sin(a1) * (rad + w));
            Vec3d q4 = c.add(Math.cos(a0) * (rad + w), 0, Math.sin(a0) * (rad + w));
            quad(vc, mat, q1, q2, q3, q4, r, g, b, a, r, g, b, a * 0.25f);
        }
    }

    /** plaque billboard centrée (largeur/hauteur en blocs). */
    private static void plate(VertexConsumer vc, Matrix4f mat, Vec3d c, Vec3d right, Vec3d up,
                              float w, float h, float r, float g, float b, float a) {
        Vec3d p1 = c.add(right.multiply(-w / 2)).add(up.multiply(-h / 2));
        Vec3d p2 = c.add(right.multiply(w / 2)).add(up.multiply(-h / 2));
        Vec3d p3 = c.add(right.multiply(w / 2)).add(up.multiply(h / 2));
        Vec3d p4 = c.add(right.multiply(-w / 2)).add(up.multiply(h / 2));
        quad(vc, mat, p1, p2, p3, p4, r, g, b, a, r, g, b, a);
    }

    private static void v(VertexConsumer vc, Matrix4f mat, Vec3d p, float r, float g, float b, float a) {
        vc.vertex(mat, (float) p.x, (float) p.y, (float) p.z).color(r, g, b, a);
    }

    private static int lerpColor(int c1, int c2, float f) {
        int r = (int) MathHelper.lerp(f, (c1 >> 16) & 0xFF, (c2 >> 16) & 0xFF);
        int g = (int) MathHelper.lerp(f, (c1 >> 8) & 0xFF, (c2 >> 8) & 0xFF);
        int b = (int) MathHelper.lerp(f, c1 & 0xFF, c2 & 0xFF);
        return (r << 16) | (g << 8) | b;
    }
}
