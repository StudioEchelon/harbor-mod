import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.Random;

/**
 * GÉNÉRATEUR JETABLE de textures pour le pack « morts-vivants marins » Harbor.
 * Dossier scratch_texgen_undead/ — supprimé une fois les PNG produits.
 *
 *  - 6 mobs bipèdes : layout skin vanilla 64×64 (tête / torse / bras / jambes).
 *  - 3 mini-boss    : layout UV custom (miroir exact des modèles Java).
 *  - 5 items 16×16.
 *
 * Palette commune : os blafards, chairs verdâtres, teal de noyé, or terni.
 */
public final class UndeadTexGen {

    // ── palette ────────────────────────────────────────────────────────
    static final int BONE      = 0xFFE6E2D2;
    static final int BONE_DARK = 0xFFB4AE99;
    static final int BONE_DEEP = 0xFF837C68;
    static final int FLESH     = 0xFF4F7A46;
    static final int FLESH_DK  = 0xFF35552F;
    static final int FLESH_LT  = 0xFF6E9A5C;
    static final int DROWN     = 0xFF3E7A70;
    static final int DROWN_DK  = 0xFF27524B;
    static final int GOLD      = 0xFFC9A227;
    static final int GOLD_DK   = 0xFF8A6E15;
    static final int GOLD_LT   = 0xFFECD068;
    static final int SOUL      = 0xFF7FE0E8;
    static final int SOUL_DK   = 0xFF2E6E78;
    static final int NAVY      = 0xFF23304A;
    static final int NAVY_LT   = 0xFF3A4C70;
    static final int RUST      = 0xFF7A3A2A;
    static final int SOOT      = 0xFF3A3A3C;
    static final int SOOT_LT   = 0xFF57575C;
    static final int STEEL     = 0xFFB9C0C6;
    static final int STEEL_DK  = 0xFF7C858C;
    static final int LEATHER   = 0xFF54381F;
    static final int ROBE      = 0xFF2B2540;
    static final int ROBE_LT   = 0xFF443A63;
    static final int CORAL     = 0xFFC4544F;
    static final int ICE       = 0xFF9FD8EE;
    static final int ICE_DK    = 0xFF5E93B4;
    static final int PURPLE    = 0xFF7A44B0;

    static Random rnd;
    static File outEntity, outItem;

    public static void main(String[] args) throws Exception {
        outEntity = new File(args[0]);
        outItem = new File(args[1]);
        outEntity.mkdirs();
        outItem.mkdirs();

        biped("corsair_drowned",    DROWN,        DROWN_DK,     NAVY,    NAVY_LT, RUST,      true,  0xFFFFE082, false);
        biped("crew_skeleton",      BONE,         BONE_DARK,    NAVY,    NAVY_LT, BONE_DEEP, false, 0xFF2A2A2A, true);
        biped("cannoneer_skeleton", BONE,         BONE_DEEP,    SOOT,    SOOT_LT, RUST,      false, 0xFFFF7A2A, true);
        biped("reef_witch",         0xFF6E8C6A,   0xFF4A6647,   ROBE,    ROBE_LT, CORAL,     true,  0xFFB84AE0, false);
        biped("ice_walker",         0xFF7FA8B8,   0xFF4F7488,   ICE_DK,  ICE,     ICE,       true,  0xFFCFF4FF, false);
        biped("allied_skeleton",    BONE,         BONE_DARK,    SOUL_DK, SOUL,    SOUL,      false, 0xFF7FE0E8, true);

        skeletonKing();
        zombieKing();
        drownedAdmiral();

        itemLantern();
        itemCrownGold();
        itemCrownZombie();
        itemTricorne();
        itemRitualBone();

        System.out.println("textures generees");
    }

    // ════════════════════════════════════════════════════════════════
    //  BIPÈDES — layout skin vanilla 64×64
    // ════════════════════════════════════════════════════════════════

    /**
     * @param skin     teinte de peau/os          @param skinDk  ombre de peau
     * @param cloth    vêtement du torse          @param clothLt liseré du vêtement
     * @param accent   ceinture / bandeau         @param hatLayer couvre-chef sur la couche « hat »
     * @param eye      couleur des orbites        @param ribs    côtes gravées (squelettes)
     */
    static void biped(String name, int skin, int skinDk, int cloth, int clothLt,
                      int accent, boolean hatLayer, int eye, boolean ribs) throws Exception {
        rnd = new Random(name.hashCode());
        BufferedImage img = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);

        // tête (cube uv 0,0 → empreinte x0-32 y0-16), face avant en (8,8)
        panel(img, 0, 0, 32, 16, skin, skinDk, 0.16f);
        face(img, 8, 8, eye, skinDk);

        // couche « hat » (uv 32,0 → x32-64 y0-16), transparente si pas de couvre-chef
        if (hatLayer) {
            panel(img, 32, 0, 32, 16, accent, mul(accent, 0.7f), 0.2f);
            clear(img, 40, 12, 8, 4);   // creux devant les yeux
        }

        // torse (uv 16,16 → x16-40 y16-32)
        panel(img, 16, 16, 24, 16, cloth, mul(cloth, 0.72f), 0.18f);
        hline(img, 16, 28, 24, accent);
        hline(img, 16, 29, 24, mul(accent, 0.65f));
        if (ribs) {
            for (int r = 0; r < 4; r++) {
                hline(img, 20, 21 + r * 2, 8, mul(skin, 0.62f));
                hline(img, 32, 21 + r * 2, 8, mul(skin, 0.62f));
            }
        } else {
            vline(img, 24, 20, 8, clothLt);
            vline(img, 27, 20, 8, clothLt);
        }

        // bras droit (uv 40,16) / bras gauche (uv 32,48)
        panel(img, 40, 16, 16, 16, skin, skinDk, 0.16f);
        hline(img, 40, 16, 16, clothLt);
        hline(img, 40, 17, 16, mul(clothLt, 0.8f));
        panel(img, 32, 48, 16, 16, skin, skinDk, 0.16f);
        hline(img, 32, 48, 16, clothLt);
        hline(img, 32, 49, 16, mul(clothLt, 0.8f));

        // jambe droite (uv 0,16) / jambe gauche (uv 16,48)
        panel(img, 0, 16, 16, 16, mul(cloth, 0.85f), mul(cloth, 0.6f), 0.16f);
        hline(img, 0, 29, 16, mul(accent, 0.8f));
        hline(img, 0, 30, 16, mul(accent, 0.55f));
        panel(img, 16, 48, 16, 16, mul(cloth, 0.85f), mul(cloth, 0.6f), 0.16f);
        hline(img, 16, 61, 16, mul(accent, 0.8f));
        hline(img, 16, 62, 16, mul(accent, 0.55f));

        write(img, new File(outEntity, name + ".png"));
    }

    // ════════════════════════════════════════════════════════════════
    //  MINI-BOSS — layouts UV custom
    // ════════════════════════════════════════════════════════════════

    /** ROI SQUELETTE : os + or + cape pourpre + lame d'acier. */
    static void skeletonKing() throws Exception {
        rnd = new Random(1001);
        BufferedImage img = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        panel(img, 0, 0, 32, 16, BONE, BONE_DARK, 0.18f);             // head 8,8,8 uv(0,0)
        face(img, 8, 8, 0xFFFF5A2A, BONE_DEEP);                       // orbites braise
        panel(img, 32, 0, 32, 20, BONE, BONE_DEEP, 0.22f);            // body 10,14,6 uv(32,0)
        for (int r = 0; r < 5; r++) hline(img, 36, 8 + r * 2, 22, BONE_DEEP);
        panel(img, 0, 16, 16, 18, BONE, BONE_DARK, 0.18f);            // arm_r 4,14,4 uv(0,16)
        panel(img, 16, 16, 16, 18, BONE, BONE_DARK, 0.18f);           // arm_l 4,14,4 uv(16,16)
        panel(img, 32, 20, 16, 18, BONE, BONE_DARK, 0.18f);           // leg_r 4,14,4 uv(32,20)
        panel(img, 48, 20, 16, 18, BONE, BONE_DARK, 0.18f);           // leg_l 4,14,4 uv(48,20)
        panel(img, 0, 34, 22, 17, 0xFF5A1E44, 0xFF3A1130, 0.20f);     // cape 10,16,1 uv(0,34)
        hline(img, 0, 34, 22, GOLD_DK);
        panel(img, 22, 34, 8, 18, STEEL, STEEL_DK, 0.20f);            // blade 2,16,2 uv(22,34)
        panel(img, 32, 38, 20, 4, GOLD, GOLD_DK, 0.18f);              // guard 8,2,2 uv(32,38)
        panel(img, 52, 38, 8, 7, LEATHER, mul(LEATHER, 0.7f), 0.2f);  // grip  2,5,2 uv(52,38)
        panel(img, 0, 52, 24, 4, GOLD, GOLD_DK, 0.22f);               // crown_seg 10,2,2 uv(0,52)
        panel(img, 24, 52, 8, 6, GOLD_LT, GOLD, 0.22f);               // crown_spike 2,4,2 uv(24,52)
        write(img, new File(outEntity, "skeleton_king.png"));
    }

    /** ROI ZOMBIE : masse de chair verdâtre, couronne d'or bosselée. */
    static void zombieKing() throws Exception {
        rnd = new Random(1002);
        BufferedImage img = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        panel(img, 0, 0, 40, 20, FLESH, FLESH_DK, 0.20f);             // head 10,10,10 uv(0,0)
        face(img, 10, 10, 0xFFE8F06A, FLESH_DK);
        panel(img, 40, 0, 24, 22, FLESH, FLESH_DK, 0.18f);            // arm_r 6,16,6 uv(40,0)
        panel(img, 40, 22, 24, 22, FLESH, FLESH_DK, 0.18f);           // arm_l 6,16,6 uv(40,22)
        panel(img, 0, 20, 40, 22, FLESH, FLESH_DK, 0.22f);            // body 12,14,8 uv(0,20)
        for (int r = 0; r < 4; r++) hline(img, 8, 26 + r * 3, 20, FLESH_LT);
        hline(img, 0, 38, 40, LEATHER);
        panel(img, 0, 42, 24, 14, 0xFF3A3020, 0xFF241D12, 0.18f);     // leg_r 6,8,6 uv(0,42)
        panel(img, 24, 46, 24, 14, 0xFF3A3020, 0xFF241D12, 0.18f);    // leg_l 6,8,6 uv(24,46)
        panel(img, 24, 42, 28, 4, GOLD_DK, mul(GOLD_DK, 0.7f), 0.25f);// crown 12,2,2 uv(24,42)
        write(img, new File(outEntity, "zombie_king.png"));
    }

    /** AMIRAL NOYÉ : chair teal gorgée d'eau, bicorne marine, trident. */
    static void drownedAdmiral() throws Exception {
        rnd = new Random(1003);
        BufferedImage img = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        panel(img, 0, 0, 32, 16, DROWN, DROWN_DK, 0.18f);             // head 8,8,8 uv(0,0)
        face(img, 8, 8, 0xFFFFE082, DROWN_DK);
        panel(img, 0, 16, 48, 13, NAVY, mul(NAVY, 0.7f), 0.16f);      // hat_brim 12,1,12 uv(0,16)
        hline(img, 0, 16, 48, GOLD_DK);
        panel(img, 0, 29, 28, 11, NAVY, mul(NAVY, 0.7f), 0.16f);      // hat_crown 7,4,7 uv(0,29)
        panel(img, 32, 0, 24, 16, NAVY_LT, NAVY, 0.18f);              // body 8,12,4 uv(32,0)
        vline(img, 43, 4, 12, GOLD);
        panel(img, 28, 29, 16, 16, DROWN, DROWN_DK, 0.16f);           // arm_r 4,12,4 uv(28,29)
        hline(img, 28, 29, 16, NAVY_LT);
        panel(img, 44, 29, 16, 16, DROWN, DROWN_DK, 0.16f);           // arm_l 4,12,4 uv(44,29)
        hline(img, 44, 29, 16, NAVY_LT);
        panel(img, 0, 40, 16, 16, NAVY, mul(NAVY, 0.72f), 0.16f);     // leg_r 4,12,4 uv(0,40)
        panel(img, 16, 40, 16, 16, NAVY, mul(NAVY, 0.72f), 0.16f);    // leg_l 4,12,4 uv(16,40)
        panel(img, 56, 0, 4, 19, STEEL_DK, mul(STEEL_DK, 0.7f), 0.2f);// shaft 1,18,1 uv(56,0)
        panel(img, 48, 19, 12, 2, STEEL, STEEL_DK, 0.2f);             // head  5,1,1 uv(48,19)
        panel(img, 48, 21, 4, 5, STEEL, STEEL_DK, 0.2f);              // prong 1,4,1 uv(48,21)
        write(img, new File(outEntity, "drowned_admiral.png"));
    }

    // ════════════════════════════════════════════════════════════════
    //  ITEMS 16×16
    // ════════════════════════════════════════════════════════════════

    static void itemLantern() throws Exception {
        rnd = new Random(2001);
        BufferedImage img = blank(16);
        rect(img, 6, 1, 4, 1, SOOT);
        rect(img, 7, 2, 2, 1, SOOT_LT);
        rect(img, 4, 3, 8, 2, SOOT);
        rect(img, 4, 5, 1, 7, SOOT_LT);
        rect(img, 11, 5, 1, 7, SOOT_LT);
        rect(img, 5, 5, 6, 7, mul(SOUL_DK, 0.55f));
        rect(img, 6, 7, 4, 4, SOUL);
        rect(img, 7, 6, 2, 6, 0xFFCFF9FC);
        px(img, 6, 6, SOUL); px(img, 9, 6, SOUL);
        rect(img, 4, 12, 8, 2, SOOT);
        rect(img, 5, 14, 6, 1, SOOT_LT);
        write(img, new File(outItem, "necromancer_lantern.png"));
    }

    static void itemCrownGold() throws Exception {
        rnd = new Random(2002);
        BufferedImage img = blank(16);
        crown(img, GOLD, GOLD_LT, GOLD_DK, 0xFFE04A4A);
        write(img, new File(outItem, "skeleton_king_crown.png"));
    }

    static void itemCrownZombie() throws Exception {
        rnd = new Random(2003);
        BufferedImage img = blank(16);
        crown(img, GOLD_DK, GOLD, mul(GOLD_DK, 0.6f), FLESH_LT);
        px(img, 3, 5, FLESH); px(img, 12, 6, FLESH); px(img, 8, 4, FLESH_LT);
        write(img, new File(outItem, "zombie_king_crown.png"));
    }

    static void itemTricorne() throws Exception {
        rnd = new Random(2004);
        BufferedImage img = blank(16);
        rect(img, 4, 4, 8, 4, NAVY);
        rect(img, 5, 3, 6, 1, NAVY_LT);
        rect(img, 1, 8, 14, 3, NAVY);
        rect(img, 1, 8, 14, 1, GOLD_DK);
        rect(img, 2, 11, 12, 1, mul(NAVY, 0.7f));
        rect(img, 6, 5, 4, 2, GOLD);
        px(img, 7, 6, GOLD_LT); px(img, 8, 6, GOLD_LT);
        px(img, 0, 9, NAVY); px(img, 15, 9, NAVY);
        write(img, new File(outItem, "admiral_tricorne.png"));
    }

    static void itemRitualBone() throws Exception {
        rnd = new Random(2005);
        BufferedImage img = blank(16);
        for (int i = 0; i < 10; i++) { px(img, 3 + i, 11 - i, BONE); px(img, 4 + i, 11 - i, BONE_DARK); }
        rect(img, 2, 10, 3, 3, BONE);
        rect(img, 11, 3, 3, 3, BONE);
        px(img, 2, 12, BONE_DEEP); px(img, 13, 3, BONE_DEEP);
        px(img, 6, 9, PURPLE); px(img, 8, 7, PURPLE); px(img, 10, 5, PURPLE);
        px(img, 7, 7, 0xFFC79BFF); px(img, 9, 5, 0xFFC79BFF);
        write(img, new File(outItem, "ritual_bone.png"));
    }

    static void crown(BufferedImage img, int base, int lt, int dk, int gem) {
        rect(img, 2, 8, 12, 4, base);
        rect(img, 2, 8, 12, 1, lt);
        rect(img, 2, 11, 12, 1, dk);
        for (int i = 0; i < 4; i++) {
            int x = 2 + i * 3;
            rect(img, x, 5, 2, 3, base);
            px(img, x, 4, lt);
            px(img, x + 1, 4, lt);
        }
        rect(img, 7, 9, 2, 2, gem);
        px(img, 7, 9, 0xFFFFFFFF);
    }

    // ── helpers de dessin ──────────────────────────────────────────────

    static BufferedImage blank(int n) { return new BufferedImage(n, n, BufferedImage.TYPE_INT_ARGB); }

    /** aplat + grain + bords assombris : donne du volume aux cubes. */
    static void panel(BufferedImage img, int x, int y, int w, int h, int base, int dark, float grain) {
        for (int j = 0; j < h; j++) {
            for (int i = 0; i < w; i++) {
                float n = 1f - grain * rnd.nextFloat();
                boolean edge = i == 0 || j == 0 || i == w - 1 || j == h - 1;
                safe(img, x + i, y + j, mul(edge ? dark : base, n));
            }
        }
    }

    /** visage : orbites creuses + mâchoire (repère = coin haut-gauche de la face avant). */
    static void face(BufferedImage img, int x, int y, int eye, int dark) {
        rect(img, x + 1, y + 2, 2, 2, dark);
        rect(img, x + 5, y + 2, 2, 2, dark);
        px(img, x + 1, y + 2, eye); px(img, x + 2, y + 3, eye);
        px(img, x + 5, y + 2, eye); px(img, x + 6, y + 3, eye);
        for (int i = 0; i < 6; i++) if (i % 2 == 0) px(img, x + 1 + i, y + 6, dark);
        px(img, x + 3, y + 4, dark); px(img, x + 4, y + 4, dark);
    }

    static void rect(BufferedImage img, int x, int y, int w, int h, int c) {
        for (int j = 0; j < h; j++) for (int i = 0; i < w; i++) safe(img, x + i, y + j, c);
    }
    static void hline(BufferedImage img, int x, int y, int w, int c) { rect(img, x, y, w, 1, c); }
    static void vline(BufferedImage img, int x, int y, int h, int c) { rect(img, x, y, 1, h, c); }
    static void px(BufferedImage img, int x, int y, int c) { safe(img, x, y, c); }
    static void clear(BufferedImage img, int x, int y, int w, int h) { rect(img, x, y, w, h, 0x00000000); }

    static void safe(BufferedImage img, int x, int y, int c) {
        if (x >= 0 && y >= 0 && x < img.getWidth() && y < img.getHeight()) img.setRGB(x, y, c);
    }

    static int mul(int argb, float f) {
        int a = (argb >>> 24) & 0xFF;
        int r = Math.min(255, (int) (((argb >> 16) & 0xFF) * f));
        int g = Math.min(255, (int) (((argb >> 8) & 0xFF) * f));
        int b = Math.min(255, (int) ((argb & 0xFF) * f));
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    static void write(BufferedImage img, File f) throws Exception {
        ImageIO.write(img, "PNG", f);
        System.out.println("  -> " + f.getName());
    }
}
