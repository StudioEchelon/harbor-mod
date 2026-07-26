# DA Harbor — « timbre / risograph »

Spécification de la direction artistique de l'interface. Source de vérité :
`HarborUi`, `HarborLayout`, `HarborShaders`, `harbor_rrect.fsh`.

---

## Le principe

L'interface est un **objet imprimé**, pas une vitre. Un timbre-poste : aplat
d'encre, bord poinçonné, hachure gravée, grain de papier, coins chanfreinés.
Tout est vectoriel et calculé par un fragment shader — **aucune texture d'UI**.

Références qui ont guidé la DA : timbres japonais des années 70–80, affiches
riso (Evo Festival, Chantiers Graphiques), sérigraphie à encres limitées.

---

## Encres

```
corps de dossier   #0F5244   sombre exprès (voir « pièges »)
languette inactive #0A3A30
accent teal        #2AA88C   ACCENTS SEULEMENT — jamais un fond
ocre (actions)     #C08A3E
crème (texte)      #F3EEE3
encre              #17130E
signal             #B0483A   rationné : perte, avarie, destruction. Jamais un bouton.
épique             #7A4FB8
infobulle / waila  #061F19
voiles internes    noir translucide — neutres exprès, pour marcher aussi sur
                   les dossiers or / orange
```

**Une seule couleur de marque par écran, sur une petite surface.** L'ocre porte
l'action, le teal l'identité. Le signal est réservé aux pertes.

---

## Les cinq gestes du material

| geste | uniform | rôle |
|---|---|---|
| **chanfrein** | `UChamfer` | remplace les coins ronds. Un seul langage de forme : panneaux, touches et infobulles le partagent. |
| **poinçon** | `UPunch` | bord dentelé, perce **réellement** l'alpha. Réservé aux panneaux et infobulles. |
| **hachure** | `UHachure` | lignes gravées horizontales, façon taille-douce. Jamais sous un texte dense. |
| **grain** | `UNoise` / `UGrain` | mouchetures. En espace **écran** pour le voile global : c'est ce qui unifie. |
| **biseau** | `UToon` | contour et relief dérivés du gradient du SDF — le relief suit la courbe. |

Deux ajouts pour les images : `UHalftone` (trame qui module la **couleur**) et
`UScreen` (trame qui module l'**alpha** — seule façon de tramer une texture, par
exemple le key-art du menu).

---

## Règles non négociables

1. **Le fond d'un dossier reste SOMBRE.** Tous les écrans écrivent en clair
   dessus. Un teal moyen fait tomber crème / pâle / vert / or entre 1,6:1 et
   2,5:1. Un ton moyen est le pire fond possible : ni le clair ni le sombre n'y
   tient.
2. **Jamais d'ombre portée sous une surface poinçonnée.** L'ombre se voit à
   travers les trous. Et une impression ne projette pas d'ombre : le relief vient
   du biseau.
3. **Deux materials ne se mélangent pas sur un même élément.** `stamp()` pour
   les panneaux, `key()` pour le chrome cliquable.
4. **Le grain global se dessine en dernier**, par-dessus tout, en espace écran.
   Un grain par élément donne « des éléments texturés », pas « une feuille ».
5. **La hachure et le poinçon sont réservés aux grandes surfaces.** Sous ~26 px
   ils mangent la bordure ou hachent le texte.
6. **La rareté passe par une surface, pas par la couleur d'un texte.** Les
   couleurs de rareté de Minecraft sont indépassables : `#AA00AA` plafonne à
   3,29:1 même sur du noir pur.

---

## Mouvement

Quatre durées, pas plus : **90 / 140 / 220 / 1100 ms**. Une seule courbe
d'entrée, `cubic-bezier(.16, 1, .3, 1)`. La sortie va toujours plus vite que
l'entrée (~2/3). Rien ne se déplace de plus de 8 px.

Une entrée séquencée est agréable **une fois par ouverture d'écran** — pas à
chaque changement d'onglet interne, sinon elle fatigue au lieu d'accrocher.

`prefers-reduced-motion` n'existe pas dans Minecraft : garder les animations
d'ambiance discrètes (tangage, mer qui défile) et jamais bloquantes.

---

## Typographie

- `harbor:smooth` (Zalando Sans Expanded **Medium**) — texte courant
- `harbor:bold` (Zalando Sans Expanded **Bold**) — libellés d'action, valeurs
- `harbor:title` (Glofin) — titres display

⚠️ `bold.json` **dérive de `smooth.json`** pour conserver les 96 bitmaps emoji.
Un provider créé de zéro casse les libellés qui contiennent un emoji.

---

## Le levier

**26 des 36 écrans passent par `HarborUi.folder()`**, dont 21 en `CYAN`.
Modifier `folder()` ou les constantes `CYAN` / `CYAN_DARK` rebascule tout le kit
d'un coup, sans toucher un seul écran. C'est comme ça que la DA a été déployée.

Corollaire : toute retouche de `HarborUi`, `HarborLayout` ou `HarborShaders` a
un effet **global**. Il n'existe pas de modification « locale » dans ces trois
fichiers.
