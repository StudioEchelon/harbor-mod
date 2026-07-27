# PROGRESS — Harbor (27/07/2026 après-midi)

## Objectif en cours
Habillage UI sur assets PNG du patron + features gameplay. Lags résolus (pluie invisible + VBO océan + caps débris). En cours : refonte du harpon/hook (vraie récupération des barils/objets flottants + animation).

## Fait (aujourd'hui)
- Lag : météo raft = beau temps permanent (Weather.java), océan en VBO persistant (OceanRenderer), caps débris/mines/requins.
- Worldgen : fond marin à 40 m (surface y=384 inchangée), pression réparée, succès Abysses recalés (10/20/30/38/50/60 m).
- RaftIslands.java : petites îles (≥40 b), grande île garantie ~110 b, villages pilotis (300-700 b). Bordure 50×50 +4/h ENFIN visible (vanilla ne sync jamais les bordures des dimensions custom → paquet envoyé à la main, Rafts.java).
- Nouveau raft de départ (mât/voile/pontons), spawn void fix (Spawn.java TP synchrone + filet).
- /loto complet (Loto.java + LotoScreen) : tickets 250 CoinZ, quine 400/double 900/carton 3000, chiffre plein cadre bleu.
- RaftScreen : panneau raftguiempty.png + raftlogo.png dessiné EN DERNIER (jamais recouvert).
- Tab + Échap : background.png (⚠ minuscules obligatoires dans les identifiers !) + logo.png par-dessus, pseudos noirs, panneau échap compact (BASE_H 370, py() réserve la place du logo).
- CrateFx : billboard coffre.png, roulette clippée zone brune, anti-empilement multi-caisses.
- JoinFeedHud : join/leave hors chat → fil bas-droite, toggle Réglages→Affichage.

## Fichiers clés
- harbor-mod/src/client/.../client/ : LotoScreen, RaftScreen, TabListHud, HarborPauseScreen, JoinFeedHud, fx/CrateFx, fx/OceanRenderer, fx/HookRopeFx
- harbor-mod/src/main/.../game/ : Loto, RaftIslands, Rafts (applyBorder+sendBorder), Weather, Waves ; entity/HookProjectileEntity, DriftEntity
- Assets : assets/harbor/textures/gui/{loto,raft,harbor}/

## Règle d'échelle partagée
RaftScreen & LotoScreen : `s = min(0.84f*height/IMG_H, 0.90f*width/IMG_W)` — garder identique.

## Prochaine action
Agent en cours : refonte harpon (récupération réelle barils/débris + animation de traction vers le joueur). Puis validation visuelle patron (billboard coffre, fil connexions, îles — monde NEUF obligatoire).
