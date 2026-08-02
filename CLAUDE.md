# Instructions

## Discipline contexte (économie de tokens)
- Réponds de façon concise. Pas de préambule, pas de récap inutile, pas de re-listage de ce qui est déjà établi.
- Pour explorer/chercher largement (« où est X ? », « comment marche Y ? »), utilise un subagent (Explore) et ne garde que le résumé dans le fil principal.
- Ne lis pas un fichier entier si une plage de lignes suffit.
- Ne relance pas un build ou une commande verbeuse juste pour « voir » la sortie — demande-moi l'erreur, je la colle.
- Fais les appels d'outils indépendants en parallèle.

## Reprise après /clear (important)
- **Au début de chaque session, lis `harbor-mod/PROGRESS.md` s'il existe** : il dit où on en est et quelle est la prochaine action.
- Quand je dis **« sauvegarde »**, **« point d'étape »**, ou juste avant que je fasse `/clear`, mets à jour `harbor-mod/PROGRESS.md` avec :
  - **Objectif** en cours (1-2 lignes)
  - **Fait / Reste** (puces courtes)
  - **Fichiers clés** touchés (avec chemins `fichier:ligne`)
  - **Prochaine action** précise
- Garde `harbor-mod/PROGRESS.md` court (< 40 lignes). Écrase le contenu, n'empile pas l'historique.

## Projet
<!-- À remplir une fois, ça évite de re-fouiller à chaque session : -->
- **Stack** : Mod Minecraft **Fabric 1.21.1**, Java 21, Gradle. Studio Echelon. Repo : `StudioEchelon/harbor-mod` (branche `master`). Détails complets → `harbor-mod/PASSATION.md`.
- **Build** : `cd harbor-mod && ./gradlew build -x test -q` → `build/libs/harbor-1.0.0.jar`
- **Test** : `./gradlew test` (build normal les skippe via `-x test`)
- **Déploiement** : jamais à la main. ⚠️ **Vrais joueurs en prod** — vérifier 0 connecté avant restart. Procédure complète → section « Publier le modpack » ci-dessous.
- **Conventions / à ne pas toucher** :
  - UI = **un seul shader** `harbor_rrect.fsh` (vectoriel, zéro texture UI). Moteur : `HarborShaders.java`.
  - `HarborUi` / `HarborLayout` / `HarborShaders` = partagés par les **36 écrans** → toute retouche a un **effet de bord global**. Levier central : `HarborUi.folder()` + constantes `CYAN`/`CYAN_DARK`.
  - Chaque uniform doit être réécrit à **chaque** `rrect` (sinon il garde la valeur du draw précédent).
  - Fonts : `bold.json` **dérive de** `smooth.json` (garde 96 emoji) — ne pas recréer de zéro.
  - **Ne jamais annoncer un rendu comme validé sans l'avoir vu** (le shader est client, un serveur qui démarre ne prouve rien).

## Publier le modpack (quand Thomas dit « mets à jour le modpack »)

Le launcher compare `mod_version` au démarrage et télécharge le jar tout seul.
Publier = **tous les joueurs reçoivent le mod au prochain lancement**.

```sh
cd ../echelon-launchers
./echelon release harbor ../harbor-mod/build/libs/harbor-1.0.0.jar <nouvelle-version>
```

Sans `--yes` c'est un **mode blanc** : ça affiche version avant/après, taille et
sha256, et n'envoie rien. Relancer avec `--yes` publie. Le jar ne passe jamais
par git (30 Mo × chaque version gonflerait l'historique pour toujours).

**Les 4 vérifications à faire AVANT de proposer la publication**, dans cet ordre :

1. **Working tree propre.** `git status --short` doit être vide. Publier depuis
   du code non commité = aucun commit vers lequel revenir si ça casse en prod.
2. **Le rendu a été vu.** Si `PROGRESS.md` dit que rien n'a été validé à l'écran,
   la prochaine action est une session de test avec Thomas, **pas** une publication.
3. **La version monte.** `./echelon release` refuse un jar différent avec la même
   `mod_version` (les launchers ne verraient pas la mise à jour). Numérotation
   observée : `1.1.63` → `1.1.64`. Ce n'est **pas** `mod_version` de
   `gradle.properties`, qui reste figé à `1.0.0`.
4. **Le serveur doit tourner le MÊME jar.** Tout changement dans `src/main/`
   (blocks, block entities, réseau) est côté serveur : publier le client seul
   met clients et serveur en désaccord. Le redémarrage coupe les connectés.

Ne jamais lancer `--yes` de ta propre initiative : dire à Thomas ce que le mode
blanc affiche, et attendre son go.

Autres canaux (mêmes règles) : `./echelon release riposte <jar> <version>` pour
l'anticheat, `echelonskin` pour le mod de skins. Un nouveau mod livré à côté de
Harbor s'ajoute au catalogue en une ligne :
`./echelon set harbor extra '[{"channel":"riposte","file":"riposte.jar"}]'` —
le launcher l'installera alors automatiquement avec Harbor.
