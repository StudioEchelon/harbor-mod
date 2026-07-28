package gg.echelon.harbor.client.render;

import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import org.joml.Matrix4f;

/**
 * Rendu low-poly des nouvelles variantes de débris (4-9) : quads solides
 * colorés, zéro texture — chaque silhouette doit se lire de loin.
 * Appelé depuis le renderer de DriftEntity (HarborClient), origine = centre du débris.
 */
public final class DriftVariantRender {

    private static final Identifier WHITE = Identifier.of("minecraft", "textures/misc/white.png");
    private static final int GLOW = 0xF000F0;   // plein feu : pour ce qui doit briller

    private DriftVariantRender() {}

    /**
     * Variantes prises en charge ici plutôt que par un bloc vanilla.
     * 1 (baril), 10 (baril verrouillé), 11 (luckyblock) et 12 (mimic dormant)
     * passent par {@link DriftProps} : VRAIS modèles 3D texturés.
     * <p><b>1 et 12 doivent rendre EXACTEMENT la même chose</b> — un mimic
     * repérable à l'œil ne serait plus un piège.</p>
     */
    public static boolean handles(int variant) {
        return variant >= 4 || variant == 1;
    }

    public static void render(int variant, MatrixStack matrices,
                              VertexConsumerProvider consumers, int light) {
        // ── modèles TEXTURÉS (atlas drift_props.png) ──
        switch (variant) {
            case 1, 12 -> {   // baril standard ET mimic dormant : indiscernables
                DriftProps.barrel(matrices, DriftProps.buffer(consumers), light);
                return;
            }
            case 10 -> {
                DriftProps.lockedBarrel(matrices, DriftProps.buffer(consumers), light);
                return;
            }
            case 11 -> {
                float pulse = (float) (0.5 + 0.5 * Math.sin(System.nanoTime() / 2.2e8));
                DriftProps.luckyBlock(matrices, DriftProps.buffer(consumers), light, pulse);
                return;
            }
            default -> { }
        }
        // ── anciennes variantes low-poly non texturées (4-9) ──
        VertexConsumer vc = consumers.getBuffer(RenderLayer.getEntityCutoutNoCull(WHITE));
        switch (variant) {
            case 4 -> bottle(matrices, vc, light);
            case 5 -> net(matrices, vc, light);
            case 6 -> powderBarrel(matrices, vc, light);
            case 7 -> carcass(matrices, vc, light);
            case 8 -> cooler(matrices, vc, light);
            case 9 -> buoy(matrices, vc, light);
        }
    }

    // ── 4 · bouteille à message : petit verre vert qui accroche la lumière ──
    private static void bottle(MatrixStack m, VertexConsumer vc, int light) {
        box(m, vc, GLOW, -0.14f, 0.00f, -0.14f, 0.14f, 0.34f, 0.14f, 0x59A86B);   // corps (verre vert, émissif léger)
        box(m, vc, GLOW, -0.06f, 0.34f, -0.06f, 0.06f, 0.50f, 0.06f, 0x4C905C);   // goulot
        box(m, vc, light, -0.05f, 0.50f, -0.05f, 0.05f, 0.58f, 0.05f, 0xB0885A);  // bouchon liège
        box(m, vc, light, -0.10f, 0.06f, -0.145f, 0.10f, 0.26f, -0.13f, 0xE8DCC0); // le papier visible dedans
    }

    // ── 5 · filet abandonné : natte plate brun foncé + flotteurs ──
    private static void net(MatrixStack m, VertexConsumer vc, int light) {
        box(m, vc, light, -0.70f, 0.00f, -0.70f, 0.70f, 0.07f, 0.70f, 0x4F3A24);  // natte
        for (int i = -2; i <= 2; i++) {                                            // cordages croisés
            box(m, vc, light, -0.70f, 0.07f, i * 0.28f - 0.03f, 0.70f, 0.11f, i * 0.28f + 0.03f, 0x6B5233);
            box(m, vc, light, i * 0.28f - 0.03f, 0.07f, -0.70f, i * 0.28f + 0.03f, 0.11f, 0.70f, 0x6B5233);
        }
        box(m, vc, light, -0.62f, 0.07f, -0.62f, -0.42f, 0.24f, -0.42f, 0xD8C49A); // flotteur liège
        box(m, vc, light, 0.40f, 0.07f, 0.44f, 0.60f, 0.24f, 0.64f, 0xD8C49A);     // flotteur liège
        box(m, vc, light, 0.20f, 0.07f, -0.35f, 0.44f, 0.16f, -0.20f, 0x9FB4B8);   // un poisson pris (gris-bleu)
    }

    // ── 6 · tonneau de poudre : baril sombre + BANDE ROUGE = danger ──
    private static void powderBarrel(MatrixStack m, VertexConsumer vc, int light) {
        box(m, vc, light, -0.38f, 0.00f, -0.38f, 0.38f, 0.80f, 0.38f, 0x4A3421);   // fût brun sombre
        box(m, vc, light, -0.40f, 0.34f, -0.40f, 0.40f, 0.48f, 0.40f, 0xC12E22);   // LA bande rouge
        box(m, vc, light, -0.40f, 0.06f, -0.40f, 0.40f, 0.12f, 0.40f, 0x2E2A26);   // cerclage bas
        box(m, vc, light, -0.40f, 0.68f, -0.40f, 0.40f, 0.74f, 0.40f, 0x2E2A26);   // cerclage haut
        box(m, vc, light, -0.34f, 0.80f, -0.34f, 0.34f, 0.86f, 0.34f, 0x24211E);   // couvercle sombre
        box(m, vc, light, -0.04f, 0.86f, -0.04f, 0.04f, 1.00f, 0.04f, 0x8A7B5C);   // la mèche qui dépasse
    }

    // ── 7 · carcasse de poisson géant : longue, pâle, avec la queue ──
    private static void carcass(MatrixStack m, VertexConsumer vc, int light) {
        box(m, vc, light, -1.00f, 0.00f, -0.35f, 0.55f, 0.48f, 0.35f, 0xB9C4C6);   // corps (gris pâle)
        box(m, vc, light, -1.00f, 0.05f, -0.28f, 0.55f, 0.20f, 0.28f, 0xE3E9E8);   // ventre clair
        box(m, vc, light, 0.55f, 0.06f, -0.16f, 0.86f, 0.34f, 0.16f, 0xA7B3B5);    // pédoncule
        box(m, vc, light, 0.86f, -0.06f, -0.04f, 1.02f, 0.62f, 0.04f, 0x93A1A3);   // nageoire caudale
        box(m, vc, light, -0.30f, 0.48f, -0.04f, 0.20f, 0.66f, 0.04f, 0x93A1A3);   // dorsale
        for (int i = 0; i < 3; i++) {                                              // côtes apparentes
            float x = -0.75f + i * 0.30f;
            box(m, vc, light, x, 0.10f, -0.36f, x + 0.08f, 0.44f, 0.36f, 0xEDEFEA);
        }
        box(m, vc, light, -1.00f, 0.14f, -0.30f, -0.92f, 0.30f, -0.14f, 0x2E2E2E); // œil mort
    }

    // ── 8 · glacière dérivante : caisse blanche, couvercle cyan ──
    private static void cooler(MatrixStack m, VertexConsumer vc, int light) {
        box(m, vc, light, -0.45f, 0.00f, -0.32f, 0.45f, 0.42f, 0.32f, 0xF2F4F1);   // cuve blanche
        box(m, vc, light, -0.48f, 0.42f, -0.35f, 0.48f, 0.58f, 0.35f, 0x2FA8C4);   // couvercle cyan
        box(m, vc, light, -0.14f, 0.58f, -0.06f, 0.14f, 0.66f, 0.06f, 0x1F7A90);   // poignée
    }

    // ── 9 · bouée d'echelonium : fût blanc/cyan + feu cyan au sommet ──
    private static void buoy(MatrixStack m, VertexConsumer vc, int light) {
        box(m, vc, light, -0.30f, 0.00f, -0.30f, 0.30f, 0.30f, 0.30f, 0xE8ECEA);   // base blanche
        box(m, vc, light, -0.26f, 0.30f, -0.26f, 0.26f, 0.52f, 0.26f, 0x27C2D8);   // bande cyan
        box(m, vc, light, -0.22f, 0.52f, -0.22f, 0.22f, 0.72f, 0.22f, 0xE8ECEA);   // étage blanc
        box(m, vc, light, -0.05f, 0.72f, -0.05f, 0.05f, 1.05f, 0.05f, 0x3A4448);   // mât sombre
        box(m, vc, GLOW, -0.11f, 1.05f, -0.11f, 0.11f, 1.24f, 0.11f, 0x6FF7FF);    // le feu cyan (émissif)
    }

    // ── primitive : boîte pleine, 6 faces, ombrage doux par face ──
    private static void box(MatrixStack m, VertexConsumer vc, int light,
                            float x0, float y0, float z0, float x1, float y1, float z1, int rgb) {
        Matrix4f mat = m.peek().getPositionMatrix();
        MatrixStack.Entry entry = m.peek();
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
        // top (1.0) / bottom (0.5) / z faces (0.8) / x faces (0.65)
        quad(vc, mat, entry, light, r, g, b, 1.00f, 0, 1, 0,
                x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0);
        quad(vc, mat, entry, light, r, g, b, 0.50f, 0, -1, 0,
                x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1);
        quad(vc, mat, entry, light, r, g, b, 0.80f, 0, 0, -1,
                x0, y0, z0, x0, y1, z0, x1, y1, z0, x1, y0, z0);
        quad(vc, mat, entry, light, r, g, b, 0.80f, 0, 0, 1,
                x1, y0, z1, x1, y1, z1, x0, y1, z1, x0, y0, z1);
        quad(vc, mat, entry, light, r, g, b, 0.65f, -1, 0, 0,
                x0, y0, z1, x0, y1, z1, x0, y1, z0, x0, y0, z0);
        quad(vc, mat, entry, light, r, g, b, 0.65f, 1, 0, 0,
                x1, y0, z0, x1, y1, z0, x1, y1, z1, x1, y0, z1);
    }

    private static void quad(VertexConsumer vc, Matrix4f mat, MatrixStack.Entry entry, int light,
                             int r, int g, int b, float shade, float nx, float ny, float nz,
                             float ax, float ay, float az, float bx, float by, float bz,
                             float cx, float cy, float cz, float dx, float dy, float dz) {
        int rr = (int) (r * shade), gg = (int) (g * shade), bb = (int) (b * shade);
        vert(vc, mat, entry, light, rr, gg, bb, nx, ny, nz, ax, ay, az);
        vert(vc, mat, entry, light, rr, gg, bb, nx, ny, nz, bx, by, bz);
        vert(vc, mat, entry, light, rr, gg, bb, nx, ny, nz, cx, cy, cz);
        vert(vc, mat, entry, light, rr, gg, bb, nx, ny, nz, dx, dy, dz);
    }

    private static void vert(VertexConsumer vc, Matrix4f mat, MatrixStack.Entry entry, int light,
                             int r, int g, int b, float nx, float ny, float nz,
                             float x, float y, float z) {
        vc.vertex(mat, x, y, z).color(r, g, b, 255).texture(0.5f, 0.5f)
          .overlay(OverlayTexture.DEFAULT_UV).light(light).normal(entry, nx, ny, nz);
    }
}
