# Infrastructure et accès

> Dépôt **privé**. À garder ainsi : ce fichier contient des identifiants, et
> l'historique git est permanent — un passage en public les exposerait même
> après suppression. En cas de doute, faire tourner le mot de passe VPS et la
> clé SSH (procédure en bas de page).

---

## Serveurs de jeu

| jeu | adresse | machine | inspecté ? |
|---|---|---|---|
| **Harbor** | `142.4.219.127:25600` | VPS principal | oui |
| **Don Shot** | `66.70.176.150:25567` | autre machine | **non — accès inconnus** |

Le catalogue du launcher universel (`echelon-launchers/catalog.json`) est la
source de vérité de ces adresses.

---

## VPS principal — `142.4.219.127`

Héberge le serveur Harbor et d'autres services du réseau.

| | |
|---|---|
| utilisateur | `ubuntu` |
| mot de passe | `Creeper457` |
| accès réel | **clé SSH déjà autorisée** → `ssh ubuntu@142.4.219.127` sans mot de passe |
| sudo | passwordless (`sudo -n` fonctionne) |

Le mot de passe n'est qu'un secours : l'authentification par clé est en place.

### Serveur Harbor (Pterodactyl)

| | |
|---|---|
| UUID conteneur | `f4494c62-bc35-4c22-86a1-4fc155d8dff5` |
| volume | `/var/lib/pterodactyl/volumes/f4494c62-bc35-4c22-86a1-4fc155d8dff5` |
| mods | `<volume>/mods/` → `harbor.jar`, `fabric-api.jar`, `echelonskin-1.1.0.jar` |
| ports | 25600-25601 (Java) + 19132 (Bedrock) |
| redémarrer | `sudo docker restart f4494c62-bc35-4c22-86a1-4fc155d8dff5` |
| logs | `sudo docker logs --tail 50 f4494c62-bc35-4c22-86a1-4fc155d8dff5` |

### Déployer un jar sur le serveur

```bash
V=/var/lib/pterodactyl/volumes/f4494c62-bc35-4c22-86a1-4fc155d8dff5
scp build/libs/harbor-1.0.0.jar ubuntu@142.4.219.127:/tmp/harbor-new.jar
ssh ubuntu@142.4.219.127 "
  sudo cp \$V/mods/harbor.jar /tmp/harbor-backup.jar     # toujours sauvegarder
  sudo cp /tmp/harbor-new.jar \$V/mods/harbor.jar
  sudo chown pterodactyl:pterodactyl \$V/mods/harbor.jar
  sudo chmod 755 \$V/mods/harbor.jar
  sudo shasum -a 256 \$V/mods/harbor.jar                 # comparer au jar local
  sudo docker restart f4494c62-bc35-4c22-86a1-4fc155d8dff5"
```

⚠️ **Vérifier que 0 joueur est connecté avant de redémarrer.** Des joueurs réels
sont dessus. Un ping du protocole MC ou `docker logs` suffit.

---

## Distribution aux joueurs

Dépôt `StudioEchelon/echelon-launchers` — `gh` CLI déjà connecté en tant que
`StudioEchelon`.

| canal | jeu | version |
|---|---|---|
| release `harbor` | Harbor | `1.1.63` |
| release `donshot` | Don Shot | `1.0.0` |

Chaque canal porte un `manifest.json` (version + sha256) que les launchers
comparent au lancement.

```bash
# publier un mod
./publish.sh harbor  ~/test/harbor-mod/build/libs/harbor-1.0.0.jar  1.1.64
./publish.sh donshot ~/test/donshot/build/libs/donshot-1.0.0.jar    1.0.1

# publier le launcher universel / le catalogue des jeux
./publish-client.sh
./publish-catalog.sh
```

Le script préserve `launcher_version` — ne jamais l'écraser à la main.
Vérifier après coup via l'API (le CDN GitHub met en cache) :

```bash
gh release download harbor -R StudioEchelon/echelon-launchers -p manifest.json -O -
```

**Le serveur et le launcher doivent porter le même sha256**, sinon désynchro
entre ce que les joueurs téléchargent et ce qui tourne.

---

## Dépôts

| dépôt | contenu | visibilité |
|---|---|---|
| `StudioEchelon/harbor-mod` | mod Harbor, 1753 fichiers | privé |
| `StudioEchelon/donshot` | mod Don Shot, 333 fichiers | privé |
| `StudioEchelon/echelon-launchers` | launchers, catalogue, scripts de publication | — |

---

## Si ces identifiants fuitent

1. `ssh ubuntu@142.4.219.127` puis `passwd`
2. Retirer la clé publique compromise de `~/.ssh/authorized_keys`, en générer une neuve
3. Régénérer le token `gh` (GitHub → Settings → Developer settings → Tokens)
4. Passer les dépôts en privé s'ils ne le sont plus
