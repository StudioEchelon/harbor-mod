package gg.echelon.harbor.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.util.Identifier;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Résolution des skins Harbor : {@code p:<pseudo>} (skin d'un compte premium)
 * ou {@code u:<url>} (PNG externe, NovaSkin/MineSkin…), éventuellement TEINTÉ.
 *
 * <p>Tout est asynchrone : {@link #resolve} rend {@code null} tant que l'image
 * n'est pas prête, et le rendu retombe alors sur le skin d'origine — jamais de
 * blocage du fil de rendu pour une requête réseau.</p>
 *
 * <p>Le résultat est mis en cache par couple (spec, teinte) : deux joueurs qui
 * choisissent le même skin ne le téléchargent qu'une fois.</p>
 */
public final class HarborSkins {

    /**
     * Hôtes autorisés pour {@code u:}. Le choix d'un joueur est diffusé à TOUS
     * les clients, qui téléchargent l'URL automatiquement : sans liste blanche,
     * n'importe qui ferait appeler l'adresse de son choix par tout le serveur
     * (collecte d'IP, charge arbitraire). Le serveur applique la même liste —
     * celle-ci n'est qu'un second verrou côté client.
     */
    private static final Set<String> HOSTS = Set.of(
            "textures.minecraft.net", "minecraft.novaskin.me", "novaskin.me",
            "mineskin.org", "api.mineskin.org", "s.namemc.com",
            "crafatar.com", "minotar.net");

    /** un skin fait ~1-6 Ko ; au-delà de 512 Ko ce n'est pas un skin. */
    private static final int MAX_BYTES = 512 * 1024;

    private static final ExecutorService POOL = Executors.newFixedThreadPool(2, r -> {
        Thread th = new Thread(r, "harbor-skins");
        th.setDaemon(true);
        return th;
    });

    /** clé « spec|teinte » → texture prête (ou absente si échec/en cours). */
    private static final Map<String, Identifier> READY = new ConcurrentHashMap<>();
    private static final Set<String> PENDING = ConcurrentHashMap.newKeySet();
    private static final Set<String> FAILED = ConcurrentHashMap.newKeySet();

    private HarborSkins() {}

    /**
     * @return la texture à utiliser, ou {@code null} si elle n'est pas encore
     *         disponible (le rendu garde alors le skin Mojang).
     */
    public static Identifier resolve(String spec, int tint) {
        if (spec == null || spec.isEmpty()) return null;
        String key = spec + "|" + tint;
        Identifier done = READY.get(key);
        if (done != null) return done;
        if (FAILED.contains(key) || !PENDING.add(key)) return null;
        POOL.submit(() -> fetch(key, spec, tint));
        return null;
    }

    // ── chargement (hors fil de rendu) ────────────────────────────────────

    private static void fetch(String key, String spec, int tint) {
        try {
            byte[] png;
            if (spec.startsWith("p:")) {
                png = download(premiumSkinUrl(spec.substring(2)));
            } else if (spec.startsWith("u:")) {
                png = download(spec.substring(2));
            } else {
                throw new IllegalArgumentException("préfixe inconnu");
            }
            NativeImage img = NativeImage.read(new ByteArrayInputStream(png));
            if (tint != 0) applyTint(img, tint);

            // l'enregistrement d'une texture DOIT se faire sur le fil de rendu
            MinecraftClient mc = MinecraftClient.getInstance();
            mc.execute(() -> {
                try {
                    Identifier id = Identifier.of("harbor",
                            "skin/" + Integer.toHexString(key.hashCode() & 0x7FFFFFFF));
                    mc.getTextureManager().registerTexture(id, new NativeImageBackedTexture(img));
                    READY.put(key, id);
                    gg.echelon.harbor.Harbor.LOGGER.info("[skin] prêt : {}", key);
                } catch (Exception ex) {
                    img.close();
                    FAILED.add(key);
                    gg.echelon.harbor.Harbor.LOGGER.error("[skin] enregistrement raté : " + key, ex);
                } finally {
                    PENDING.remove(key);
                }
            });
        } catch (Exception ex) {
            FAILED.add(key);
            PENDING.remove(key);
            // silence = diagnostic impossible : c'est ici qu'échouent l'API
            // Mojang (pseudo inexistant) et les hôtes refusés.
            gg.echelon.harbor.Harbor.LOGGER.error("[skin] échec {} : {}", key, String.valueOf(ex));
        }
    }

    /** pseudo premium → URL de sa texture, via l'API Mojang (2 requêtes). */
    private static String premiumSkinUrl(String name) throws Exception {
        if (!name.matches("[A-Za-z0-9_]{1,16}")) throw new IllegalArgumentException("pseudo");
        JsonObject a = json("https://api.mojang.com/users/profiles/minecraft/" + name);
        String uuid = a.get("id").getAsString();
        JsonObject b = json("https://sessionserver.mojang.com/session/minecraft/profile/" + uuid);
        for (var el : b.getAsJsonArray("properties")) {
            JsonObject p = el.getAsJsonObject();
            if (!"textures".equals(p.get("name").getAsString())) continue;
            String decoded = new String(Base64.getDecoder().decode(p.get("value").getAsString()),
                    StandardCharsets.UTF_8);
            return JsonParser.parseString(decoded).getAsJsonObject()
                    .getAsJsonObject("textures").getAsJsonObject("SKIN")
                    .get("url").getAsString();
        }
        throw new IllegalStateException("pas de texture");
    }

    private static JsonObject json(String url) throws Exception {
        try (InputStream in = open(url)) {
            return JsonParser.parseReader(
                    new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static byte[] download(String url) throws Exception {
        try (InputStream in = open(url)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n, total = 0;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > MAX_BYTES) throw new IllegalStateException("trop gros");
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    private static InputStream open(String url) throws Exception {
        URI uri = URI.create(url);
        if (!"https".equalsIgnoreCase(uri.getScheme())) throw new IllegalArgumentException("https requis");
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        boolean mojang = host.equals("api.mojang.com") || host.equals("sessionserver.mojang.com");
        if (!mojang && !HOSTS.contains(host)) throw new IllegalArgumentException("hôte refusé : " + host);
        HttpURLConnection c = (HttpURLConnection) uri.toURL().openConnection();
        c.setConnectTimeout(6000);
        c.setReadTimeout(8000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "harbor-mod");
        return c.getInputStream();
    }

    // ── teinte ────────────────────────────────────────────────────────────

    /**
     * Teinte le skin en place. On repasse par la LUMINANCE puis on la rejoue
     * sur une rampe sombre→claire de la couleur cible, mixée à 55 % avec
     * l'original : un remplacement pur effacerait les détails du skin (yeux,
     * ombres), un simple multiply écraserait les hautes lumières.
     *
     * <p>NativeImage stocke en ABGR (0xAABBGGRR), pas en ARGB.</p>
     */
    private static void applyTint(NativeImage img, int tint) {
        final float MIX = 0.55f;
        int tr = (tint >> 16) & 0xFF, tg = (tint >> 8) & 0xFF, tb = tint & 0xFF;
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                int c = img.getColor(x, y);
                int a = (c >>> 24) & 0xFF;
                if (a == 0) continue;
                int r = c & 0xFF, g = (c >> 8) & 0xFF, b = (c >> 16) & 0xFF;
                float l = (0.299f * r + 0.587f * g + 0.114f * b) / 255f;
                int nr = (int) (r * (1 - MIX) + (tr * l) * MIX);
                int ng = (int) (g * (1 - MIX) + (tg * l) * MIX);
                int nb = (int) (b * (1 - MIX) + (tb * l) * MIX);
                img.setColor(x, y, (a << 24) | (clamp(nb) << 16) | (clamp(ng) << 8) | clamp(nr));
            }
        }
    }

    private static int clamp(int v) { return v < 0 ? 0 : Math.min(v, 255); }
}
