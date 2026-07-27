package gg.echelon.harbor.game;

import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;

/**
 * Houle PARTAGÉE client/serveur : basée sur l'heure du monde (déterministe des
 * deux côtés, zéro sync). Le rendu client (shader GPU) ET les entités serveur
 * (raft, débris) lisent la même mer — le raft monte/descend/penche réellement
 * avec les vagues que tu vois.
 *
 * MODÈLE : somme de 4 vagues de GERSTNER (le modèle des vraies vagues océaniques)
 * avec la VRAIE relation de dispersion ω = √(g·k) : les grandes houles avancent
 * plus vite que les petites, exactement comme en mer. Les crêtes se resserrent,
 * les creux s'étalent, et tout roule dans une direction dominante.
 *
 * ⚠ Les constantes DIR/LEN/AMP/STEEP ci-dessous sont DUPLIQUÉES dans les
 * shaders (assets/harbor/shaders/core/ocean.vsh + .fsh). Toute modif ici doit
 * être répliquée là-bas, sinon le raft ne collera plus à l'eau visible.
 */
public final class Waves {

    private Waves() {}

    /** Longueur d'un cycle météo complet, en ticks. 48000 = 2 jours MC (~40 min
     *  réelles) : le temps « respire » sur une longue période, sans se caler sur
     *  le cycle jour/nuit (24000) donc chaque cycle tombe sur des nuits variées. */
    public static final long WEATHER_CYCLE_TICKS = 48000L;

    /** Phase 0..1 du cycle météo global. DÉTERMINISTE, dérivée du temps-monde
     *  (world.getTime = âge du monde, monotone) : identique client/serveur (zéro
     *  sync) ET continue automatiquement au redémarrage (getTime est persisté). */
    public static float weatherPhase(World world) {
        return (float) ((world.getTime() % WEATHER_CYCLE_TICKS) / (double) WEATHER_CYCLE_TICKS);
    }

    /** « Humeur » lissée de la mer 0..1 sur le cycle : grand beau (0) → ça se
     *  lève → gros temps (1) → ça se calme, EN BOUCLE, sans palier brutal.
     *  Le hub Haute Mer est forcé calme et stable. */
    public static float weatherMood(World world) {
        // hub de spawn : jour fixe + mer d'huile permanente (voir Nights/Weather)
        if (world.getRegistryKey().getValue().getPath().equals("hautemer")) return 0.12f;
        double p = weatherPhase(world) * Math.PI * 2.0;
        double m = 0.5 - 0.5 * Math.cos(p);          // une montée/descente douce par cycle
        m += 0.12 * Math.sin(p * 2.0 + 1.3);         // asymétrie : certains pics plus musclés
        return MathHelper.clamp((float) m, 0f, 1f);
    }

    /** énergie de la mer 0..1 : socle piloté par l'humeur lissée du cycle +
     *  renfort pluie/orage (que le serveur déclenche EN COHÉRENCE avec l'humeur,
     *  cf. Weather). Mer qui grossit quand le temps se dégrade, se calme quand
     *  ça s'éclaircit — le tout progressif. */
    public static float energy(World world) {
        float mood = weatherMood(world);
        float rain = world.getRainGradient(1f);
        float thunder = world.getThunderGradient(1f);
        return MathHelper.clamp(0.10f + 0.55f * mood + 0.28f * rain + 0.32f * thunder, 0f, 1f);
    }

    // ── LES 4 VAGUES DE GERSTNER (⚠ dupliquées dans ocean.vsh/.fsh) ─────────
    // Directions quasi alignées (houle dominante vers ~+x) avec un léger éventail,
    // longueurs d'onde étagées 62→9,5 blocs : grande houle porteuse + houles
    // secondaires + clapot. Amplitudes relatives (multipliées par ampScale(e)).
    public static final int N = 4;
    private static final double[] DIRX = {0.94, 0.80, 0.99, 0.62};
    private static final double[] DIRZ = {0.34, -0.60, 0.10, 0.79};
    private static final double[] LEN  = {62.0, 33.0, 18.0, 9.5};   // longueur d'onde (blocs)
    private static final double[] AMP  = {1.00, 0.45, 0.20, 0.09};  // amplitude relative
    private static final double G = 9.81, TIME_SCALE = 0.85;        // dispersion réelle, légèrement ralentie

    /** nombre d'onde k = 2π/λ. */
    public static double waveK(int i) { return Math.PI * 2.0 / LEN[i]; }

    /** pulsation ω = √(g·k) × échelle : les grandes vagues vont plus vite (réel). */
    public static double waveOmega(int i) { return Math.sqrt(G * waveK(i)) * TIME_SCALE; }

    public static double dirX(int i) { return DIRX[i]; }
    public static double dirZ(int i) { return DIRZ[i]; }
    public static double ampRel(int i) { return AMP[i]; }

    /** échelle d'amplitude pilotée par l'énergie : mer calme ~0,3 bloc de houle,
     *  tempête → houle dominante ~1,25 bloc, cumul crête ~2,2 → avec le lift,
     *  des montagnes d'eau de ~3 blocs et des creux profonds. */
    public static float ampScale(float energy) {
        return 0.16f + 1.10f * energy;
    }

    /** somme des amplitudes × échelle = « lift » qui garantit une hauteur ≥ 0
     *  (la nappe visuelle reste AU-DESSUS de l'eau vanilla, jamais dessous). */
    public static float lift(float energy) {
        double s = 0;
        for (int i = 0; i < N; i++) s += AMP[i];
        return (float) s * ampScale(energy);
    }

    /** temps-mer en secondes (20 ticks = 1 s). */
    public static double seaTime(World world) { return world.getTime() * 0.05; }

    /** hauteur de houle signée autour du niveau moyen (somme des sinus). */
    public static float swell(double x, double z, double t, float energy) {
        double s = ampScale(energy), h = 0;
        for (int i = 0; i < N; i++) {
            double p = waveK(i) * (DIRX[i] * x + DIRZ[i] * z) - waveOmega(i) * t;
            h += AMP[i] * s * Math.sin(p);
        }
        return (float) h;
    }

    // ── RELIEF MARIN SPECTACULAIRE (⚠ dupliqué dans ocean.vsh) ──────────────
    // « Biomes » de mer par la HAUTEUR : le niveau de l'océan varie de ±25
    // blocs (dénivelé total ~50) selon la zone, de façon STATIQUE. Le
    // TERRACING transforme le relief lisse en ÉTAGES : de grandes plaines
    // d'eau à différents niveaux, reliées par des PENTES RAIDES — des chutes
    // d'eau océaniques. Près des îles, le damp rivage ramène l'eau au
    // niveau vanilla : les côtes restent normales.
    public static final float HILLS_MAX = 12f;

    /** Relief ≥ 0 : la mer est PLATE au niveau normal presque partout (~2/3 de
     *  l'océan), et PARFOIS une zone se SOULÈVE — pente d'eau qui grimpe vers
     *  un plateau (jusqu'à +28 blocs, avec un étage intermédiaire). Pas de
     *  bosses partout : de grandes plaines, ponctuées de hauts-plateaux. */
    public static float hills(double x, double z) {
        // continent marin très large et lisse : -1..1
        double n = 0.55 * Math.sin(x * 0.0042 + z * 0.0018 + 0.8)
                 + 0.30 * Math.sin(x * 0.0014 - z * 0.0052 + 2.4)
                 + 0.15 * Math.sin(x * 0.0068 + z * 0.0056 + 4.1);
        // seuil : en-dessous de 0.30 → PLAT (0). Au-dessus → montée douce 0..1.
        double m = Math.max(0.0, n - 0.30) / 0.70;
        double e2 = m * m * (3.0 - 2.0 * m);
        // terracing léger sur la montée : un étage intermédiaire, puis le sommet
        double t = e2 * 2.0;
        double stepped = t + 0.60 * Math.sin(t * Math.PI * 2.0) / (Math.PI * 2.0);
        return (float) (stepped / 2.0 * HILLS_MAX);
    }

    /** hauteur de houle à la position (≥ 0, même valeur que la nappe visuelle GPU).
     *  C'est CE que lisent le raft, les débris, la caméra… */
    public static float height(World world, double x, double z) {
        float e = energy(world);
        float h = swell(x, z, seaTime(world), e) + lift(e);
        if (hasHills(world)) {
            h += hills(x, z);
        }
        return h;
    }

    /** Le relief marin est DÉSACTIVÉ au hub (la Haute Mer reste une plaine
     *  calme) et sur les mondes-radeau privés : le pont du joueur est posé
     *  quelques blocs au-dessus de l'eau, alors qu'un plateau grimpe jusqu'à
     *  {@link #HILLS_MAX} — la nappe recouvrirait le raft. Source unique de
     *  vérité : le rendu GPU (HillsMul) lit cette même méthode. */
    public static boolean hasHills(World world) {
        String dim = world.getRegistryKey().getValue().getPath();
        return !dim.equals("hautemer") && !dim.startsWith("raft/");
    }
}
