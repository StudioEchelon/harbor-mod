#version 150

// ── OCÉAN HARBOR — déplacement Gerstner sur GPU ─────────────────────────────
// Le mesh CPU est une nappe PLATE au niveau de l'eau ; ce shader la déforme en
// vraie houle océanique (4 vagues de Gerstner, dispersion réelle). Les
// constantes DIR/K/STEEP sont dupliquées depuis game/Waves.java — garder en
// phase, sinon le raft ne colle plus à l'eau visible.

in vec3 Position;   // coordonnées MONDE (x, yEau, z) — pas relatives caméra
in vec4 Color;      // rgb = teinte d'eau (biome×région×lumière), a = damp rivage/fade

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform mat4 HarborMat;     // matrice du stack monde→caméra (translation -cam incluse)
uniform vec4 WavePhases;    // ω·t mod 2π par vague (précision double côté CPU)
uniform vec4 SeaAmps;       // amplitude de chaque vague (déjà × énergie)
uniform float SeaLift;      // décalage ≥0 (la nappe reste au-dessus de l'eau vanilla)
uniform vec4 RaftFlat;      // x,z = centre du raft, z(=w3) rayon, w = hauteur cible (0 rayon = off)
uniform float HillsMul;     // 1 = relief marin actif, 0 = plaine (hub Haute Mer)
uniform vec3 CamPos;        // caméra (monde) — fondu de distance calculé ICI
uniform float FadeR;        // rayon du fondu (ex-maxR côté CPU)

out vec4 vColor;
out vec3 vWorld;
out float vDamp;
out float vFade;   // fondu radial de distance (0 = hors rayon → invisible)

const vec2 D0 = vec2(0.94, 0.34);
const vec2 D1 = vec2(0.80, -0.60);
const vec2 D2 = vec2(0.99, 0.10);
const vec2 D3 = vec2(0.62, 0.79);
const vec4 K = vec4(6.2831853 / 62.0, 6.2831853 / 33.0, 6.2831853 / 18.0, 6.2831853 / 9.5);
const vec4 STEEP = vec4(0.42, 0.38, 0.30, 0.22);   // pincement Gerstner des crêtes

void main() {
    vec2 p = Position.xz;
    vec4 ph = vec4(dot(D0, p), dot(D1, p), dot(D2, p), dot(D3, p)) * K - WavePhases;
    vec4 s = sin(ph);
    vec4 c = cos(ph);

    // fondu de distance : était bakée dans l'alpha CPU à chaque frame — le
    // calcul vit désormais ici, ce qui permet un mesh 100 % statique (VBO)
    float fade = clamp(1.15 - distance(p, CamPos.xz) / FadeR, 0.0, 1.0);
    float damp = Color.a * fade;
    // relief marin : PLAT presque partout, montées occasionnelles vers des
    // hauts-plateaux (0..+12 blocs) — dupliqué depuis Waves.hills()/HILLS_MAX
    float n = 0.55 * sin(p.x * 0.0042 + p.y * 0.0018 + 0.8)
            + 0.30 * sin(p.x * 0.0014 - p.y * 0.0052 + 2.4)
            + 0.15 * sin(p.x * 0.0068 + p.y * 0.0056 + 4.1);
    float m = max(0.0, n - 0.30) / 0.70;
    float e2 = m * m * (3.0 - 2.0 * m);
    float tt = e2 * 2.0;
    float hills = (tt + 0.60 * sin(tt * 6.2831853) / 6.2831853) / 2.0 * 12.0 * HillsMul;
    // hauteur (somme des sinus) + relief + lift, écrasée au rivage
    float y = dot(SeaAmps, s) + hills + SeaLift;
    // ZONE PLATE SOUS LE RAFT : la nappe se cale sur la hauteur du raft →
    // le pont n'est jamais transpercé par une vague, pas de « trou » d'eau
    float rd = distance(p, RaftFlat.xy);
    float rw = 1.0 - smoothstep(RaftFlat.z * 0.55, RaftFlat.z * 1.45, rd);
    y = mix(y, RaftFlat.w, rw * step(0.5, RaftFlat.z));
    // déplacement horizontal Gerstner : les sommets glissent VERS la crête →
    // crêtes resserrées, creux étalés (la signature des vraies vagues)
    vec2 hx = D0 * (STEEP.x * SeaAmps.x * c.x)
            + D1 * (STEEP.y * SeaAmps.y * c.y)
            + D2 * (STEEP.z * SeaAmps.z * c.z)
            + D3 * (STEEP.w * SeaAmps.w * c.w);

    vec3 world = vec3(Position.x + hx.x * damp,
                      Position.y + y * damp,
                      Position.z + hx.y * damp);

    vWorld = world;
    vColor = vec4(Color.rgb, 1.0);
    vDamp = damp;
    vFade = fade;
    gl_Position = ProjMat * ModelViewMat * HarborMat * vec4(world, 1.0);
}
