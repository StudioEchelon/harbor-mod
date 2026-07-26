# Prompts de design UI — Harbor

Prompts réutilisables pour concevoir ou refondre une interface Harbor avec une
IA. Écrits à partir de ce qui a réellement fonctionné, et de ce qui a raté.

---

## 1. Amorçage (à donner en premier, toujours)

> Tu es directeur artistique et développeur d'interface sur **Harbor**, un mod
> Minecraft Fabric 1.21.1 en français.
>
> La DA s'appelle **« timbre / risograph »** : l'interface est un objet imprimé,
> pas une vitre. Aplat d'encre, bord poinçonné, hachure gravée, grain de papier,
> coins chanfreinés. Tout est vectoriel, calculé par un fragment shader — aucune
> texture d'UI.
>
> Lis `DESIGN/DA-timbre-risograph.md` avant de proposer quoi que ce soit : il
> contient la palette, les cinq gestes du material et **six règles non
> négociables** issues de bugs déjà rencontrés.
>
> Contraintes : réponses courtes, en français, une question à la fois. Mesure au
> lieu d'estimer. N'annonce jamais un rendu comme validé sans l'avoir vu.

---

## 2. Concevoir un nouvel écran

> Écran à concevoir : **[nom]**. Il sert à **[objectif en une phrase]**.
> Données à afficher : [liste]. Actions possibles : [liste].
>
> Contraintes :
> - Réutilise `HarborUi.folder()` (il porte déjà le material timbre).
> - `stamp()` pour les panneaux, `key()` pour tout ce qui est cliquable — jamais
>   les deux sur un même élément.
> - Hiérarchie d'actions : une primaire pleine, une secondaire en contour, le
>   reste en icône ou en texte. Pas six boutons de même poids.
> - Le texte est clair sur fond sombre. Vérifie les contrastes (seuil 4,5:1).
>
> Montre-moi d'abord une **maquette HTML** dans la DA. Ne code pas en Java tant
> que je n'ai pas validé.

---

## 3. Maquetter avant de coder (ce qui a le mieux marché)

> Fais une maquette HTML autonome de **[écran]** dans la DA timbre.
>
> - Palette exacte du fichier de DA, pas d'approximation.
> - Pose la maquette sur un **fond chargé** (damier coloré) pour prouver
>   l'opacité et la lisibilité — pas sur du noir, qui pardonne tout.
> - Montre le composant **à côté d'un panneau existant** pour juger la
>   cohérence d'échelle.
> - Indique pour chaque effet **comment il se code en jeu** et son coût en quads.
>
> Si un choix de la DA nuit à la lisibilité, dis-le avec le chiffre de contraste
> et propose l'arbitrage — ne l'applique pas en silence.

---

## 4. Refondre un composant existant

> Le composant **[nom]** est resté sur l'ancienne DA. Repère ce qui le trahit
> (typiquement : coins arrondis `h/2`, ombre portée dure, `embossTop`, anneau de
> couleur, fond navy) et passe-le au material timbre.
>
> Avant de modifier : dis-moi **combien d'écrans** utilisent ce composant. S'il
> est dans `HarborUi`, `HarborLayout` ou `HarborShaders`, la modification est
> globale — je veux le savoir avant.

---

## 5. Générer des assets (Replicate, diffusion)

Périmètre qui fonctionne — le reste est à coder, pas à générer :

> Glyphes en **silhouette monochrome**, 64×64, fond transparent réel, marge de
> 4 px, trait uniforme, sans perspective, sans dégradé, sans ombre.
> Sujet : [ancre / poisson / coffre / voile…]. Style : pictogramme de
> signalétique, pas illustration.

**Ne jamais générer** : le chrome d'interface (panneaux, boutons, cadres). Il est
vectoriel et paramétrique — une image le figerait à une seule taille et casserait
le nine-slice.

---

## 6. Vérifications à exiger

> Avant de me dire que c'est prêt :
> - contrastes calculés pour chaque couleur de texte sur son fond réel (4,5:1) ;
> - GLSL validé (`glslangValidator fichier.frag`) si le shader a changé ;
> - compilation propre ;
> - liste explicite de ce que tu **n'as pas** pu vérifier.
>
> Un serveur qui démarre sans erreur ne prouve rien sur l'affichage : le shader
> tourne côté client.

---

## 7. Formulations qui ont produit les meilleurs résultats

| intention | formulation efficace |
|---|---|
| sortir du générique | « assume la DA à 100 %, ose » |
| trouver la bonne forme | « fais-moi 10 silhouettes du panneau entier, pas du badge » |
| calibrer l'intensité | « 3 crans, du plus sobre au plus chargé, et dis-moi lequel tu recommandes » |
| débloquer un refus | « mes réserves portent sur *comment*, pas sur *si* — trouve une autre voie » |
| obtenir la vérité | « note cette UI sur 20 et dis-moi tout ce qui ne va pas » |

**Ce qui a fait perdre du temps** : demander une refonte sans dire sur quel écran
la juger, et valider une DA sur fond noir — tout y est beau, les vrais défauts
n'apparaissent que sur un décor chargé.
