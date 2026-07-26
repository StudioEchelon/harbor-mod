#version 150

in vec2 texCoord;
in vec4 vertexColor;

uniform vec2 USize;      // taille du rect en unités GUI
uniform float URadius;   // rayon des coins
uniform float USoft;     // 0 = bord net antialiasé ; >0 = ombre douce (box-shadow)
uniform float UBorder;   // >0 = anneau (bordure) de cette épaisseur
uniform float UGrain;    // >0 = grain feutre par PIXEL D'ÉCRAN (micro, lisse)
// MATERIAL TOON (style du logo Harbor) : x = épaisseur du contour en unités GUI
// (0 = material désactivé), y = +1 surface saillante / -1 logement creusé.
// Les 4 couches (contour, dégradé, lèvre, spéculaire) sont DÉRIVÉES de
// vertexColor : un seul quad, une seule couleur à passer depuis Java.
uniform vec2 UToon;
// MATERIAL STAMP (DA « timbre ») : UChamfer >0 = coins chanfreinés (remplace
// URadius) ; UHachure >0 = lignes gravées horizontales (pas en unités GUI) ;
// UPunch.x >0 = poinçon (vrais trous transparents, périodiques le long des 4
// bords, période .x, rayon .y).
uniform float UChamfer;
uniform float UHachure;
uniform vec2 UPunch;
// GRAIN RISO PLEIN ÉCRAN : >0 = le quad devient un voile de mouchetures
// signées (claires ET sombres) en espace écran. C'est ce qui fait lire toute
// l'interface comme UNE feuille imprimée, au lieu d'éléments texturés côte à
// côte : le grain doit être CONTINU d'un panneau à l'autre.
uniform float UNoise;
// DEMI-TON : >0 = trame de points façon sérigraphie, tournée à 15° (l'angle
// des trames réelles — à 0° la grille se lit comme un artefact d'écran).
// La valeur est le PAS de la trame en pixels.
uniform float UHalftone;
// TRAME EN VOILE : >0 = le quad ne garde son encre QUE dans les points de la
// trame, le reste devient transparent. C'est ce qui permet de tramer une IMAGE
// (le key-art du menu) : UHalftone module la couleur, donc il ne peut rien
// faire par-dessus une texture ; ici c'est l'ALPHA qui porte la trame.
// x = pas en pixels, y = taille du point (0 → 1).
uniform vec2 UScreen;

out vec4 fragColor;

// distance signée à un rectangle arrondi (Inigo Quilez)
float sdRoundBox(vec2 p, vec2 b, float r) {
    vec2 q = abs(p) - b + r;
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}

// rectangle à coins chanfreinés (coupés à 45°) — même paramétrage que sdRoundBox
// mais le coin est un plan droit, pas un arc.
float sdChamferBox(vec2 p, vec2 b, float c) {
    vec2 q = abs(p) - b;
    float d = max(q.x, q.y);
    return max(d, (q.x + q.y - c) * 0.70710678);
}

// distance au poinçon le plus proche : deux rangées de trous périodiques,
// une le long des bords horizontaux (haut+bas), une le long des verticaux.
float sdPunch(vec2 p, vec2 hs, float period, float r) {
    float ey = hs.y - abs(p.y);
    float ex = hs.x - abs(p.x);
    float px = mod(p.x + period * 0.5, period) - period * 0.5;
    float py = mod(p.y + period * 0.5, period) - period * 0.5;
    float dHoriz = length(vec2(px, ey)) - r;
    float dVert = length(vec2(ex, py)) - r;
    return min(dHoriz, dVert);
}

void main() {
    vec2 p = (texCoord - 0.5) * USize;
    // NOTE : nommée hsz et non hs — le bloc TOON plus bas déclare son propre hs
    // dans sa portée. Le shadowing serait légal mais illisible ; on l'évite.
    vec2 hsz = USize * 0.5 - USoft;
    float d = UChamfer > 0.0 ? sdChamferBox(p, hsz, UChamfer) : sdRoundBox(p, hsz, URadius);
    if (UBorder > 0.0) {
        d = abs(d + UBorder * 0.5) - UBorder * 0.5;   // anneau
    }
    if (UPunch.x > 0.0) {
        d = max(d, -sdPunch(p, hsz, UPunch.x, UPunch.y));   // vrais trous : perce l'alpha
    }
    // antialiasing AU PIXEL D'ÉCRAN : fwidth = magie résolution-indépendante
    float aa = max(fwidth(d) * 0.7, 0.0001);
    float w = max(aa, USoft);
    float a = 1.0 - smoothstep(-w, w, d + (USoft > 0.0 ? -USoft * 0.2 : 0.0));
    if (a <= 0.003) discard;
    vec3 rgb = vertexColor.rgb;

    // ── TRAME EN VOILE (par-dessus une image) ────────────────────────────
    // L'encre ne subsiste que dans les points. Trame tournée à 15°, comme en
    // sérigraphie : à 0° l'œil lit une grille de pixels, pas une impression.
    if (UScreen.x > 0.0) {
        vec2 r = mat2(0.966, -0.259, 0.259, 0.966) * gl_FragCoord.xy / UScreen.x;
        float dd = length(fract(r) - 0.5);
        float dotm = 1.0 - smoothstep(UScreen.y - 0.10, UScreen.y + 0.10, dd);
        if (dotm <= 0.003) discard;
        fragColor = vec4(vertexColor.rgb, vertexColor.a * a * dotm);
        return;
    }

    // ── GRAIN RISO PLEIN ÉCRAN ───────────────────────────────────────────
    // Mouchetures SIGNÉES en une seule passe : au-dessus de 0.5 le grain
    // éclaircit (encre plus dense), en dessous il assombrit. Un voile
    // uniquement blanc ne ferait que délaver l'image — il faut les deux sens
    // pour que ça lise comme de l'encre mal absorbée par le papier.
    if (UNoise > 0.0) {
        vec2 fc = floor(gl_FragCoord.xy);
        float n1 = fract(sin(dot(fc, vec2(12.9898, 78.233))) * 43758.5453);
        float n2 = fract(sin(dot(floor(fc * 0.5), vec2(39.3468, 11.1357))) * 24634.6345);
        float n = mix(n1, n2, 0.45);
        float s = (n - 0.5) * 2.0;                    // −1 → +1
        fragColor = vec4(s > 0.0 ? vec3(1.0) : vec3(0.0), abs(s) * UNoise * a);
        return;
    }

    // ── MATERIAL TOON ────────────────────────────────────────────────────
    // Le style du logo Harbor, dérivé de vertexColor. La profondeur ne vient
    // PAS d'une rampe verticale (ça donne un sticker) mais d'un éclairage
    // directionnel calculé sur la NORMALE du biseau, elle-même obtenue par le
    // gradient du champ de distance : les coins s'allument donc en suivant la
    // courbe, comme sur le lettrage du logo.
    // Incompatible avec l'anneau (UBorder réécrit d) et avec l'ombre douce.
    if (UToon.x > 0.0 && UBorder <= 0.0 && USoft <= 0.0) {
        float up = UToon.y;                                  // +1 saillant / -1 creusé
        vec2 hs = max(USize * 0.5 - USoft, vec2(0.001));

        // rampe verticale 0 (haut) → 1 (bas). Inversée pour un logement : la
        // lumière vient toujours du haut, donc un creux est sombre en haut.
        float ny = clamp((p.y + hs.y) / (2.0 * hs.y), 0.0, 1.0);
        if (up < 0.0) ny = 1.0 - ny;

        // CONTOUR À ÉPAISSEUR VARIABLE : plus fin en haut (la lumière le
        // mange), plus épais en bas. Un contour d'épaisseur constante est la
        // signature n°1 du rendu « autocollant ».
        float B = UToon.x * mix(0.60, 1.38, ny);

        // ENCRE : jamais du noir. Désaturation partielle puis assombrissement
        // fort → trait « dessiné » et non « bordure CSS ». Le haut du trait
        // ré-attrape un peu de lumière, sinon le contour est mort.
        float m = dot(rgb, vec3(0.3333));
        vec3 ink = mix(rgb, vec3(m), 0.42) * vec3(0.20, 0.22, 0.21);
        ink = mix(ink, mix(ink, vec3(1.0), 0.20), 1.0 - ny);

        // BASE : dégradé vertical doux (le socle, pas l'effet)
        vec3 face = mix(mix(rgb, vec3(1.0), 0.24),
                        mix(rgb, vec3(0.0), 0.30),
                        smoothstep(0.0, 1.0, ny));

        // ÉCLAIRAGE DU BISEAU. nrm = normale 2D du bord (pointe vers
        // l'extérieur), bev = 1 au ras du contour → 0 à ~4 unités dedans.
        vec2 g = vec2(dFdx(d), dFdy(d));
        float gl = length(g);
        vec2 nrm = gl > 1e-5 ? g / gl : vec2(0.0);
        float bev = smoothstep(-B - 4.0, -B - 0.2, d);
        float lam = dot(nrm, normalize(vec2(-0.55, -0.83)));   // lumière haut-gauche
        float amp = up > 0.0 ? 1.0 : 0.40;
        face += vec3(0.26) * bev * max(lam, 0.0) * amp;        // arête éclairée
        face *= 1.0 - 0.32 * bev * max(-lam, 0.0) * amp;       // arête à l'ombre

        // OCCLUSION DE CONTACT : la face s'assombrit là où elle rejoint le
        // trait, sur tout le pourtour. C'est ce qui « pose » la pièce.
        face *= mix(1.0, 0.88, smoothstep(-B - 7.0, -B - 0.5, d));

        // LÈVRE : les 18 % du bas décrochent (fausse extrusion)
        face = mix(face, face * 0.74, smoothstep(0.82, 1.0, ny));

        // GRAIN : 2 octaves + hachure diagonale très faible. Le bruit fin seul
        // fait « écran sale » ; la seconde octave (2×2 px) donne de la matière,
        // la hachure évite l'aplat plastique.
        vec2 fc = floor(gl_FragCoord.xy);
        float n1 = fract(sin(dot(fc, vec2(12.9898, 78.233))) * 43758.5453);
        float n2 = fract(sin(dot(floor(fc * 0.5), vec2(39.3468, 11.1357))) * 24634.6345);
        float streak = sin(p.x * 0.55 + p.y * 1.9) * 0.013;
        face *= 1.0 + (n1 - 0.5) * 0.05 + (n2 - 0.5) * 0.075 + streak;

        // VERNIS : une seule tache lustrée en haut, coupée avant les coins
        float ins = max(2.5, URadius * 0.8) + 1.0;
        float gloss = (1.0 - smoothstep(0.04, 0.34, ny))
                    * (1.0 - smoothstep(hs.x - ins - 1.0, hs.x - ins + 1.0, abs(p.x)))
                    * max(up, 0.0);
        face = mix(face, mix(face, vec3(1.0), 0.55), gloss * 0.22);

        rgb = mix(face, ink, smoothstep(-B - aa, -B + aa, d));
    }

    // HACHURE GRAVÉE : fines lignes horizontales périodiques, comme une
    // taille-douce. Bande de ~1 unité assombrie tous les UHachure.
    if (UHachure > 0.0) {
        float ly = mod(p.y + hsz.y, UHachure);
        rgb *= mix(1.0, 0.84, step(ly, 1.0));
    }

    // ── DEMI-TON (trame sérigraphique) ───────────────────────────────────
    // Le rayon du point suit la LUMINANCE : zones claires = gros points, zones
    // sombres = petits. Grille tournée à 15° — à 0° l'œil lit une grille de
    // pixels (artefact), à 15° il lit une trame d'impression.
    if (UHalftone > 0.0) {
        vec2 r = mat2(0.966, -0.259, 0.259, 0.966) * gl_FragCoord.xy / UHalftone;
        float luma = dot(rgb, vec3(0.2126, 0.7152, 0.0722));
        float dot_ = length(fract(r) - 0.5) - sqrt(clamp(luma, 0.0, 1.0)) * 0.62;
        float m = smoothstep(-0.06, 0.06, dot_);      // 0 dans le point, 1 dehors
        rgb = mix(rgb * 1.18, rgb * 0.72, m);
    }

    if (UGrain > 0.0) {
        float n = fract(sin(dot(floor(gl_FragCoord.xy), vec2(12.9898, 78.233))) * 43758.5453);
        rgb *= 1.0 + (n - 0.5) * UGrain;
    }
    fragColor = vec4(rgb, vertexColor.a * a);
}
