# Système de vote Harbor

Recevoir les votes des sites de listing Minecraft, récompenser les joueurs,
alimenter la voteparty. Deux transports, un seul traitement :

| Transport | Fichier | Usage |
|---|---|---|
| **Votifier v1 / v2 (TCP)** | `game/VotifierServer.java` | les sites de listing |
| `POST /vote` (HTTP local) | `game/ShopApi.java` | la boutique web / les tests |

Les deux appellent `Votes.processVote(service, pseudo, ip)` : anti-doublon,
récompense, file d'attente hors ligne, série de votes, voteparty.

---

## 1. Fichiers générés au premier lancement

Dans le dossier `config/` du serveur :

```
config/harbor-votes.json          ← catalogue des sites (à personnaliser)
config/harbor-votifier/
    votifier.json                 ← port + token NuVotifier v2
    public.key                    ← LA CLÉ À COLLER SUR LES SITES
    private.key                   ← NE JAMAIS PARTAGER, NE JAMAIS COMMITER
```

Dans le dossier du monde (aucune action requise) :
`harbor_votes.json` (compteurs), `harbor_vote_state.json` (séries + fenêtres
anti-doublon), `harbor_vote_pending.json` (récompenses dues aux joueurs
déconnectés).

### Récupérer la clé publique

```bash
cat config/harbor-votifier/public.key
```

C'est une longue ligne en Base64, **sans** les en-têtes `-----BEGIN...`.
La plupart des sites veulent exactement ça. Si un site exige le format PEM,
encadre-la ainsi (retours à la ligne tous les 64 caractères) :

```
-----BEGIN PUBLIC KEY-----
<contenu de public.key>
-----END PUBLIC KEY-----
```

### Récupérer le token (v2 / NuVotifier)

```bash
cat config/harbor-votifier/votifier.json
```

Le champ `token` : à coller uniquement sur les sites qui proposent
« NuVotifier / Votifier 2 ». Les sites en Votifier 1 n'en ont pas besoin
(ils n'utilisent que la clé publique).

---

## 2. Ce qu'on saisit sur un site de listing

Dans la fiche du serveur, section « Votifier » :

| Champ | Valeur |
|---|---|
| Adresse / IP | l'IP publique du VPS (pas `localhost`) |
| Port Votifier | `8192` (ou celui de `votifier.json`) |
| Clé publique | le contenu de `public.key` |
| Token (v2 seulement) | le champ `token` de `votifier.json` |

Puis, dans `config/harbor-votes.json`, remplacer les URLs placeholder par les
vraies pages de vote et ajuster `cooldownHours` au délai réel du site :

```json
{
  "sites": [
    { "id": "top-serveurs", "name": "Top-Serveurs.net",
      "url": "https://top-serveurs.net/minecraft/…",
      "cooldownHours": 1.5, "gold": 150, "keys": 1 }
  ]
}
```

- `id` sert à reconnaître le `serviceName` envoyé par le site. La
  correspondance est **tolérante** : casse et ponctuation ignorées, comparaison
  aussi sur le nom affiché et sur l'hôte de l'URL.
- Un `serviceName` inconnu est **quand même récompensé** (barème par défaut :
  1 clé + 150 Or, fenêtre 24 h) et un avertissement part dans les logs.
  **Aucun vote n'est jamais perdu à cause d'une faute de frappe.**
- ⚠️ `gold` = **Or**, la monnaie de JEU (`Gold.java`). Les votes ne versent
  **jamais** de CoinZ : les CoinZ sont la monnaie **premium**, achetée en argent
  réel sur la boutique — en distribuer gratuitement dévaloriserait ce qui est
  vendu. L'ancien champ `coinz` est **migré automatiquement** au démarrage
  (retiré, remplacé par `gold` au barème par défaut) : un serveur qui a déjà son
  JSON ne casse pas.

---

## 3. Port à ouvrir sur le VPS Pterodactyl

Le port de jeu ne suffit pas : il faut **allouer** le port Votifier.

1. Panel Pterodactyl → le serveur → onglet **Network** → *Assign New Allocation*
   → choisir/ajouter le port **8192** sur l'IP publique.
2. Si le VPS a un pare-feu : `ufw allow 8192/tcp` (ou l'équivalent chez
   l'hébergeur).
3. Redémarrer le serveur (⚠️ **vérifier 0 joueur connecté**).

Au démarrage, la console doit afficher :

```
Harbor — Votifier à l'écoute sur 0.0.0.0:8192 (v1 RSA + v2 NuVotifier).
```

Si un autre plugin/mod occupait déjà 8192, changer `port` dans
`config/harbor-votifier/votifier.json`.

---

## 4. Tester

**Le port répond-il depuis l'extérieur ?** Depuis une autre machine :

```bash
nc <ip-du-vps> 8192
# doit afficher immédiatement :  VOTIFIER 2 <challenge>
```

Cette salutation sert aux deux protocoles : les clients v1 n'en lisent que le
préfixe, les clients v2 y prennent leur challenge.

**Bout en bout, sans site :** la plupart des listings ont un bouton
« Tester le Votifier » dans la fiche du serveur — c'est le test qui compte, il
valide la clé publique en même temps que le port.

**En jeu, sans réseau :** `/votetest <joueur>` (permission `VOTEADMIN`) simule
un vote validé — récompense, série, voteparty, bandeau de remerciement.
`/vote party` force une voteparty, `/voteparty` affiche la progression.

**Rouvrir les fenêtres pour pouvoir retester :** `/votereset <joueur>`
(permission `VOTEADMIN`). Efface les fenêtres anti-doublon du joueur sur
**tous** les sites, ainsi que sa limite de fréquence du bouton « J'ai voté ».

- Ne donne **aucune** récompense par elle-même : elle rouvre le droit d'en
  recevoir une. Le compteur de votes, la série et les paliers déjà réclamés ne
  sont pas touchés.
- Sert aussi en **support** : « le joueur a voté, le site n'a rien envoyé ».
- **Chaque usage est journalisé** (qui l'a lancée, sur qui, combien de fenêtres
  effacées) : c'est une commande qui débloque des récompenses, elle doit être
  traçable.

---

## 4 bis. Le bouton « J'ai voté » — le second canal

Votifier est un canal **PUSH** : le listing pousse un paquet TCP sur le port
8192 et n'insiste pas. Port fermé, redémarrage pile à cet instant, incident
chez la plateforme → **le vote est perdu sans trace**. Le joueur a voté, ne
reçoit rien, et se plaint.

Le bouton « J'AI VOTÉ » (écran `/vote` en jeu **et** page `/vote` du site)
ajoute le canal **PULL** : c'est nous qui allons demander à la plateforme.

**Le point qui compte : il n'y a qu'un seul endroit qui verse.** Un vote
confirmé repart dans `Votes.processVote`, exactement comme un paquet Votifier —
même anti-doublon par couple (joueur, site), même file hors ligne, même série,
même voteparty. Aucun chemin ne peut doubler une récompense.

### Ce qu'il faut renseigner, plateforme par plateforme

Dans `config/harbor-votes.json`, chaque site accepte des champs `verify*`
**tous optionnels**. Vides, le site n'est simplement pas vérifiable et le
bouton le dit — aucune erreur, aucun mensonge, Votifier reste son canal.

| Plateforme | Vérifiable par pseudo ? | Ce qu'il faut coller dans `verifyToken` |
|---|---|---|
| **Top-Serveurs.net** | ✅ oui | « Token de Votes », page d'administration de ton serveur |
| **Minecraft-MP.com** | ✅ oui | « Server API Key », espace d'administration du serveur |
| **Serveur-Prive.net** | ❌ non | leur API cherche par **IP du navigateur** — voir plus bas |
| **Serveur-Minecraft-Vote.fr** | ❌ non | idem, recherche par **IP du navigateur** |

Les gabarits d'URL des deux plateformes vérifiables sont **déjà écrits** dans
la config générée (sources : `api.top-serveurs.net/documentation` et
`minecraft-mp.com/help/api/`). Il ne reste que le token à coller. **Tant que le
token est vide, aucun appel réseau n'est émis.**

Les deux gabarits utilisent volontairement un endpoint de type **« claim »**
(qui marque le vote comme réclamé *chez la plateforme*) et non un simple
« check » : c'est la garantie qu'un même vote ne peut pas être payé deux fois
si notre fenêtre et la leur se désynchronisent. **Garder ce principe** si tu
ajoutes une plateforme.

### Pourquoi deux plateformes ne marchent que depuis le site

Serveur-Prive et Serveur-Minecraft-Vote ne savent chercher un vote que par
**adresse IP**. L'IP dont dispose le serveur de jeu est celle du **client
Minecraft** ; celle qui a voté est celle du **navigateur**. Les deux diffèrent
souvent (mobile, NAT, VPN) — les confondre récompenserait au hasard.

Le site, lui, a la bonne IP. C'est pour ça que ces deux plateformes sont
configurées **côté site** (`echelon-store/.env`, voir `.env.example`) et
laissées **vides côté mod** : rien n'est inventé, chacun fait ce qu'il peut
faire correctement.

### Anti-abus (à ne pas relâcher)

Ce bouton déclenche des appels **sortants depuis l'IP du serveur**. Un joueur
qui le martèle ferait marteler les API des listings par notre serveur : le
meilleur moyen de s'y faire bannir, et donc de perdre tous les votes.

- Limite **une vérification / 30 s / joueur**, appliquée **côté serveur**
  (`VoteCheck.COOLDOWN_MS` en jeu, `voteCheck.PLAYER_COOLDOWN_MS` sur le site).
  Le verrou côté client n'est que du confort d'affichage.
- Aucun site encore dans sa fenêtre anti-doublon n'est interrogé : la réponse
  ne pourrait rien donner.
- Appels sur un fil séparé, délai d'attente 3–4 s, toute exception attrapée :
  une plateforme lente ne peut pas figer le serveur.

---

## 4 ter. Le vote passe par le site (facultatif)

`config/harbor-votes.json` accepte un champ **`portalUrl`** (vide par défaut).

- **Renseigné** (ex. `https://studioechelon.fr/vote`) : les boutons de l'écran
  `/vote` en jeu envoient le joueur **là**, et nulle part ailleurs — une seule
  URL à maintenir. L'écran garde toute son information (état par site, temps
  restant, série, paliers) : seul le *geste* d'aller voter part sur le site.
- **Vide** : comportement historique, chaque ligne ouvre son listing.

Le site expose en plus une **porte d'entrée publique**
`POST /vote/callback/:siteId` pour les plateformes capables d'appeler une URL.
Elle relaie vers `POST /vote` du mod (donc vers `Votes.processVote`).

> ⚠️ **Elle est exposée sur Internet.** Sans preuve d'authenticité, n'importe
> qui s'attribuerait des récompenses en boucle. Elle exige donc un **secret
> partagé par plateforme** (`VOTE_CALLBACK_SECRETS` côté site) et **refuse**
> (503) tout site pour lequel aucun secret n'est configuré. **Elle est fermée
> par défaut** : mieux vaut un canal en moins qu'une faille. Chaque appel
> accepté ou refusé est journalisé.

**Via HTTP** (depuis le VPS, token dans `config/harbor-shop-api.json`) :

```bash
curl -X POST http://127.0.0.1:8787/vote \
  -H "Authorization: Bearer <token-shop>" \
  -H "Content-Type: application/json" \
  -d '{"player":"Pseudo","site":"top-serveurs","txId":"test-1"}'
```

---

## 5. Ce que reçoit le joueur

- **Par vote** : les `keys` et le `gold` du site + le grand bandeau de
  remerciement, +1 sur le compteur global de voteparty. **Zéro CoinZ.**
- **Hors ligne** : le vote est mis en file sur disque **immédiatement** et livré
  à la connexion suivante — un redémarrage ne le perd pas.
- **Série de votes** (jours consécutifs, journée Harbor à 5 h, comme le
  Firestreak de connexion) : bonus aux jours 3, 7, 14, 30, 60, 100, et 1 clé
  tous les 7 jours au-delà. Le bonus de série est en clés + Or.
- **Paliers de votes CUMULÉS** (`Votes.MILESTONES`) — objectif de long terme,
  une seule fois par palier, persistés en bitfield dans
  `harbor_vote_state.json` (`milestones`) :

  | Total de votes | Récompense |
  |---:|---|
  | 10   | 2 clés · 500 Or |
  | 25   | 3 clés · 1 500 Or · 250 xp de passe |
  | 50   | 5 clés · 3 000 Or · 500 xp · 1 jeton de labo |
  | 100  | 8 clés · 7 500 Or · 1 000 xp · 1 jeton |
  | 250  | 12 clés · 20 000 Or · 2 000 xp · 2 jetons |
  | 500  | 20 clés · 50 000 Or · 4 000 xp · 3 jetons · 1 trésor doré |
  | 1000 | 32 clés · 120 000 Or · 8 000 xp · 5 jetons · 3 trésors dorés |

  L'index dans la liste **est** le bit de persistance : on ajoute à la fin, on
  n'insère jamais au milieu. Le palier est franchi dans `reward()`, donc il vaut
  aussi pour un vote livré par la file d'attente hors ligne. Un vétéran déjà à
  80 votes débloquera rétroactivement 10/25/50 à son prochain vote.
  Annonce : fil d'infos + toast (`toast.harbor.vote.milestone`), **jamais** le chat.
- **Anti-doublon** : un même couple (joueur, site) n'est récompensé qu'une fois
  par `cooldownHours`. Un site qui renvoie deux fois le même vote ne double pas
  la récompense.

Écran en jeu : `/vote` — sites, état (« VOTER » ou « 2 h 14 »), récompense,
clic = ouverture du navigateur, série en cours, jauge de voteparty et
**bande « paliers »** (nombre débloqué, progression vers le prochain, sa récompense).

---

## 6. Sécurité

Le port Votifier est **exposé sur Internet**. Le listener applique :
timeout de lecture 5 s, taille de paquet bornée (8 Ko), pool de threads borné
(4), comparaison de signature en temps constant, refus propre des signatures et
challenges invalides, et **aucune exception ne peut sortir du thread d'accept** —
un scan de port ou un paquet malformé ne fait tomber ni le listener ni le
serveur. Les secrets ne sont jamais écrits dans les logs.

`private.key` ne sort jamais du serveur. S'il fuite, supprimer
`config/harbor-votifier/` : une nouvelle paire est régénérée au prochain
démarrage — il faudra alors recoller la nouvelle clé publique sur tous les sites.

### Saturation du pool = plus de fuite de sockets

Au-delà de 4 connexions simultanées, une connexion en trop est **fermée
immédiatement** (handler de rejet dédié du pool), et non plus abandonnée
ouverte : la laisser ouverte aurait épuisé les descripteurs de fichiers sous
charge (DoS distant capable de faire planter tout le process serveur). Une
limite de **4 connexions simultanées par IP source** complète cette
protection, pour qu'une seule IP ne puisse pas à elle seule saturer le pool.

### Protocole v1 : non authentifié par construction

v1 déchiffre avec la clé PRIVÉE un bloc chiffré avec la clé PUBLIQUE — publiée
volontairement sur les sites de listing, donc **non secrète**. N'importe qui
connaissant cette clé publique peut forger un vote v1 pour n'importe quel
pseudo. v2 (NuVotifier) n'a pas ce problème : il est authentifié par HMAC avec
le `token` secret.

`config/harbor-votifier/votifier.json` accepte un champ optionnel
**`v1AllowedIps`** (liste de chaînes, vide par défaut) :

- **Vide** (par défaut) : comportement historique, v1 accepte n'importe quelle
  IP — c'est un choix documenté pour ne pas casser un serveur déjà en prod
  sans configuration explicite, **pas** une garantie de sécurité.
- **Renseigné** : seules les IP de la liste peuvent parler v1 ; toute autre IP
  est refusée proprement (log + fermeture de la connexion), **sans affecter
  v2**. À utiliser si les IP sortantes des sites de listing en v1 sont
  connues et stables.
