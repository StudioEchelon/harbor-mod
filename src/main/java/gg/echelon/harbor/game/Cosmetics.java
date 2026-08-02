package gg.echelon.harbor.game;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.network.CosmeticActionPayload;
import gg.echelon.harbor.network.CosmeticEquipPayload;
import gg.echelon.harbor.network.CosmeticsDataPayload;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.WorldSavePath;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.literal;
import gg.echelon.harbor.util.SafeIO;

/**
 * COSMÉTIQUES Harbor — catalogue, déblocage (achat CoinZ), équipement et
 * synchronisation multijoueur. Rien de fonctionnel, PURE apparence :
 * chapeaux par-dessus l'armure et capes.
 *
 * <p>Les effets de radeau (particule / drapeau / teinte) ont été RETIRÉS avec
 * l'entité du radeau : plus de renderer, donc plus rien à vendre. Les ids
 * correspondants encore présents dans une sauvegarde sont ignorés au
 * chargement (voir {@link #load()}).
 *
 * <p>Architecture (gabarits {@link Emotes} + {@link CoinZ} + {@link Homes}) :
 * <ul>
 *   <li>{@link #CATALOG} — statique, LU AUSSI PAR LE CLIENT (même classpath),
 *       donc les payloads ne transportent QUE l'état (débloqués/équipés/solde).</li>
 *   <li>Un cosmétique occupe un {@link Slot} : un seul actif par slot.</li>
 *   <li>{@link CosmeticEquipPayload} diffusé à tous → rendu visible par autrui,
 *       poussé au join, et l'état de tous poussé à un nouveau connecté.</li>
 *   <li>Persistance JSON par UUID dans {@code harbor_cosmetics.json}.</li>
 * </ul>
 */
public final class Cosmetics {

    // ── modèle de données ──────────────────────────────────────────────

    /** onglet d'affichage dans l'écran. */
    public enum Category { PLAYER, ARMOR, ITEM }

    /** nature du rendu (pilote la branche de dessin côté client). */
    public enum Type { MODEL, TEXTURE }

    /** emplacement logique : un seul cosmétique actif par slot. */
    public enum Slot { HAT, CAPE }

    public static final int SLOT_COUNT = Slot.values().length;

    /**
     * Une entrée du catalogue.
     * @param color couleur ARGB de rendu (cubes/particules/teinte) — pas de texture externe requise.
     * @param price prix en CoinZ (0 = offert / débloqué d'office).
     * @param minRank rang minimum requis pour ACHETER (0 = aucun), cf. {@link Ranks#rankIdx}.
     * @param texture identifiant de texture (ex. {@code harbor:textures/cape/cape_royal.png}) pour les capes
     *                rendues avec le VRAI rig de cape vanilla ; {@code null} pour les autres types.
     */
    public record Cosmetic(String id, Category category, Type type, Slot slot,
                           int color, long price, int minRank, String texture) {
        /** clé i18n du nom lisible. */
        public String nameKey() { return "harbor.cosmetic." + id; }
    }

    public static final List<Cosmetic> CATALOG = new ArrayList<>();
    private static final Map<String, Cosmetic> BY_ID = new HashMap<>();

    private static void add(String id, Category cat, Type type, Slot slot, int color, long price, int minRank) {
        add(id, cat, type, slot, color, price, minRank, null);
    }

    private static void add(String id, Category cat, Type type, Slot slot, int color, long price, int minRank, String texture) {
        Cosmetic c = new Cosmetic(id, cat, type, slot, color, price, minRank, texture);
        CATALOG.add(c);
        BY_ID.put(id, c);
    }

    static {
        // ── JOUEUR : chapeaux (modèle cubes, ancré sur la tête, PAR-DESSUS l'armure)
        add("straw_hat", Category.PLAYER, Type.MODEL, Slot.HAT, 0xFFD9B44A, 300, 0);
        add("tricorne", Category.PLAYER, Type.MODEL, Slot.HAT, 0xFF2B2016, 900, 0);
        add("crown", Category.PLAYER, Type.MODEL, Slot.HAT, 0xFFF2C838, 3000, 1); // premium (rang ≥ 1)

        // ── ARMURE : capes (VRAI rig de cape vanilla — même géométrie/physique de
        //    balancement que la cape Minecraft, PAR-DESSUS l'armure). Rendu via un
        //    ModelPart maison (CapeCosmeticFeature) : la texture n'est plus limitée
        //    au 64×32 vanilla — cape_crimson/royal/echelon/mecene restent en 64×32
        //    (à régénérer en HD un jour), les nouvelles sont en 512×256 (face 80×128).
        add("cape_crimson", Category.ARMOR, Type.TEXTURE, Slot.CAPE, 0xFFB02A2A, 800, 0, "harbor:textures/cape/cape_crimson.png");
        add("cape_royal", Category.ARMOR, Type.TEXTURE, Slot.CAPE, 0xFF3550C8, 2400, 1, "harbor:textures/cape/cape_royal.png"); // premium
        add("cape_echelon", Category.ARMOR, Type.TEXTURE, Slot.CAPE, 0xFF312E81, 1800, 0, "harbor:textures/cape/cape_echelon.png"); // couleurs Echelon
        // Cape du Mécène : NON ACHETABLE (prix 0 + rang max), elle ne s'obtient
        // qu'en récompense du lucky block Nitro (cf. NitroLucky issues 0 et 2).
        // Le nom évite « Nitro » : la marque Discord n'entre pas dans le monde.
        add("cape_mecene", Category.ARMOR, Type.TEXTURE, Slot.CAPE, 0xFF8B49A5, 0, 99, "harbor:textures/cape/cape_mecene.png");

        // Nouvelles capes HD (designs fournis, juillet 2026) — prix provisoires, à confirmer.
        add("cape_serrure", Category.ARMOR, Type.TEXTURE, Slot.CAPE, 0xFFE0A526, 1200, 0, "harbor:textures/cape/cape_serrure.png");
        add("cape_brume", Category.ARMOR, Type.TEXTURE, Slot.CAPE, 0xFF4FAF87, 1000, 0, "harbor:textures/cape/cape_brume.png");
        add("cape_loto_marque", Category.ARMOR, Type.TEXTURE, Slot.CAPE, 0xFF3A5FC2, 1500, 0, "harbor:textures/cape/cape_loto_marque.png");

    }

    public static Cosmetic byId(String id) { return id == null ? null : BY_ID.get(id); }

    // ── état par joueur ────────────────────────────────────────────────

    private static final class State {
        final List<String> unlocked = new ArrayList<>();
        /** id équipé par slot (indexé sur Slot.ordinal), null = rien. */
        final String[] equipped = new String[SLOT_COUNT];
    }

    private static final Map<UUID, State> STATES = new HashMap<>();
    private static MinecraftServer server;

    private Cosmetics() {}

    private static State state(UUID id) {
        return STATES.computeIfAbsent(id, k -> new State());
    }

    /** nombre de cosmétiques débloqués — accès externe (Achievements). */
    public static int unlockedCount(UUID id) {
        State st = STATES.get(id);
        return st == null ? 0 : st.unlocked.size();
    }

    // ── init / réseau ──────────────────────────────────────────────────

    public static void init() {
        PayloadTypeRegistry.playS2C().register(CosmeticsDataPayload.ID, CosmeticsDataPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(CosmeticEquipPayload.ID, CosmeticEquipPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(CosmeticActionPayload.ID, CosmeticActionPayload.CODEC);

        ServerPlayNetworking.registerGlobalReceiver(CosmeticActionPayload.ID,
                (payload, ctx) -> ctx.server().execute(() ->
                        action(ctx.player(), payload.op(), payload.id())));

        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> save());

        // au join : pousse l'état de TOUS les connectés au nouveau venu, puis
        // diffuse l'état du nouveau venu à tout le monde (gabarit broadcastRaft).
        ServerPlayConnectionEvents.JOIN.register((handler, sender, srv) -> {
            ServerPlayerEntity joined = handler.getPlayer();
            for (ServerPlayerEntity other : PlayerLookup.all(srv)) {
                ServerPlayNetworking.send(joined, equipPayload(other.getUuid()));
            }
            broadcastEquip(joined.getUuid());
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> {
            dispatcher.register(literal("cosmetics").executes(c -> open(c.getSource().getPlayer())));
            dispatcher.register(literal("cosmetiques").executes(c -> open(c.getSource().getPlayer())));
        });
    }

    // ── ouverture de l'écran ───────────────────────────────────────────

    private static int open(ServerPlayerEntity pl) {
        if (pl != null) sendData(pl);
        return 1;
    }

    /** envoie l'état complet au joueur (déblocages + équipés + solde CoinZ). */
    public static void sendData(ServerPlayerEntity pl) {
        State st = state(pl.getUuid());
        List<String> unlocked = new ArrayList<>(st.unlocked);
        String[] eq = new String[SLOT_COUNT];
        System.arraycopy(st.equipped, 0, eq, 0, SLOT_COUNT);
        ServerPlayNetworking.send(pl, new CosmeticsDataPayload(unlocked, eq, CoinZ.balance(pl.getUuid())));
    }

    private static CosmeticEquipPayload equipPayload(UUID id) {
        State st = state(id);
        String[] eq = new String[SLOT_COUNT];
        System.arraycopy(st.equipped, 0, eq, 0, SLOT_COUNT);
        return new CosmeticEquipPayload(id, eq);
    }

    /** diffuse les cosmétiques équipés d'un joueur à tous les connectés (rendu par autrui). */
    private static void broadcastEquip(UUID id) {
        if (server == null) return;
        CosmeticEquipPayload out = equipPayload(id);
        for (ServerPlayerEntity to : PlayerLookup.all(server)) ServerPlayNetworking.send(to, out);
    }

    // ── actions C2S : 0 acheter · 1 équiper · 2 déséquiper ─────────────

    public static void action(ServerPlayerEntity pl, byte op, String id) {
        Cosmetic c = byId(id);
        if (c == null && op != 2) return;
        State st = state(pl.getUuid());
        switch (op) {
            case 0 -> buy(pl, st, c);
            case 1 -> equip(pl, st, c);
            case 2 -> unequip(pl, st, id);
        }
    }

    /** déblocage GRATUIT (récompense de métier/succès) — idempotent, ignore rang et prix. */
    public static void grant(ServerPlayerEntity pl, String id) {
        Cosmetic c = byId(id);
        if (c == null) return;
        State st = state(pl.getUuid());
        if (!st.unlocked.add(c.id())) return;   // déjà possédé
        save();
        sendData(pl);
    }

    private static void buy(ServerPlayerEntity pl, State st, Cosmetic c) {
        if (st.unlocked.contains(c.id())) return;   // déjà possédé
        if (Ranks.rankIdx(pl.getUuid()) < c.minRank()) {
            Notices.toast(pl, "🔒", "toast.harbor.cosmetics.rank", Notices.RED);
            return;
        }
        if (c.price() > 0 && !CoinZ.trySpend(pl.getUuid(), c.price())) {
            Notices.toast(pl, "⛃", "toast.harbor.cosmetics.poor", Notices.RED);
            return;
        }
        if (c.price() > 0) CoinZ.flushNow();   // argent réel : durabilité immédiate
        st.unlocked.add(c.id());
        save();
        Notices.toast(pl, "✔", "toast.harbor.cosmetics.bought", Notices.GOLD);
        sendData(pl);   // rafraîchit l'écran (nouveau solde + déblocage)
    }

    /** déblocage OFFERT par code (récompense de battlepass) : pas de débit
     *  CoinZ, pas de condition de rang. No-op si déjà possédé / id inconnu. */
    public static void unlock(ServerPlayerEntity pl, String id) {
        Cosmetic c = byId(id);
        if (pl == null || c == null) return;
        State st = state(pl.getUuid());
        if (st.unlocked.contains(c.id())) return;
        st.unlocked.add(c.id());
        save();
        Notices.toast(pl, "✔", "toast.harbor.cosmetics.bought", Notices.GOLD);
        sendData(pl);
    }

    private static void equip(ServerPlayerEntity pl, State st, Cosmetic c) {
        if (!st.unlocked.contains(c.id())) return;   // pas possédé → on ignore
        st.equipped[c.slot().ordinal()] = c.id();
        save();
        sendData(pl);
        broadcastEquip(pl.getUuid());
    }

    private static void unequip(ServerPlayerEntity pl, State st, String id) {
        Cosmetic c = byId(id);
        boolean changed = false;
        if (c != null) {
            if (id.equals(st.equipped[c.slot().ordinal()])) { st.equipped[c.slot().ordinal()] = null; changed = true; }
        } else {
            // id inconnu : on tente de le retirer de tous les slots
            for (int i = 0; i < SLOT_COUNT; i++) {
                if (id != null && id.equals(st.equipped[i])) { st.equipped[i] = null; changed = true; }
            }
        }
        if (changed) {
            save();
            sendData(pl);
            broadcastEquip(pl.getUuid());
        }
    }

    // ── persistance JSON (gabarit CoinZ / Homes) ───────────────────────

    private static Path file() {
        return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_cosmetics.json");
    }

    private static void save() {
        if (server == null) return;
        JsonObject root = new JsonObject();
        for (var e : STATES.entrySet()) {
            State st = e.getValue();
            if (st.unlocked.isEmpty() && allNull(st.equipped)) continue;
            JsonObject o = new JsonObject();
            JsonArray un = new JsonArray();
            for (String s : st.unlocked) un.add(s);
            o.add("unlocked", un);
            JsonObject eq = new JsonObject();
            for (Slot s : Slot.values()) {
                String v = st.equipped[s.ordinal()];
                if (v != null) eq.addProperty(s.name(), v);
            }
            o.add("equipped", eq);
            root.add(e.getKey().toString(), o);
        }
        try {
            SafeIO.writeString(file(), root.toString());
        } catch (Exception e) {
            Harbor.LOGGER.error("Sauvegarde cosmétiques impossible", e);
        }
    }

    private static boolean allNull(String[] a) {
        for (String s : a) if (s != null) return false;
        return true;
    }

    private static void load() {
        STATES.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            int dropped = 0;
            for (var e : root.entrySet()) {
                // une entrée corrompue ne doit pas faire tomber les autres profils.
                try {
                    State st = new State();
                    JsonObject o = e.getValue().getAsJsonObject();
                    if (o.has("unlocked")) for (var el : o.getAsJsonArray("unlocked")) {
                        String id = el.getAsString();
                        // ids retirés du catalogue (ex. cosmétiques de radeau) : ignorés.
                        if (BY_ID.containsKey(id)) st.unlocked.add(id);
                        else dropped++;
                    }
                    if (o.has("equipped")) {
                        JsonObject eq = o.getAsJsonObject("equipped");
                        // on itère sur les slots ENCORE déclarés : un slot disparu
                        // (RAFT_PARTICLE/RAFT_FLAG/RAFT_TINT) n'est jamais relu.
                        for (Slot s : Slot.values()) {
                            if (eq.has(s.name())) {
                                String id = eq.get(s.name()).getAsString();
                                if (BY_ID.containsKey(id)) st.equipped[s.ordinal()] = id;
                                else dropped++;
                            }
                        }
                    }
                    STATES.put(UUID.fromString(e.getKey()), st);
                } catch (Exception bad) {
                    Harbor.LOGGER.warn("Harbor — cosmétiques : entrée illisible ignorée ({}) : {}",
                            e.getKey(), bad.toString());
                }
            }
            Harbor.LOGGER.info("Harbor — cosmétiques : {} profil(s) chargé(s).", STATES.size());
            if (dropped > 0) {
                Harbor.LOGGER.warn("Harbor — cosmétiques : {} référence(s) à un cosmétique retiré du "
                        + "catalogue ignorée(s) (le fichier de sauvegarde n'est pas modifié tant qu'aucune "
                        + "écriture n'a lieu).", dropped);
            }
        } catch (Exception e) {
            Harbor.LOGGER.error("Chargement cosmétiques impossible", e);
        }
    }

    /** debug/utilitaire : map ordonnée slot → id équipé (pour tests). */
    public static Map<Slot, String> equippedOf(UUID id) {
        Map<Slot, String> m = new LinkedHashMap<>();
        State st = state(id);
        for (Slot s : Slot.values()) if (st.equipped[s.ordinal()] != null) m.put(s, st.equipped[s.ordinal()]);
        return m;
    }
}
