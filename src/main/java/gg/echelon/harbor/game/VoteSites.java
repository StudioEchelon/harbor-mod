package gg.echelon.harbor.game;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.util.SafeIO;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * CATALOGUE DES SITES DE VOTE — {@code config/harbor-votes.json}.
 *
 * <p>Généré au 1er lancement avec les gros listings francophones en
 * placeholder ; le patron n'a plus qu'à coller ses vraies URLs. Le fichier
 * pilote à la fois l'écran {@code /vote} (liste, délai, récompense) et le
 * traitement d'un vote entrant.
 *
 * <h2>Correspondance du {@code serviceName}</h2>
 * Le nom de service annoncé par Votifier est celui que le site a configuré
 * chez lui : on ne peut pas compter dessus au caractère près. La
 * correspondance est donc <b>tolérante</b> ({@link #match(String)}) :
 * normalisation (minuscules, suppression de tout ce qui n'est pas
 * alphanumérique) puis égalité sur l'id, sur le nom affiché, sur l'hôte de
 * l'URL, enfin inclusion dans un sens ou dans l'autre. Si rien ne colle, on
 * renvoie {@code null} et l'appelant applique la récompense PAR DÉFAUT :
 * <b>un vote n'est jamais perdu à cause d'une faute de frappe.</b>
 */
public final class VoteSites {

    /**
     * un site de listing.
     *
     * <p>{@code gold} = Or ({@link Gold}, monnaie de JEU). L'ancien champ
     * {@code coinz} du JSON a été RETIRÉ : un vote ne verse plus de monnaie
     * premium. La compatibilité ascendante est gérée dans {@link #load()}
     * (le fichier existant est relu puis réécrit au nouveau format).</p>
     */
    public record Site(String id, String name, String url, double cooldownHours,
                       long gold, int keys,
                       String verifyUrl, String verifyToken, String verifyMethod,
                       String verifyField, String verifyEquals, boolean verifyRaw,
                       String grantGroup, double grantHours) {

        /** forme courte : site SANS vérification à la demande (Votifier seul). */
        public Site(String id, String name, String url, double cooldownHours, long gold, int keys) {
            this(id, name, url, cooldownHours, gold, keys, "", "", "GET", "", "", false, "", 0d);
        }

        /** forme courte : site AVEC vérification à la demande, SANS grade temporaire. */
        public Site(String id, String name, String url, double cooldownHours, long gold, int keys,
                    String verifyUrl, String verifyToken, String verifyMethod,
                    String verifyField, String verifyEquals, boolean verifyRaw) {
            this(id, name, url, cooldownHours, gold, keys, verifyUrl, verifyToken, verifyMethod,
                    verifyField, verifyEquals, verifyRaw, "", 0d);
        }

        /** grade temporaire à octroyer en plus de l'or/des clés (vide/0 = aucun). */
        public boolean grantsGroup() { return grantGroup != null && !grantGroup.isBlank() && grantHours > 0; }
        public long grantMs() { return (long) (grantHours * 3_600_000d); }

        public long cooldownMs() { return (long) (cooldownHours * 3_600_000d); }

        /**
         * Ce site peut-il répondre au bouton « J'ai voté » ?
         *
         * <p>Il faut une URL <b>ET</b>, si l'URL contient {@code {token}}, un
         * token renseigné. Un gabarit livré sans token n'est donc JAMAIS appelé :
         * le joueur lit « vérification non disponible », pas une fausse panne.</p>
         */
        public boolean verifiable() {
            if (verifyUrl == null || verifyUrl.isBlank()) return false;
            if (verifyUrl.contains("{token}") && (verifyToken == null || verifyToken.isBlank())) return false;
            return true;
        }

        /** URL d'appel pour ce pseudo ({@code {player}} et {@code {token}} substitués). */
        public String verifyEndpoint(String player) {
            String enc;
            try {
                enc = java.net.URLEncoder.encode(player == null ? "" : player,
                        java.nio.charset.StandardCharsets.UTF_8);
            } catch (Exception e) { enc = ""; }
            return verifyUrl.replace("{player}", enc)
                    .replace("{token}", verifyToken == null ? "" : verifyToken.trim());
        }

        /** « POST » si la plateforme demande un POST pour réclamer, « GET » sinon. */
        public String method() {
            return verifyMethod != null && verifyMethod.equalsIgnoreCase("POST") ? "POST" : "GET";
        }

        /** la valeur lue correspond-elle à l'une des valeurs acceptées ? */
        public boolean accepts(String value) {
            if (value == null || verifyEquals == null || verifyEquals.isBlank()) return false;
            String v = value.trim();
            for (String want : verifyEquals.split(",")) {
                if (v.equalsIgnoreCase(want.trim())) return true;
            }
            return false;
        }

        /** libellé de récompense affiché à l'écran et dans le remerciement. */
        public String rewardLabel() {
            StringBuilder sb = new StringBuilder();
            if (keys > 0) sb.append("+").append(keys).append(keys > 1 ? " clés de vote" : " clé de vote");
            if (gold > 0) {
                if (sb.length() > 0) sb.append("  ·  ");
                sb.append("+").append(Gold.format(gold)).append(' ')
                        .append(Gold.SYMBOL).append(" Or");
            }
            if (grantsGroup()) {
                if (sb.length() > 0) sb.append("  ·  ");
                sb.append("grade ").append(grantGroup).append(' ').append(humanHours(grantHours));
            }
            return sb.length() == 0 ? "—" : sb.toString();
        }

        private static String humanHours(double h) {
            return h % 24d == 0 ? (long) (h / 24d) + "j" : (long) h + "h";
        }
    }

    /** récompense appliquée quand le {@code serviceName} n'est pas reconnu. */
    public static final Site FALLBACK =
            new Site("autre", "Site de vote", "", 24d, Votes.VOTE_GOLD, 1);

    private static final List<Site> SITES = new ArrayList<>();

    /**
     * PAGE DE VOTE DU SITE (« portail »). Vide par défaut.
     *
     * <p>Quand elle est renseignée ({@code portalUrl} dans
     * {@code config/harbor-votes.json}), l'écran {@code /vote} en jeu envoie le
     * joueur là — <b>une seule URL à maintenir</b> — au lieu d'ouvrir les quatre
     * listings un par un. L'écran continue d'afficher l'état par site (temps
     * restant, série, paliers) : c'est le <i>geste d'aller voter</i> qui part sur
     * le site, pas l'information.</p>
     *
     * <p>Vide ⇒ comportement historique : chaque ligne ouvre son listing. Aucune
     * régression pour un serveur qui n'a pas de site.</p>
     */
    private static String portalUrl = "";

    /** page de vote du site, ou chaîne vide si aucune n'est configurée. */
    public static String portalUrl() { return portalUrl; }

    private VoteSites() {}

    /** liste immuable en lecture — jamais {@code null}, jamais vide après {@link #load()}. */
    public static List<Site> all() { return List.copyOf(SITES); }

    public static Site byId(String id) {
        if (id == null) return null;
        for (Site s : SITES) if (s.id().equalsIgnoreCase(id)) return s;
        return null;
    }

    /**
     * ajoute un site, ou remplace l'entrée existante de même {@code id} (casse
     * ignorée) — persiste immédiatement dans {@code config/harbor-votes.json}.
     * Utilisé par {@code ShopApi} (panneau admin distant) : pas d'accès direct
     * à {@code SITES} depuis l'extérieur, cette méthode reste le seul point
     * d'entrée en écriture.
     */
    public static synchronized void addOrUpdate(Site site) {
        SITES.removeIf(s -> s.id().equalsIgnoreCase(site.id()));
        SITES.add(site);
        try {
            write(file(), SITES);
        } catch (Exception e) {
            Harbor.LOGGER.error("Harbor — Votes : écriture de {} impossible", file(), e);
        }
    }

    /** retire un site par id (casse ignorée). {@code true} si un site a été retiré. */
    public static synchronized boolean remove(String id) {
        boolean removed = id != null && SITES.removeIf(s -> s.id().equalsIgnoreCase(id));
        if (removed) {
            try {
                write(file(), SITES);
            } catch (Exception e) {
                Harbor.LOGGER.error("Harbor — Votes : écriture de {} impossible", file(), e);
            }
        }
        return removed;
    }

    /** catalogue courant sérialisé (même forme que le fichier), pour le panneau admin distant. */
    public static synchronized String toJsonArray() {
        JsonArray arr = new JsonArray();
        for (Site s : SITES) arr.add(siteToJson(s));
        return arr.toString();
    }

    // ── correspondance tolérante ────────────────────────────────────────

    private static String norm(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = Character.toLowerCase(s.charAt(i));
            if (c >= 'a' && c <= 'z' || c >= '0' && c <= '9') b.append(c);
        }
        return b.toString();
    }

    private static String host(String url) {
        try {
            String h = java.net.URI.create(url).getHost();
            return h == null ? "" : h;
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * retrouve le site correspondant à un {@code serviceName} Votifier.
     *
     * @return le site, ou {@code null} si aucun ne colle (→ récompense par défaut)
     */
    public static Site match(String serviceName) {
        String n = norm(serviceName);
        if (n.isEmpty()) return null;
        // 1) égalité stricte (après normalisation) sur id / nom / hôte
        for (Site s : SITES) {
            if (n.equals(norm(s.id())) || n.equals(norm(s.name())) || n.equals(norm(host(s.url()))))
                return s;
        }
        // 2) inclusion dans un sens ou dans l'autre (« topserveurs » ↔ « topserveursnet »)
        for (Site s : SITES) {
            String id = norm(s.id()), nm = norm(s.name()), hs = norm(host(s.url()));
            if (!id.isEmpty() && (n.contains(id) || id.contains(n))) return s;
            if (!hs.isEmpty() && (n.contains(hs) || hs.contains(n))) return s;
            if (!nm.isEmpty() && (n.contains(nm) || nm.contains(n))) return s;
        }
        return null;
    }

    // ── chargement / génération ─────────────────────────────────────────

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("harbor-votes.json");
    }

    /** charge (ou crée) {@code config/harbor-votes.json}. */
    public static void load() {
        SITES.clear();
        Path f = file();
        JsonObject root = null;
        try {
            if (!Files.exists(f)) {
                writeDefault(f);
                Harbor.LOGGER.info("Harbor — Votes : catalogue de sites généré dans {} (à personnaliser).", f);
            }
            root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Exception e) {
            Harbor.LOGGER.error("Harbor — Votes : lecture de {} impossible", f, e);
        }

        boolean legacy = false;
        if (root != null) {
            // page de vote du site — absente d'un fichier d'avant cette version :
            // on la laisse vide et RIEN ne change (les lignes ouvrent les listings).
            // Bloc indépendant du parsing du tableau « sites » ci-dessous : un champ
            // « portalUrl » mal typé ne doit PAS faire perdre tout le catalogue.
            try {
                portalUrl = str(root, "portalUrl");
            } catch (Exception e) {
                Harbor.LOGGER.warn("Harbor — Votes : « portalUrl » illisible dans {}, ignoré.", f);
            }
            legacy = !root.has("portalUrl");

            // fichier écrit AVANT la vérification à la demande : on le réécrira à
            // l'identique + les nouveaux champs VIDES et leurs explications, pour
            // que le patron les découvre sans avoir à lire la doc. Aucune valeur
            // existante n'est touchée.
            try {
                JsonArray arr = root.has("sites") ? root.getAsJsonArray("sites") : new JsonArray();
                for (var el : arr) {
                    try {
                        JsonObject o = el.getAsJsonObject();
                        String id = str(o, "id");
                        if (id.isEmpty()) continue;
                        // MIGRATION : le champ « coinz » d'avant (monnaie premium) n'a
                        // plus cours. On ne convertit PAS sa valeur (50 CoinZ ≠ 50 Or,
                        // ce serait un barème inventé) : on retombe sur le barème Or par
                        // défaut et on réécrit le fichier au nouveau format. Un serveur
                        // qui a déjà son JSON ne casse pas, il est simplement migré.
                        if (!o.has("gold") && o.has("coinz")) legacy = true;
                        SITES.add(new Site(
                                id,
                                str(o, "name").isEmpty() ? id : str(o, "name"),
                                str(o, "url"),
                                // borné à 0 minimum : une valeur négative désactiverait
                                // l'anti-doublon pour ce site (farming illimité).
                                Math.max(0d, o.has("cooldownHours") ? o.get("cooldownHours").getAsDouble() : 24d),
                                o.has("gold") ? o.get("gold").getAsLong() : Votes.VOTE_GOLD,
                                o.has("keys") ? o.get("keys").getAsInt() : 1,
                                // ── vérification à la demande : TOUS OPTIONNELS ──
                                // absents = site sans vérification (Votifier seul).
                                str(o, "verifyUrl"),
                                str(o, "verifyToken"),
                                str(o, "verifyMethod"),
                                str(o, "verifyField"),
                                str(o, "verifyEquals"),
                                o.has("verifyRaw") && o.get("verifyRaw").getAsBoolean(),
                                // ── grade temporaire optionnel (ex. récompense TikTok) ──
                                str(o, "grantGroup"),
                                o.has("grantHours") ? o.get("grantHours").getAsDouble() : 0d));
                    } catch (Exception bad) {
                        Harbor.LOGGER.warn("Harbor — Votes : entrée de site illisible, ignorée.");
                    }
                }
            } catch (Exception e) {
                Harbor.LOGGER.error("Harbor — Votes : lecture du tableau « sites » de {} impossible", f, e);
            }

            if (legacy && !SITES.isEmpty()) {
                try {
                    write(f, SITES);
                    Harbor.LOGGER.warn("Harbor — Votes : {} mis à jour (champs de vérification à la "
                            + "demande ajoutés, vides ; « portalUrl » ajouté, vide). Aucune valeur "
                            + "existante modifiée.", f);
                } catch (Exception e) {
                    Harbor.LOGGER.error("Harbor — Votes : réécriture de {} impossible", f, e);
                }
            }
        }
        if (SITES.isEmpty()) {
            // jamais de liste vide : l'écran /vote doit toujours montrer quelque chose
            SITES.addAll(defaults());
            Harbor.LOGGER.warn("Harbor — Votes : aucun site valide dans la config, catalogue par défaut utilisé.");
        }
        Harbor.LOGGER.info("Harbor — Votes : {} site(s) de listing chargé(s).", SITES.size());
    }

    /**
     * Les VRAIS listings de Harbor (URLs fournies par le patron).
     *
     * <p>Le {@code id} sert de point d'ancrage au {@code serviceName} annoncé par
     * le site dans le paquet Votifier. La correspondance de {@link #match} est
     * tolérante (casse, ponctuation, inclusion croisée, hôte de l'URL), donc un
     * site qui s'annonce « Top-Serveurs.net », « top-serveurs » ou « TopServeurs »
     * retombe sur la même entrée. Un service inconnu est <b>quand même</b>
     * récompensé via {@code FALLBACK} : on ne perd jamais un vote.
     *
     * <p>⚠️ Les {@code cooldownHours} reflètent le délai usuel de chaque plateforme
     * mais ne font PAS autorité : chaque site impose le sien et peut le changer.
     * À confronter au vrai délai affiché sur la page de vote, sinon le joueur voit
     * « disponible » alors que le site refusera encore son vote.
     */
    private static List<Site> defaults() {
        return List.of(
                // ── Top-Serveurs.net ────────────────────────────────────────
                // Gabarit tiré de la doc PUBLIQUE https://api.top-serveurs.net/documentation
                // (endpoint /v1/votes/claim-username). On utilise CLAIM et non CHECK :
                // claim marque le vote comme réclamé CHEZ EUX (claimed : 0=aucun vote,
                // 1=réclamable, 2=déjà réclamé), donc même si notre fenêtre anti-doublon
                // et la leur (2 h) se désynchronisaient, un vote ne peut pas payer deux fois.
                // ⚠️ verifyToken VIDE : tant que le patron n'a pas collé sa « Token de Votes »
                // (page d'administration de son serveur sur Top-Serveurs), AUCUN appel n'est
                // émis et le bouton répond « vérification non disponible ».
                new Site("top-serveurs", "Top-Serveurs.net",
                        "https://top-serveurs.net/minecraft/harbormc", 1.5d, Votes.VOTE_GOLD, 1,
                        "https://api.top-serveurs.net/v1/votes/claim-username"
                                + "?server_token={token}&playername={player}&standard_http_code=1",
                        "", "GET", "claimed", "1", false),

                // ── Serveur-Prive.net ───────────────────────────────────────
                // PAS de vérification par pseudo. Leur API de votes s'interroge par
                // ADRESSE IP (/api/v1/servers/{token}/votes/{ip}) ou par jeton OTP.
                // L'IP dont dispose le serveur de jeu est celle du CLIENT MINECRAFT,
                // pas celle du NAVIGATEUR qui a voté : les deux diffèrent souvent
                // (mobile, NAT, VPN). On ne devine pas → champs vides, Votifier seul.
                new Site("serveur-prive", "Serveur-Prive.net",
                        "https://serveur-prive.net/minecraft/harbormc", 1.5d, Votes.VOTE_GOLD, 1),

                // ── Serveur-Minecraft-Vote.fr ───────────────────────────────
                // Même situation : /api/v1/servers/{id}/vote/{ip}, clé de recherche = IP.
                // Leur propre documentation renvoie explicitement vers Votifier pour
                // les récompenses en jeu. Champs vides.
                new Site("serveur-minecraft-vote", "Serveur-Minecraft-Vote.fr",
                        "https://serveur-minecraft-vote.fr/serveur/2746/voter", 1.5d, Votes.VOTE_GOLD, 1),

                // ── Minecraft-MP.com ────────────────────────────────────────
                // Gabarit tiré de la doc PUBLIQUE https://minecraft-mp.com/help/api/
                // POST ?action=post&object=votes&element=claim → corps BRUT « 0 » ou « 1 »
                // (1 = le vote vient d'être réclamé, 0 = pas de vote OU déjà réclamé).
                // Réclamation côté plateforme, donc pas de double paiement possible.
                // ⚠️ verifyToken VIDE : « Server API Key » à récupérer dans l'espace
                // d'administration du serveur sur Minecraft-MP.
                new Site("minecraft-mp", "Minecraft-MP.com",
                        "https://minecraft-mp.com/server-s361096", 24d, Votes.VOTE_GOLD, 1,
                        "https://minecraft-mp.com/api/?action=post&object=votes&element=claim"
                                + "&key={token}&username={player}",
                        "", "POST", "", "1", true));
    }

    private static void writeDefault(Path f) throws Exception { write(f, defaults()); }

    /** (ré)écrit le catalogue au format courant — sert aussi à la migration. */
    private static void write(Path f, List<Site> sites) throws Exception {
        JsonObject root = new JsonObject();
        root.addProperty("_note", "Sites de listing. 'id' doit ressembler au serviceName envoyé par "
                + "le site via Votifier (correspondance tolérante : casse et ponctuation ignorées). "
                + "'cooldownHours' = délai imposé par le site entre deux votes. "
                + "'gold' = Or (monnaie de JEU) versé par vote — les votes ne donnent JAMAIS de "
                + "CoinZ, qui sont la monnaie premium achetée sur la boutique. "
                + "Un serviceName inconnu est quand même récompensé (valeurs par défaut). "
                + "'grantGroup'/'grantHours' (optionnels) : octroie EN PLUS un grade temporaire "
                + "(via Perms.shopGrant, le groupe doit déjà exister) pour grantHours heures. "
                + "Vide/0 = aucun octroi.");
        root.addProperty("_portalUrl", "Page /vote du site (ex. https://studioechelon.fr/vote). "
                + "Renseignée, l'écran /vote en jeu envoie le joueur LÀ au lieu d'ouvrir les "
                + "listings un par un — une seule URL à maintenir. Vide = comportement "
                + "historique (chaque ligne ouvre son listing).");
        root.addProperty("_verification", "Bouton « J'ai vote » : vérification à la demande auprès "
                + "du listing. TOUS les champs verify* sont OPTIONNELS — vides, le site n'est pas "
                + "vérifiable et Votifier reste son seul canal (aucune erreur affichée). "
                + "verifyUrl : URL de l'API, gabarits {player} (pseudo, encodé) et {token}. "
                + "verifyToken : clé/token du serveur, à récupérer dans l'espace d'administration "
                + "de TON serveur sur la plateforme (Top-Serveurs : « Token de Votes » ; "
                + "Minecraft-MP : « Server API Key »). TANT QUE LE TOKEN EST VIDE, AUCUN APPEL "
                + "N'EST FAIT. verifyMethod : GET (défaut) ou POST. verifyField : chemin JSON "
                + "pointé vers la valeur à lire (ex. « claimed », « data.voted ») — vide + "
                + "verifyRaw=true si la réponse est une valeur brute et non du JSON. "
                + "verifyEquals : valeurs séparées par des virgules qui signifient « a voté ». "
                + "PRÉFÉRER TOUJOURS un endpoint de type « claim » (qui marque le vote comme "
                + "réclamé chez la plateforme) à un simple « check » : c'est la garantie qu'un "
                + "même vote ne peut pas être payé deux fois si les fenêtres se désynchronisent. "
                + "Serveur-Prive.net et Serveur-Minecraft-Vote.fr n'offrent PAS de recherche par "
                + "pseudo (leur API se questionne par adresse IP du navigateur) : laissés vides "
                + "exprès, ne rien inventer ici.");
        root.addProperty("portalUrl", portalUrl == null ? "" : portalUrl);
        JsonArray arr = new JsonArray();
        for (Site s : sites) arr.add(siteToJson(s));
        root.add("sites", arr);
        SafeIO.writeString(f, root.toString());
    }

    private static JsonObject siteToJson(Site s) {
        JsonObject o = new JsonObject();
        o.addProperty("id", s.id());
        o.addProperty("name", s.name());
        o.addProperty("url", s.url());
        o.addProperty("cooldownHours", s.cooldownHours());
        o.addProperty("gold", s.gold());
        o.addProperty("keys", s.keys());
        o.addProperty("verifyUrl", s.verifyUrl() == null ? "" : s.verifyUrl());
        o.addProperty("verifyToken", s.verifyToken() == null ? "" : s.verifyToken());
        o.addProperty("verifyMethod", s.method());
        o.addProperty("verifyField", s.verifyField() == null ? "" : s.verifyField());
        o.addProperty("verifyEquals", s.verifyEquals() == null ? "" : s.verifyEquals());
        o.addProperty("verifyRaw", s.verifyRaw());
        o.addProperty("grantGroup", s.grantGroup() == null ? "" : s.grantGroup());
        o.addProperty("grantHours", s.grantHours());
        return o;
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : "";
    }
}
