package gg.echelon.harbor.client.fx;

import gg.echelon.harbor.client.NightFx;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;

/**
 * SKYBOX HAUTE MER — ambiance cyan, uniquement dans {@code harbor:hautemer}.
 *
 * On ne remplace PAS le rendu du ciel : le vanilla dessine déjà un dégradé du
 * zénith (couleur {@code getSkyColor}) vers l'horizon (couleur du fog). On se
 * contente de reteinter ces deux couleurs en cyan — zénith cyan profond,
 * horizon cyan clair et lumineux — via deux mixins chirurgicaux
 * ({@code SeaSkyColorMixin}, {@code SeaFogColorMixin}). Le dégradé, lui, reste
 * celui, bien lissé, du moteur.
 *
 * COMBINAISON JOUR/NUIT : on garde la LUMINOSITÉ que le vanilla a calculée
 * (crépuscule/aube/nuit fondus tout seuls), on ne réécrit que la TEINTE. On
 * ajoute par-dessus le grade de nuit Harbor ({@link NightFx}) pour que les
 * nuits noire/d'encre assombrissent le ciel cyan — la nuit reprend la main le
 * soir, le cyan est le ciel de JOUR.
 *
 * TRANSITION AU TP : {@code presence} monte de 0→1 sur ~1 s en entrant (pas de
 * flash de couleur) ; hors dimension elle est remise à 0 (retour vanilla net,
 * puis re-fondu si on revient).
 *
 * Zéro allocation dans le chemin de teinte (scratch float[] réutilisés) ;
 * seul le mixin zénith construit un Vec3d par frame, exactement comme le fait
 * déjà le vanilla à cet endroit.
 */
public final class SeaSky {

    /** Identifiant de la dimension hub (en dur : l'autre agent la crée). */
    public static final RegistryKey<World> HAUTEMER =
            RegistryKey.of(RegistryKeys.WORLD, Identifier.of("harbor", "hautemer"));

    // Chromas cibles, calibrés « plein jour » (0..1). Harmonisés avec la
    // palette Harbor (vert 0x5AE68C) : le cyan tire légèrement vers le vert.
    // Un cran plus cyan que la V1 : zénith plus profond (moins de rouge, plus de
    // bleu), horizon plus saturé (moins de rouge, vert/bleu poussés) — sans
    // virer au fluo, on garde de la profondeur haut→bas.
    private static final float[] ZENITH  = {0.035f, 0.44f, 0.62f};   // cyan profond, haut
    private static final float[] HORIZON = {0.30f,  0.90f, 0.88f};   // cyan clair, lumineux

    // fondu d'entrée dans la dimension
    private static float presence = 0f;
    private static long lastNanos = 0;

    // ── animation « respiration » ──────────────────────────────────────
    // Accumulateur de temps client (borné par dt lissé, comme NightFx) : source
    // stable, jamais System.nanoTime() brut. Une lente pulsation sinusoïdale de
    // l'intensité cyan (amplitude faible) donne l'impression que « ça vit », et
    // un léger déphasage horizon/zénith fait onduler la brume au lieu de pulser
    // en bloc. Wrap à 2π·N pour ne jamais perdre la précision float.
    private static final float BREATH_W   = 0.52f;   // ~12 s de période
    private static final float BREATH_AMP = 0.03f;   // ±3 % : « ça respire », pas « ça clignote »
    private static float phase = 0f;

    // scratch réutilisés (pas de new par frame)
    private static final float[] outSky = new float[3];
    private static final float[] outFog = new float[3];

    private SeaSky() {}

    public static boolean isSeaWorld(World world) {
        return world != null && world.getRegistryKey() == HAUTEMER;
    }

    /** Fondu d'entrée : avance une fois par frame (appelé depuis le mixin ciel). */
    private static void advance(boolean inDim) {
        if (!inDim) { presence = 0f; lastNanos = 0; return; }
        long now = System.nanoTime();
        float dt = lastNanos == 0 ? 0.016f : Math.min(0.1f, (now - lastNanos) / 1e9f);
        lastNanos = now;
        presence += (1f - presence) * Math.min(1f, dt * 0.9f);   // ~1 s
        if (presence > 0.999f) presence = 1f;
        // avance la phase de respiration (bornée pour rester précis longtemps)
        phase += dt;
        if (phase > 12566.37f) phase -= 12566.37f;   // 2000·2π
    }

    /** Facteur de respiration cyan (~±3 %) avec déphasage optionnel. */
    private static float breath(float offset) {
        return 1f + BREATH_AMP * MathHelper.sin(phase * BREATH_W + offset);
    }

    public static float presence() { return presence; }

    /**
     * Multiplicateur d'assombrissement lié au grade de nuit Harbor, borné ≤1
     * (le jour = 1, il n'éclaircit jamais — la luminosité vive vient déjà du
     * vanilla). Fond avec l'intensité crépusculaire de {@link NightFx}.
     */
    private static float nightMul() {
        float target = switch (NightFx.grade()) {
            case NightFx.CLEAR -> 0.92f;   // pleine lune : cyan à peine terni
            case NightFx.DARK  -> 0.42f;
            case NightFx.INK   -> 0.18f;
            default            -> 0.78f;   // nuit normale
        };
        return MathHelper.lerp(NightFx.intensity(), 1f, target);
    }

    /**
     * Teinte la couleur du ZÉNITH. On lit la couleur vanilla (qui porte déjà la
     * luminosité jour/nuit), on en garde la clarté et on la repeint cyan.
     * @return scratch float[3] — à consommer immédiatement.
     */
    public static float[] tintSky(double vr, double vg, double vb) {
        advance(true);
        float b = brightness(vr, vg, vb) * nightMul() * breath(0f);
        float p = presence;
        outSky[0] = MathHelper.lerp(p, (float) vr, ZENITH[0] * b);
        outSky[1] = MathHelper.lerp(p, (float) vg, ZENITH[1] * b);
        outSky[2] = MathHelper.lerp(p, (float) vb, ZENITH[2] * b);
        return outSky;
    }

    /**
     * Teinte la couleur de l'HORIZON/fog (léger voile cyan à l'horizon pour la
     * profondeur). Même principe : on garde la clarté vanilla, on repeint.
     * @return scratch float[3] — à consommer immédiatement.
     */
    public static float[] tintFog(float vr, float vg, float vb) {
        // déphasage 1.2 rad : l'horizon ondule sans pulser en bloc avec le zénith
        float b = brightness(vr, vg, vb) * nightMul() * breath(1.2f);
        float p = presence;   // lu, pas avancé (le mixin ciel avance)
        outFog[0] = MathHelper.lerp(p, vr, HORIZON[0] * b);
        outFog[1] = MathHelper.lerp(p, vg, HORIZON[1] * b);
        outFog[2] = MathHelper.lerp(p, vb, HORIZON[2] * b);
        return outFog;
    }

    /** Clarté « vanilla » 0..~1 : la composante la plus forte suffit (le bleu
     *  vanilla vaut ~1 le jour, ~0.15 la nuit). Sert à préserver le fondu
     *  jour/nuit calculé par le moteur. */
    private static float brightness(double r, double g, double b) {
        double m = Math.max(r, Math.max(g, b));
        return (float) MathHelper.clamp(m, 0.04, 1.0);
    }
}
