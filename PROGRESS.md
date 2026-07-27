# PROGRESS — Harbor (27/07/2026 soir, commit d98e31a poussé)

## Objectif en cours
Refonte complète UI sur assets DA + systèmes de jeu. Tout compile, tout est sur GitHub (master).

## Fait (état stable)
- **Perf** : pluie invisible coupée sur rafts, océan en VBO, caps débris. Lag résolu.
- **Worldgen** : fond 40 m, îles/villages (RaftIslands), bordure 50×50 +4/h visible (sync manuelle des dimensions custom), raft rectangulaire 7×7 créé dès la connexion.
- **Économie DEUX monnaies** : Or ⛃ doré (gameplay : shop/HDV/loto/labo/pay) vs CoinZ ❖ lilas (premium : web+votes → cosmétiques/BP diamant). Migration 1:1 faite. Exploit lot/unité fermé (Market.buyShop désactivé → /shop).
- **Systèmes** : métiers 5×50 (Jobs, toasts épiques, micro-barre XP), battlepass 90×3 voies (Or payable en Or, Diamant en CoinZ), labo 10 recherches + armement Kingdom Rush (harpon/fusil, spés définitives), enclume émeraude (forger/améliorer/retirer/réparer), loto, shop 197 articles, HDV.
- **Écrans sur assets** : raft, loto, kits, wiki (+ crafts JEI via RecipeManager, touche H), donjons, coinz, staff, echelonium, boussole (Hub), échap, tab, scoreboard, battlepass, jobs, labo, contrôles custom, tooltips crème.
- **HUD** : éditeur drag&drop (/hudedit, tiroir des supprimés), overlays PvP, fil de connexions, sélecteur harpon (flèche à portée, reflète les upgrades).

## Fichiers clés
- game/ : Jobs, Lab (10 pistes + ARM_*), BattlePass (90), Gold, EmeraldAnvil, Shop, Market
- client/ : LaboScreen (2 onglets), BattlePassScreen, JobsScreen, HarborControlsScreen, WikiScreen+WikiRecipes, LabClientState, fx/WaypointFx

## Règles à maintenir
- Échelle partagée écrans : `s = min(0.84f*h/IMG_H, 0.90f*w/IMG_W)` ; wordmark re-blitté EN DERNIER.
- Identifiers de textures en minuscules. Passes formes→items→texte avec ctx.draw() entre.
- Vente < achat structurel au shop (clamp buy−1).

## Prochaine action
Validation visuelle en jeu par le patron (client lancé) : métiers, BP, armement labo, enclume, contrôles. Écrans restants sans asset : bestiaire, clans, leaderboards, ranks, cosmetics, voyages…
