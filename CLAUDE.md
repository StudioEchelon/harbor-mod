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
- **Déploiement** : jamais à la main. Publish via `echelon-launchers/publish.sh` (GitHub Release) + SSH sur serveur Pterodactyl. ⚠️ **Vrais joueurs en prod** — vérifier 0 connecté avant restart.
- **Conventions / à ne pas toucher** :
  - UI = **un seul shader** `harbor_rrect.fsh` (vectoriel, zéro texture UI). Moteur : `HarborShaders.java`.
  - `HarborUi` / `HarborLayout` / `HarborShaders` = partagés par les **36 écrans** → toute retouche a un **effet de bord global**. Levier central : `HarborUi.folder()` + constantes `CYAN`/`CYAN_DARK`.
  - Chaque uniform doit être réécrit à **chaque** `rrect` (sinon il garde la valeur du draw précédent).
  - Fonts : `bold.json` **dérive de** `smooth.json` (garde 96 emoji) — ne pas recréer de zéro.
  - **Ne jamais annoncer un rendu comme validé sans l'avoir vu** (le shader est client, un serveur qui démarre ne prouve rien).
