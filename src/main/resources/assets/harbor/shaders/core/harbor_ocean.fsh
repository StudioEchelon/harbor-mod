#version 150

// ── OCÉAN HARBOR — éclairage PAR PIXEL ──────────────────────────────────────
// La normale est recalculée analytiquement à CHAQUE pixel (dérivées exactes de
// la houle Gerstner) → surface parfaitement lisse quel que soit le maillage :
// zéro facette, zéro triangle visible. Diffus + spéculaire soleil + fresnel
// ciel + translucence turquoise dans les crêtes + écume sur les crêtes raides.

in vec4 vColor;
in vec3 vWorld;
in float vDamp;
in float vFade;

uniform vec4 WavePhases;
uniform vec4 SeaAmps;
uniform vec3 CamPos;
uniform float SeaEnergy;
uniform float SkyLight;    // 1 jour → ~0.15 nuit (suit la lumière du monde)
uniform float FogStart;
uniform float FogEnd;
uniform vec4 FogColor;

out vec4 fragColor;

const vec2 D0 = vec2(0.94, 0.34);
const vec2 D1 = vec2(0.80, -0.60);
const vec2 D2 = vec2(0.99, 0.10);
const vec2 D3 = vec2(0.62, 0.79);
const vec4 K = vec4(6.2831853 / 62.0, 6.2831853 / 33.0, 6.2831853 / 18.0, 6.2831853 / 9.5);
const vec3 SUN = normalize(vec3(0.32, 0.82, 0.47));

void main() {
    vec2 p = vWorld.xz;
    vec4 ph = vec4(dot(D0, p), dot(D1, p), dot(D2, p), dot(D3, p)) * K - WavePhases;
    vec4 s = sin(ph);
    vec4 c = cos(ph);

    // gradient exact de la hauteur → normale par pixel (le cœur du rendu lisse)
    vec4 ak = SeaAmps * K;
    vec2 grad = D0 * (ak.x * c.x) + D1 * (ak.y * c.y) + D2 * (ak.z * c.z) + D3 * (ak.w * c.w);
    grad *= vDamp;

    // micro-vaguelettes de surface (uniquement dans la NORMALE, pas la géométrie :
    // ça scintille sans hacher la silhouette). Multiples entiers de WavePhases →
    // continu au wrap 2π.
    float ripple = 0.5 + 0.5 * SeaEnergy;
    grad += 0.055 * ripple * vec2(
        sin(p.x * 1.31 + p.y * 0.77 + WavePhases.z * 2.0),
        sin(p.y * 1.47 - p.x * 0.63 + WavePhases.w * 2.0));
    grad += 0.030 * ripple * vec2(
        sin(p.x * 3.7 - p.y * 2.9 + WavePhases.y * 3.0),
        sin(p.y * 4.1 + p.x * 2.3 + WavePhases.x * 3.0));

    vec3 n = normalize(vec3(-grad.x, 1.0, -grad.y));
    vec3 view = normalize(CamPos - vWorld);
    if (view.y < 0.0) view = -view;   // robuste si la caméra passe sous la nappe

    // position relative dans la houle 0..1 (creux → crête)
    float total = dot(SeaAmps, vec4(1.0)) + 0.0001;
    float crest01 = clamp(0.5 + 0.5 * dot(SeaAmps, s) / total, 0.0, 1.0);

    // eau profonde sombre dans les creux, teinte pleine sur les faces éclairées
    float ndl = max(dot(n, SUN), 0.0);
    vec3 base = vColor.rgb;
    vec3 col = mix(base * 0.34, base, 0.30 + 0.70 * ndl);

    // translucence : le soleil traverse le haut des vagues → cœur turquoise
    col += vec3(0.04, 0.16, 0.15) * pow(crest01, 3.0) * (0.35 + 0.65 * SeaEnergy) * SkyLight;

    // fresnel : reflet du ciel quand on regarde l'eau au ras
    float fres = pow(1.0 - max(dot(n, view), 0.0), 3.0);
    vec3 skyTint = mix(vec3(0.10, 0.13, 0.19), vec3(0.52, 0.66, 0.78), SkyLight);
    col = mix(col, skyTint, fres * 0.55);

    // spéculaire soleil : glint serré + halo doux
    vec3 hv = normalize(SUN + view);
    float ndh = max(dot(n, hv), 0.0);
    float spec = (pow(ndh, 240.0) * 1.1 + pow(ndh, 24.0) * 0.10) * SkyLight;

    // écume : crêtes hautes ET raides (jamais dans les creux), montée avec la mer
    float steepness = length(grad);
    float foam = smoothstep(0.72, 0.96, crest01) * smoothstep(0.10, 0.45, steepness + 0.18 * SeaEnergy);
    foam *= 0.20 + 0.80 * SeaEnergy;
    // dentelle : l'écume est trouée, pas un aplat
    foam *= 0.55 + 0.45 * sin(p.x * 2.9 + p.y * 3.7 + WavePhases.x * 4.0)
                       * sin(p.x * 1.7 - p.y * 2.3 + WavePhases.y * 3.0);
    foam = clamp(foam, 0.0, 1.0);
    col = mix(col, vec3(0.92, 0.96, 1.0) * max(SkyLight, 0.25), foam);
    col += spec;

    // nuit : tout s'éteint sauf un léger reflet
    col *= 0.35 + 0.65 * SkyLight;

    float alpha = clamp(0.60 + 0.28 * fres + 0.30 * foam + spec * 0.4, 0.0, 0.94);
    alpha *= 0.35 + 0.65 * clamp(vDamp * 1.6, 0.0, 1.0);   // fondu au rivage/au bord
    // extinction TOTALE hors du rayon de fondu (l'ancien cull CPU des cellules
    // lointaines — sinon les coins du mesh carré resteraient visibles à 35 %)
    alpha *= clamp(vFade * 8.0, 0.0, 1.0);

    // VUE PAR-DESSOUS : quand la caméra est sous la nappe (poche d'air sous une
    // zone d'eau surélevée, chute du raft…), la surface devient un simple voile
    // bleuté très léger — pas un plafond quadrillé (les jointures du maillage
    // deviennent invisibles avec l'alpha quasi nul).
    float below = clamp((vWorld.y - CamPos.y - 0.4) * 0.8, 0.0, 1.0);
    col = mix(col, vec3(0.30, 0.50, 0.62), below * 0.6);
    alpha *= 1.0 - 0.90 * below;

    // fog vanilla (fondu de distance cohérent avec le monde)
    float dist = length(vWorld - CamPos);
    float fog = smoothstep(FogStart, FogEnd, dist);
    col = mix(col, FogColor.rgb, fog);

    fragColor = vec4(col, alpha * (1.0 - fog * 0.6));
}
