package gg.echelon.harbor.client.tooltip;

import com.mojang.blaze3d.systems.RenderSystem;
import gg.echelon.harbor.client.HarborShaders;
import net.minecraft.block.BlockRenderType;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.DiffuseLighting;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;
import org.joml.Matrix4f;

/**
 * VITRINE 3D DU TOOLTIP — rend le vrai bloc/item Harbor à l'intérieur d'un petit
 * cadre, soit en simple rotation, soit dans une VRAIE MINI-SCÈNE animée en
 * boucle (caisse ouverte à la clé, joueur qui grimpe une échelle, collecteur qui
 * se remplit de pluie).
 *
 * <p>Deux voies de rendu 3D, choisies automatiquement pour la robustesse :</p>
 * <ul>
 *   <li>BLOC à modèle plein ({@link BlockRenderType#MODEL}) →
 *       {@link net.minecraft.client.render.block.BlockRenderManager#renderBlockAsEntity}
 *       « comme posé » ;</li>
 *   <li>tout le reste → {@code DrawContext.drawItem} (le vrai modèle 3D de
 *       l'item) enveloppé dans une matrice de spin → fallback universel qui ne
 *       crash jamais.</li>
 * </ul>
 *
 * <p>Les acteurs des scènes (clé, personnage qui grimpe, gouttes, niveau d'eau)
 * sont dessinés en 2D PAR-DESSUS le bloc 3D, pilotés par
 * {@link Util#getMeasuringTimeMs()} : aucune texture/modèle externe requis, donc
 * zéro risque de crash si un asset manque (le bloc retombe alors sur drawItem, et
 * les acteurs 2D s'affichent quand même). L'état GL (matrices, depth, scissor)
 * est poussé/restauré proprement : aucune fuite. Fonctionne aux échelles GUI 2/3.</p>
 */
public final class TooltipPreview3D {

    /** côté du cadre de la vitrine (unités GUI). */
    public static final int SIZE = 54;

    private TooltipPreview3D() {}

    // ── animations par item/bloc ────────────────────────────────────────

    /** répertoire des animations/scènes applicables à la vitrine. */
    public enum Anim {
        SPIN,               // rotation Y douce (défaut universel)
        CHEST,              // couvercle qui « respire » + éclat de fente
        SPIKE,              // pulsation + éclat rouge menaçant
        WEAPON,             // léger balancement (pas de rotation complète)
        ORE,                // rotation + scintillement (glint) sur gemmes/minerais
        SCENE_CRATE_KEY,    // SCÈNE : la clé arrive, clic droit, la caisse s'ouvre
        SCENE_LADDER_CLIMB, // SCÈNE : un joueur grimpe l'échelle (vitesse ∝ tier)
        SCENE_RAIN_FILL     // SCÈNE : la pluie tombe, le niveau d'eau monte/vide
    }

    /** matrice de flip Y réutilisée (le GUI a déjà un flip → winding correct). */
    private static final Matrix4f FLIP = new Matrix4f();

    /**
     * Choisit l'animation d'après l'identifiant de l'item (découplé des
     * registres : simple correspondance de mots-clés sur le chemin harbor).
     * Les SCÈNES priment sur les anims génériques.
     */
    public static Anim animFor(ItemStack stack) {
        Identifier id = Registries.ITEM.getId(stack.getItem());
        String p = id.getPath();
        // ── scènes dédiées ────────────────────────────────────────────
        if (p.contains("crate") || p.contains("supply") || p.contains("cargo")
                || p.contains("cale") || p.contains("soute")) return Anim.SCENE_CRATE_KEY;
        if (p.contains("ladder") || p.contains("echelle")) return Anim.SCENE_LADDER_CLIMB;
        if (p.contains("collector") || p.contains("rain") || p.contains("cistern")
                || p.contains("catcher") || p.contains("citerne")) return Anim.SCENE_RAIN_FILL;
        // ── anims génériques ──────────────────────────────────────────
        if (p.contains("chest") || p.contains("barrel") || p.contains("coffre")) return Anim.CHEST;
        if (p.contains("spike") || p.contains("pointe")) return Anim.SPIKE;
        if (p.contains("pistol") || p.contains("musket") || p.contains("tromblon")
                || p.contains("revolver") || p.contains("smg") || p.contains("carbine")
                || p.contains("espingole") || p.contains("cannon") || p.contains("gun")
                || p.contains("hook") || p.contains("sword") || p.contains("harpoon")
                || p.contains("sabre") || p.contains("cutlass")) return Anim.WEAPON;
        if (p.contains("ore") || p.contains("gem") || p.contains("crystal")
                || p.contains("larimar") || p.contains("rhodonite") || p.contains("malachite")
                || p.contains("amber") || p.contains("sphene") || p.contains("raw_")) return Anim.ORE;
        return Anim.SPIN;
    }

    /** true si l'item mérite une vitrine 3D : tout item du namespace harbor. */
    public static boolean eligible(ItemStack stack) {
        return "harbor".equals(Registries.ITEM.getId(stack.getItem()).getNamespace());
    }

    // ── rendu de la vitrine ─────────────────────────────────────────────

    /**
     * Dessine le cadre de la vitrine puis le modèle/scène animé à l'intérieur.
     *
     * @param x,y   coin haut-gauche de la vitrine (unités GUI)
     * @param stack l'item à présenter
     */
    public static void render(DrawContext ctx, int x, int y, ItemStack stack, Anim anim) {
        long ms = Util.getMeasuringTimeMs();

        // ── cadre : creux sombre + liseré, cohérent avec la DA du tooltip
        HarborShaders.rrect(ctx, x, y, SIZE, SIZE, 6, 0xC00A1017, 0, 0, 0.06f);
        HarborShaders.embossInset(ctx, x, y, SIZE, SIZE, 6);
        HarborShaders.outline(ctx, x, y, SIZE, SIZE, 6, 1.1f, 0x38FFFFFF);

        // halo d'ambiance derrière le modèle selon l'animation
        if (anim == Anim.SPIKE) {
            float pulse = 0.5f + 0.5f * MathHelper.sin(ms / 380f);
            int glow = ((int) (0x30 + 0x40 * pulse) << 24) | 0xE64545;
            HarborShaders.rrect(ctx, x + 10, y + 10, SIZE - 20, SIZE - 20, 10, glow, 4f, 0);
        } else if (anim == Anim.ORE) {
            HarborShaders.rrect(ctx, x + 12, y + 12, SIZE - 24, SIZE - 24, 10, 0x2879E6C8, 3.5f, 0);
        } else if (anim == Anim.SCENE_RAIN_FILL) {
            // ciel de pluie : léger voile froid en haut de la vitrine
            HarborShaders.rrect(ctx, x + 6, y + 6, SIZE - 12, 16, 8, 0x18376C8C, 3f, 0);
        }

        // ── aiguillage : scène dédiée ou modèle générique animé
        switch (anim) {
            case SCENE_CRATE_KEY -> sceneCrateKey(ctx, x, y, stack, ms);
            case SCENE_LADDER_CLIMB -> sceneLadderClimb(ctx, x, y, stack, ms);
            case SCENE_RAIN_FILL -> sceneRainFill(ctx, x, y, stack, ms);
            default -> {
                renderModel(ctx, x, y, stack, anim, ms);
                // surcouches 2D des anims génériques
                if (anim == Anim.ORE) glints(ctx, x, y, ms);
                if (anim == Anim.CHEST) {
                    float pulse = 0.4f + 0.6f * Math.max(0f, MathHelper.sin(ms / 700f));
                    int seam = ((int) (0x80 * pulse) << 24) | 0xCFF5DC;
                    HarborShaders.rrect(ctx, x + 12, y + 20, SIZE - 24, 1.4f, 0.7f, seam);
                }
            }
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    //  SCÈNES DÉDIÉES
    // ═══════════════════════════════════════════════════════════════════

    /**
     * SCÈNE CAISSE + CLÉ : la caisse est posée au sol, une clé entre par la
     * droite, fait un « clic droit » (rebond + éclat) dessus, puis la caisse
     * s'ouvre (le couvercle se soulève et un halo chaud sort de l'ouverture).
     * En boucle.
     *
     * <p>La caisse est le VRAI bloc 3D ; clé, éclat, couvercle et halo sont des
     * pictogrammes 2D dessinés par-dessus.</p>
     */
    private static void sceneCrateKey(DrawContext ctx, int x, int y, ItemStack stack, long ms) {
        float cx = x + SIZE / 2f;
        float ground = y + SIZE - 12f;   // ligne de sol de la vitrine

        // phases de la boucle (2600 ms) : approche → clic → ouverture
        float t = (ms % 2600) / 2600f;
        float approach = MathHelper.clamp(t / 0.42f, 0f, 1f);          // 0..1 la clé entre
        boolean clicking = t >= 0.42f && t < 0.56f;                    // fenêtre du clic
        float open = t < 0.56f ? 0f : MathHelper.clamp((t - 0.56f) / 0.34f, 0f, 1f);
        // petit rebond de la clé au moment du clic
        float clickBounce = clicking ? MathHelper.sin((t - 0.42f) / 0.14f * MathHelper.PI) : 0f;

        // ombre douce au sol
        HarborShaders.rrect(ctx, cx - 15, ground + 4, 30, 5, 3, 0x55000000, 2.5f, 0);

        // ── bloc 3D posé (léger sway pour la vie, pas de spin)
        float sway = MathHelper.sin(ms / 900f) * 6f;
        posedBlock(ctx, x, y, stack, cx, ground - 15f, SIZE * 0.5f, 26f, sway);

        // ── acteurs 2D (dans le cadre)
        clip2D(ctx, x, y);

        // ouverture : gap sombre + halo chaud qui grandit au sommet de la caisse
        if (open > 0f) {
            float lidTop = ground - 26f;                 // haut de la caisse env.
            int gapA = (int) (0xB0 * open) << 24;
            HarborShaders.rrect(ctx, cx - 12, lidTop + 2, 24, 3f + 4f * open, 1.5f, gapA | 0x1A0E06);
            int glowA = (int) (0x66 * open) << 24;
            HarborShaders.rrect(ctx, cx - 11, lidTop - 2, 22, 8, 5, glowA | 0xFFD98A, 3.5f, 0);
            // couvercle qui se soulève et bascule vers l'arrière (rrect qui monte + rétrécit)
            float lift = 10f * open;
            float lw = 26f - 6f * open;
            HarborShaders.rrect(ctx, cx - lw / 2, lidTop - lift, lw, 4f, 1.6f, 0xFF7A5A38);
            HarborShaders.rrect(ctx, cx - lw / 2, lidTop - lift, lw, 1.4f, 0.7f, 0x66FFE8C0);
        }

        // clé : glisse depuis la droite jusqu'au flanc de la caisse
        float keyX = MathHelper.lerp(approach, x + SIZE + 10f, cx + 12f);
        float keyY = ground - 16f - clickBounce * 3f;
        drawKey(ctx, keyX, keyY, clicking);

        // éclat au contact (petit « + » lumineux qui pulse pendant le clic)
        if (clicking) {
            float f = clickBounce;
            int a = (int) (0xEE * f) << 24;
            float sx = cx + 6f, sy = ground - 16f;
            HarborShaders.rrect(ctx, sx - 5, sy - 0.7f, 10, 1.4f, 0.7f, a | 0xFFF3C8);
            HarborShaders.rrect(ctx, sx - 0.7f, sy - 5, 1.4f, 10, 0.7f, a | 0xFFF3C8);
            HarborShaders.rrect(ctx, sx - 6, sy - 6, 12, 12, 6, ((int) (0x40 * f) << 24) | 0xFFE0A0, 3f, 0);
        }

        unclip(ctx);
    }

    /**
     * SCÈNE ÉCHELLE : l'échelle est posée verticalement, des chevrons montent, et
     * un petit personnage stylisé grimpe en boucle du bas vers le haut. La
     * vitesse dépend du tier (fer lent, or moyen, diamant rapide).
     *
     * <p>Le personnage est un pictogramme fait de rectangles arrondis (tête,
     * torse, bras, jambes) dont les membres alternent — « il monte » se lit
     * clairement, et « il monte plus vite » aussi car le cycle est plus court.</p>
     */
    private static void sceneLadderClimb(DrawContext ctx, int x, int y, ItemStack stack, long ms) {
        // vitesse selon le tier lu dans l'id
        String p = Registries.ITEM.getId(stack.getItem()).getPath();
        float climbMs;      // durée d'un aller (bas → haut)
        int tierCol;        // teinte des chevrons (rappel du matériau)
        if (p.contains("diamond")) { climbMs = 1050f; tierCol = 0x5EE6D8; }
        else if (p.contains("gold")) { climbMs = 1550f; tierCol = 0xF2D26A; }
        else { climbMs = 2200f; tierCol = 0xCBD3DA; }   // fer / défaut

        float ladderX = x + SIZE * 0.40f;               // colonne de l'échelle
        float top = y + 8f, bottom = y + SIZE - 8f;
        float span = bottom - top;

        // ── échelle 3D posée verticalement (empilée pour couvrir la hauteur)
        posedBlockStacked(ctx, x, y, stack, ladderX, y + SIZE / 2f, SIZE * 0.5f, 3);

        // ── acteurs 2D
        clip2D(ctx, x, y);

        // chevrons ascendants (indiquent le sens + la vitesse)
        for (int i = 0; i < 3; i++) {
            float cyc = ((ms / (climbMs / 3f)) + i) % 3f;      // 0..3 défilement
            float cyY = bottom - (cyc / 3f) * span;
            float a = 1f - Math.abs(cyc - 1.5f) / 1.5f;        // fondu aux extrémités
            int col = ((int) (0xB0 * a) << 24) | tierCol;
            float ccx = ladderX + 12f;
            HarborShaders.rrect(ctx, ccx - 3.5f, cyY, 3.5f, 1.3f, 0.6f, col);
            HarborShaders.rrect(ctx, ccx, cyY - 2.2f, 3.5f, 1.3f, 0.6f, col);
        }

        // personnage qui grimpe : position verticale en boucle bas → haut
        float t = (ms % (long) climbMs) / climbMs;             // 0..1
        float footY = MathHelper.lerp(t, bottom - 4f, top + 16f);
        float step = MathHelper.sin(t * MathHelper.PI * 8f);   // cadence des membres
        drawClimber(ctx, ladderX, footY, step);

        unclip(ctx);
    }

    /**
     * SCÈNE COLLECTEUR DE PLUIE : le bloc est posé, des gouttes tombent dedans, et
     * le niveau d'eau monte progressivement puis se vide, en boucle.
     *
     * <p>Bloc = vrai modèle 3D ; gouttes, éclaboussures, niveau d'eau et surface
     * ondulante = 2D par-dessus, clippés dans la « bouche » du bloc.</p>
     */
    private static void sceneRainFill(DrawContext ctx, int x, int y, ItemStack stack, long ms) {
        float cx = x + SIZE / 2f;
        float ground = y + SIZE - 12f;

        // ombre + bloc posé (léger sway)
        HarborShaders.rrect(ctx, cx - 15, ground + 4, 30, 5, 3, 0x55000000, 2.5f, 0);
        float sway = MathHelper.sin(ms / 1000f) * 5f;
        posedBlock(ctx, x, y, stack, cx, ground - 14f, SIZE * 0.5f, 24f, sway);

        // géométrie de la « bouche » d'eau (approx. face haute du bloc)
        float mx = cx - 11f, mw = 22f;
        float mouthTop = ground - 26f;      // niveau plein
        float mouthBot = ground - 8f;       // fond
        float maxH = mouthBot - mouthTop;

        // cycle de remplissage (5200 ms) : monte 0→0.85, se vide 0.85→1
        float t = (ms % 5200) / 5200f;
        float fill = t < 0.85f ? (t / 0.85f) : (1f - (t - 0.85f) / 0.15f);
        fill = MathHelper.clamp(fill, 0f, 1f);

        clip2D(ctx, x, y);

        // ── eau : rectangle translucide qui monte, surface plus claire ondulante
        if (fill > 0.02f) {
            float wh = maxH * fill;
            float wy = mouthBot - wh;
            HarborShaders.rrect(ctx, mx, wy, mw, wh, 1.5f, 0xB03A86B0);
            float wob = MathHelper.sin(ms / 260f) * 0.8f;
            HarborShaders.rrect(ctx, mx, wy + wob, mw, 1.4f, 0.7f, 0xCC8FD0E6);
        }

        // ── gouttes de pluie qui tombent dans la bouche (staggered, en boucle)
        int drops = 5;
        for (int i = 0; i < drops; i++) {
            float phase = ((ms / 620f) + i * 0.73f) % 1f;      // 0..1 chute
            float dx = mx + 3f + (mw - 6f) * ((i * 0.37f) % 1f);
            float dyTop = y + 8f;
            float dy = MathHelper.lerp(phase, dyTop, mouthBot - maxH * fill - 1f);
            int a = 0xC0;
            HarborShaders.rrect(ctx, dx, dy, 1.2f, 3.5f, 0.6f, (a << 24) | 0xAEDCF0);
            // éclaboussure quand la goutte touche la surface
            if (phase > 0.92f) {
                int sa = (int) (0x90 * (1f - (phase - 0.92f) / 0.08f)) << 24;
                float sy = mouthBot - maxH * fill;
                HarborShaders.rrect(ctx, dx - 2.5f, sy - 0.7f, 5f, 1.2f, 0.6f, sa | 0xCFF0FA);
            }
        }

        unclip(ctx);
    }

    // ═══════════════════════════════════════════════════════════════════
    //  ACTEURS 2D
    // ═══════════════════════════════════════════════════════════════════

    /** clé stylisée (anneau + tige + pannetons), orientée pointe à gauche. */
    private static void drawKey(DrawContext ctx, float kx, float ky, boolean hot) {
        int gold = 0xFFF2C24A, goldHi = 0xFFFFE59A;
        int glow = hot ? 0x55FFE0A0 : 0x00000000;
        if (hot) HarborShaders.rrect(ctx, kx - 4, ky - 4, 16, 8, 4, glow, 3f, 0);
        // anneau (à droite)
        HarborShaders.rrect(ctx, kx + 6, ky - 3.5f, 7, 7, 3.5f, gold, 0, 1.6f);
        // tige
        HarborShaders.rrect(ctx, kx - 5, ky - 1f, 12, 2f, 1f, gold);
        HarborShaders.rrect(ctx, kx - 5, ky - 1f, 12, 0.8f, 0.4f, goldHi);
        // pannetons (dents, à gauche)
        HarborShaders.rrect(ctx, kx - 5, ky + 1f, 1.6f, 2.6f, 0.6f, gold);
        HarborShaders.rrect(ctx, kx - 2.5f, ky + 1f, 1.6f, 3.4f, 0.6f, gold);
    }

    /**
     * personnage stylisé qui grimpe, vu de dos/profil. {@code step} ∈ [-1,1]
     * cadence l'alternance des membres. {@code footY} = position des pieds.
     */
    private static void drawClimber(DrawContext ctx, float ladderX, float footY, float step) {
        float bx = ladderX + 5.5f;              // axe du corps (à droite de l'échelle)
        int skin = 0xFFE7B98A, body = 0xFF2E4A63, bodyHi = 0xFF3E6288, limb = 0xFF24384C;

        float topY = footY - 17f;               // haut (tête)
        // membres alternés : un bras haut / une jambe basse selon le signe
        float armR = step > 0 ? -4f : -1.5f;    // bras droit tendu vers le haut
        float armL = step > 0 ? -1.5f : -4f;
        float legR = step > 0 ? 3.5f : 1.5f;
        float legL = step > 0 ? 1.5f : 3.5f;

        // jambes (vers le bas, touchant les barreaux à gauche)
        HarborShaders.rrect(ctx, bx - 3.5f, footY - legL, 2f, legL, 0.9f, limb);
        HarborShaders.rrect(ctx, bx - 0.5f, footY - legR, 2f, legR, 0.9f, limb);
        // torse
        HarborShaders.rrect(ctx, bx - 3f, topY + 5f, 6f, 8f, 2f, body);
        HarborShaders.rrect(ctx, bx - 3f, topY + 5f, 6f, 2.4f, 1.1f, bodyHi);
        // bras (vers le haut/l'échelle, à gauche)
        HarborShaders.rrect(ctx, bx - 4.5f, topY + 5f + armR, 2f, 6f, 0.9f, limb);
        HarborShaders.rrect(ctx, bx + 1.5f, topY + 5f + armL, 2f, 6f, 0.9f, limb);
        // tête
        HarborShaders.rrect(ctx, bx - 2.5f, topY, 5f, 5f, 2.2f, skin);
        HarborShaders.rrect(ctx, bx - 2.5f, topY, 5f, 1.6f, 0.8f, 0x40FFFFFF);
    }

    // ═══════════════════════════════════════════════════════════════════
    //  OUTILS 3D / CLIP
    // ═══════════════════════════════════════════════════════════════════

    /** ouvre une passe 3D bornée au cadre (scissor + depth). */
    private static void begin3D(DrawContext ctx, int x, int y) {
        ctx.draw();
        ctx.enableScissor(x + 2, y + 2, x + SIZE - 2, y + SIZE - 2);
        RenderSystem.enableDepthTest();
        DiffuseLighting.enableGuiDepthLighting();
    }

    /** referme la passe 3D et rétablit le dessin 2D à plat. */
    private static void end3D(DrawContext ctx) {
        ctx.draw();
        ctx.disableScissor();
        RenderSystem.disableDepthTest();
        DiffuseLighting.enableGuiDepthLighting();
    }

    /** ouvre un clip 2D borné au cadre (pour les acteurs par-dessus le bloc). */
    private static void clip2D(DrawContext ctx, int x, int y) {
        ctx.draw();
        ctx.enableScissor(x + 2, y + 2, x + SIZE - 2, y + SIZE - 2);
    }

    private static void unclip(DrawContext ctx) {
        ctx.draw();
        ctx.disableScissor();
    }

    /**
     * Rend le vrai bloc 3D « comme posé » à un centre/échelle donnés, incliné
     * {@code tiltX}° et tourné {@code yaw}° autour de Y. Si l'item n'est pas un
     * bloc à modèle plein, fallback sur {@code drawItem} (jamais de crash).
     */
    private static void posedBlock(DrawContext ctx, int x, int y, ItemStack stack,
                                   float centerX, float centerY, float scale, float tiltX, float yaw) {
        MinecraftClient mc = MinecraftClient.getInstance();
        MatrixStack m = ctx.getMatrices();
        BlockState state = blockState(stack);

        begin3D(ctx, x, y);
        m.push();
        if (state != null) {
            m.translate(centerX, centerY, 250.0);
            FLIP.identity().scale(scale, -scale, scale);
            m.multiplyPositionMatrix(FLIP);
            m.multiply(RotationAxis.POSITIVE_X.rotationDegrees(tiltX));
            m.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(yaw));
            m.translate(-0.5, -0.5, -0.5);
            mc.getBlockRenderManager().renderBlockAsEntity(
                    state, m, ctx.getVertexConsumers(), 0xF000F0, OverlayTexture.DEFAULT_UV);
        } else {
            float zoom = scale / 0.62f / 20f * SIZE;
            m.translate(centerX, centerY, 220.0);
            m.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(yaw));
            m.scale(zoom, zoom, zoom);
            m.translate(-8, -8, 0);
            ctx.drawItem(stack, 0, 0);
        }
        m.pop();
        end3D(ctx);
    }

    /**
     * Empile {@code count} exemplaires verticaux du bloc (pour une échelle qui
     * remplit la hauteur du cadre). Léger tilt pour donner du volume.
     */
    private static void posedBlockStacked(DrawContext ctx, int x, int y, ItemStack stack,
                                          float centerX, float centerY, float scale, int count) {
        MinecraftClient mc = MinecraftClient.getInstance();
        MatrixStack m = ctx.getMatrices();
        BlockState state = blockState(stack);

        begin3D(ctx, x, y);
        m.push();
        if (state != null) {
            m.translate(centerX, centerY, 250.0);
            FLIP.identity().scale(scale, -scale, scale);
            m.multiplyPositionMatrix(FLIP);
            m.multiply(RotationAxis.POSITIVE_X.rotationDegrees(12f));
            m.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(-14f));
            m.translate(-0.5, -0.5 - (count - 1) / 2.0, -0.5);
            var imm = ctx.getVertexConsumers();
            for (int i = 0; i < count; i++) {
                mc.getBlockRenderManager().renderBlockAsEntity(
                        state, m, imm, 0xF000F0, OverlayTexture.DEFAULT_UV);
                m.translate(0, 1.0, 0);
            }
        } else {
            float zoom = scale / 0.62f / 20f * SIZE;
            m.translate(centerX, centerY, 220.0);
            m.scale(zoom, zoom, zoom);
            m.translate(-8, -8, 0);
            ctx.drawItem(stack, 0, 0);
        }
        m.pop();
        end3D(ctx);
    }

    /** BlockState par défaut si l'item est un bloc à modèle plein, sinon null. */
    private static BlockState blockState(ItemStack stack) {
        if (stack.getItem() instanceof BlockItem bi) {
            BlockState def = bi.getBlock().getDefaultState();
            if (def.getRenderType() == BlockRenderType.MODEL) return def;
        }
        return null;
    }

    // ═══════════════════════════════════════════════════════════════════
    //  MODÈLE GÉNÉRIQUE (anims SPIN / CHEST / SPIKE / WEAPON / ORE)
    // ═══════════════════════════════════════════════════════════════════

    /** rend le modèle 3D (bloc plein via BRM, sinon drawItem transformé). */
    private static void renderModel(DrawContext ctx, int x, int y, ItemStack stack, Anim anim, long ms) {
        MinecraftClient mc = MinecraftClient.getInstance();
        MatrixStack m = ctx.getMatrices();

        float cx = x + SIZE / 2f, cy = y + SIZE / 2f;
        float spin = spin(anim, ms);
        float swing = anim == Anim.WEAPON ? MathHelper.sin(ms / 520f) * 14f : 0f;
        float bob = anim == Anim.CHEST ? MathHelper.sin(ms / 700f) * 6f : 0f;   // bascule couvercle

        BlockState state = blockState(stack);

        begin3D(ctx, x, y);
        m.push();
        if (state != null) {
            float scale = SIZE * 0.62f;
            m.translate(cx, cy + bob * 0.4f, 250.0);
            FLIP.identity().scale(scale, -scale, scale);
            m.multiplyPositionMatrix(FLIP);
            m.multiply(RotationAxis.POSITIVE_X.rotationDegrees(30f + bob));
            m.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(swing));
            m.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(spin));
            m.translate(-0.5, -0.5, -0.5);
            mc.getBlockRenderManager().renderBlockAsEntity(
                    state, m, ctx.getVertexConsumers(), 0xF000F0, OverlayTexture.DEFAULT_UV);
        } else {
            float zoom = SIZE / 20f;   // ~2.7× la taille inventaire (16 px)
            m.translate(cx, cy + bob * 0.3f, 220.0);
            m.multiply(RotationAxis.POSITIVE_X.rotationDegrees(anim == Anim.WEAPON ? 0f : 8f));
            m.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(swing));
            m.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(spin));
            m.scale(zoom, zoom, zoom);
            m.translate(-8, -8, 0);   // annule le +8 interne de drawItem → centré
            ctx.drawItem(stack, 0, 0);
        }
        m.pop();
        end3D(ctx);
    }

    /** angle de rotation Y (deg) selon l'animation. */
    private static float spin(Anim anim, long ms) {
        return switch (anim) {
            case WEAPON -> 0f;                       // balance, ne tourne pas
            case CHEST -> (ms / 90f) % 360f;         // rotation lente
            case ORE, SPIKE -> (ms / 55f) % 360f;    // un peu plus vif (facettes)
            default -> (ms / 70f) % 360f;            // spin doux universel
        };
    }

    /** scintillements type « glint » : quelques étoiles qui apparaissent/disparaissent. */
    private static void glints(DrawContext ctx, int x, int y, long ms) {
        int[][] spots = {{16, 14}, {38, 22}, {26, 36}, {40, 40}};
        for (int i = 0; i < spots.length; i++) {
            float ph = MathHelper.sin(ms / 350f + i * 1.7f);
            if (ph <= 0.55f) continue;
            float a = (ph - 0.55f) / 0.45f;
            int col = ((int) (0xEE * a) << 24) | 0xE8FFFF;
            int gx = x + spots[i][0], gy = y + spots[i][1];
            ctx.fill(gx - 2, gy, gx + 3, gy + 1, col);   // + horizontal
            ctx.fill(gx, gy - 2, gx + 1, gy + 3, col);   // + vertical
        }
    }
}
