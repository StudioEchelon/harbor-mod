package gg.echelon.harbor.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.network.MobDexDataPayload;
import gg.echelon.harbor.util.SafeIO;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.Box;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static net.minecraft.server.command.CommandManager.literal;

/**
 * BESTIAIRE DES CRÉATURES — le « Pokédex » d'Harbor.
 *
 * <p>À NE PAS CONFONDRE avec {@link Bestiary} (le codex du VIVIER : espèces de
 * poissons capturables au crochet, catalogue {@link Species}). Celui-ci
 * recense les <b>mobs</b> du mod : faune aquatique, requins, morts-vivants
 * marins et boss.
 *
 * <h2>Paliers de connaissance</h2>
 * Chaque espèce accumule un <b>score</b> = éliminations + observations. Le score
 * franchit des paliers qui dévoilent progressivement la fiche :
 * <ol>
 *   <li><b>Repérée</b> — nom + catégorie (la silhouette noire disparaît) ;</li>
 *   <li><b>Étudiée</b> — habitat + points de vie ;</li>
 *   <li><b>Analysée</b> — comportement ;</li>
 *   <li><b>MAÎTRISÉE</b> — butin connu <b>+ bonus permanent</b> contre l'espèce :
 *       {@code +10 %} de dégâts infligés et un butin supplémentaire garanti.</li>
 * </ol>
 * Les seuils dépendent de la catégorie (on ne tue pas 50 krakens).
 *
 * <h2>Brancher un futur mob — UNE LIGNE</h2>
 * Ajouter un appel {@code e(...)} dans le bloc statique ci-dessous. La clé de
 * persistance est l'<b>identifiant de registre</b> (« harbor:bull_shark »),
 * jamais un ordinal : insérer une espèce au milieu de la table ne décale donc
 * AUCUNE sauvegarde. Un id inconnu du registre (mob pas encore livré) est
 * simplement inerte — aucune exception.
 */
public final class MobBestiary {

    // ── catégories (onglets de l'écran) ──────────────────────────────────
    public enum Cat {
        POISSONS("Poissons & faune", 0xFF2AA88C, new int[]{1, 10, 25, 50}),
        REQUINS("Requins", 0xFF4A9FE0, new int[]{1, 5, 15, 30}),
        UNDEAD("Morts-vivants", 0xFFB2A2E8, new int[]{1, 8, 20, 40}),
        BOSS("Boss", 0xFFF2B33D, new int[]{1, 2, 4, 8});

        private final String label;
        private final int color;
        private final int[] steps;

        Cat(String label, int color, int[] steps) {
            this.label = label; this.color = color; this.steps = steps;
        }

        public String label() { return label; }
        public int color() { return color; }
        /** seuils de score des paliers 1..4. */
        public int[] steps() { return steps; }
    }

    /** libellés des 5 paliers (0 = inconnue). */
    public static final String[] TIER_NAMES =
            {"Inconnue", "Repérée", "Étudiée", "Analysée", "Maîtrisée"};

    /** une fiche du bestiaire. Immuable, partagée client/serveur (même JVM). */
    public static final class Entry {
        public final String id;            // clé de persistance ET de registre
        public final Identifier key;
        public final Cat cat;
        public final String name;
        public final int hp;
        public final String habitat;
        public final String behaviour;
        public final String loot;
        private final Supplier<Item> icon;
        private EntityType<?> type;
        private boolean resolved;

        Entry(String id, Cat cat, String name, int hp, String habitat,
              String behaviour, String loot, Supplier<Item> icon) {
            this.id = id;
            this.key = Identifier.of(id.substring(0, id.indexOf(':')), id.substring(id.indexOf(':') + 1));
            this.cat = cat; this.name = name; this.hp = hp;
            this.habitat = habitat; this.behaviour = behaviour; this.loot = loot;
            this.icon = icon;
        }

        public Item icon() { return icon.get(); }

        /** type d'entité, résolu PARESSEUSEMENT ({@code null} si pas encore livré). */
        public EntityType<?> type() {
            if (!resolved) { resolved = true; type = Registries.ENTITY_TYPE.get(key); }
            return type;
        }
    }

    private static final List<Entry> ENTRIES = new ArrayList<>();
    private static final Map<Identifier, Integer> BY_KEY = new HashMap<>();

    /** DÉCLARATION D'UNE ESPÈCE — une ligne, rien d'autre à toucher. */
    private static void e(String id, Cat cat, String name, int hp, String habitat,
                          String behaviour, String loot, Supplier<Item> icon) {
        BY_KEY.put(Identifier.of(id.substring(0, id.indexOf(':')), id.substring(id.indexOf(':') + 1)),
                ENTRIES.size());
        ENTRIES.add(new Entry(id, cat, name, hp, habitat, behaviour, loot, icon));
    }

    static {
        // ── FAUNE AQUATIQUE ────────────────────────────────────────────────
        e("harbor:lanternfish", Cat.POISSONS, "Poisson-lanterne", 4,
                "Haute mer, la nuit", "Passif — dérive en petites grappes lumineuses",
                "Poisson-lanterne cru, œuf de lanterne", () -> Items.GLOW_INK_SAC);
        e("harbor:abyss_angler", Cat.POISSONS, "Baudroie des abysses", 8,
                "Abysses, sous −60 m", "Passive — attire ses proies avec son leurre",
                "Baudroie crue, écaille scintillante", () -> Items.ANGLER_POTTERY_SHERD);
        e("harbor:chest_turtle", Cat.POISSONS, "Tortue-coffre", 20,
                "Lagons et hauts-fonds", "Passive — se rétracte dès qu'on l'approche",
                "Écailles, petit butin de carapace", () -> Items.TURTLE_EGG);
        e("harbor:jellyfish", Cat.POISSONS, "Méduse", 6,
                "Toutes les eaux, en dérive", "Neutre — empoisonne au contact",
                "Gelée de méduse", () -> Items.SLIME_BALL);
        e("harbor:sardine_school", Cat.POISSONS, "Banc de sardines", 3,
                "Surface, en bancs serrés", "Fuyard — le banc se disperse d'un bloc",
                "Sardines crues", () -> Items.COD);
        e("harbor:manta_ray", Cat.POISSONS, "Raie manta", 24,
                "Plaines abyssales", "Passive — plane au ras du fond",
                "Cuir de raie", () -> Items.LEATHER);
        e("harbor:hull_crab", Cat.POISSONS, "Crabe de coque", 14,
                "Épaves et coques de radeau", "Agressif s'il est délogé — pince fort",
                "Pince de crabe", () -> Items.PRISMARINE_SHARD);
        e("harbor:puffer_globe", Cat.POISSONS, "Globe-poisson", 10,
                "Récifs coralliens", "Neutre — gonfle et empoisonne à courte portée",
                "Poisson-globe", () -> Items.PUFFERFISH);
        e("harbor:swordfish", Cat.POISSONS, "Espadon", 22,
                "Haute mer", "Agressif — charge en ligne droite puis se dégage",
                "Rostre d'espadon", () -> Items.QUARTZ);
        e("harbor:moray", Cat.POISSONS, "Murène", 16,
                "Failles et grottes aquatiques", "Embuscade — sort de son trou au dernier moment",
                "Chair de murène", () -> Items.KELP);
        e("harbor:sirenid", Cat.POISSONS, "Sirénide", 30,
                "Récifs profonds", "Hostile — attire par le chant avant de frapper",
                "Écaille de sirénide, perle", () -> Items.NAUTILUS_SHELL);
        e("harbor:kraken_juvenile", Cat.POISSONS, "Kraken juvénile", 60,
                "Fosses abyssales", "Hostile — tentacules et nuage d'encre",
                "Sac d'encre, ventouse", () -> Items.INK_SAC);
        e("harbor:muncher_fish", Cat.POISSONS, "Poisson glouton", 8,
                "Autour des cultures flottantes", "Nuisible — dévore les récoltes du radeau",
                "Chair de glouton", () -> Items.WHEAT);
        e("harbor:seagull", Cat.POISSONS, "Mouette", 6,
                "Ciel au-dessus des radeaux", "Nuisible — pille les cultures en piqué",
                "Plume", () -> Items.FEATHER);

        // ── REQUINS ────────────────────────────────────────────────────────
        e("harbor:shark", Cat.REQUINS, "Requin", 50,
                "Haute mer, autour des radeaux", "Hostile — attaque tout ce qui nage",
                "Dent de requin, cuir", () -> Items.PRISMARINE_CRYSTALS);
        e("harbor:bull_shark", Cat.REQUINS, "Requin bouledogue", 70,
                "Eaux troubles et embouchures", "Très agressif — poursuite longue et tenace",
                "Dents, cuir épais", () -> Items.BONE);
        e("harbor:herbivore_shark", Cat.REQUINS, "Requin herbivore", 40,
                "Prairies de kelp", "Passif — broute les algues, ne mord jamais",
                "Peau de requin", () -> Items.DRIED_KELP);

        // ── MORTS-VIVANTS MARINS ───────────────────────────────────────────
        e("harbor:corsair_drowned", Cat.UNDEAD, "Noyé corsaire", 24,
                "Épaves et bas-fonds", "Hostile — lance son harpon à distance",
                "Chair putréfiée, doublons", () -> Items.ROTTEN_FLESH);
        e("harbor:crew_skeleton", Cat.UNDEAD, "Squelette d'équipage", 20,
                "Ponts hantés", "Hostile — tir à l'arc en retraite",
                "Os, flèches", () -> Items.BONE);
        e("harbor:cannoneer_skeleton", Cat.UNDEAD, "Squelette canonnier", 26,
                "Batteries d'épave", "Hostile — envoie des boulets en cloche",
                "Poudre à canon, os", () -> Items.GUNPOWDER);
        e("harbor:reef_witch", Cat.UNDEAD, "Sorcière des récifs", 30,
                "Récifs empoisonnés", "Hostile — jette des fioles et se soigne",
                "Fioles, ingrédients", () -> Items.GLASS_BOTTLE);
        e("harbor:ice_walker", Cat.UNDEAD, "Marcheur des glaces", 28,
                "Mer des Glaces", "Hostile — gèle l'eau sous ses pas",
                "Glace compactée", () -> Items.PACKED_ICE);
        e("harbor:sea_creeper", Cat.UNDEAD, "Creeper des mers", 20,
                "Îles et épaves", "Hostile — explose même immergé",
                "Poudre à canon", () -> Items.CREEPER_HEAD);
        e("harbor:sea_archer", Cat.UNDEAD, "Archer des mers", 20,
                "Tourelles d'épave", "Hostile — tir tendu, garde ses distances",
                "Flèches, os", () -> Items.ARROW);
        e("harbor:sea_enderman", Cat.UNDEAD, "Enderman des abysses", 40,
                "Fosses et failles", "Neutre — se téléporte si on le fixe",
                "Perle de l'End", () -> Items.ENDER_PEARL);

        // ── BOSS & MINI-BOSS ───────────────────────────────────────────────
        e("harbor:kraken", Cat.BOSS, "Kraken", 300,
                "Haute mer, pendant les tempêtes", "Boss — tentacules, encre, saisies de radeau",
                "Trophée de kraken, encre noire", () -> Items.HEART_OF_THE_SEA);
        e("harbor:captain", Cat.BOSS, "Capitaine Maudit", 250,
                "Fond des donjons pirates", "Boss 2 phases — invocations, charge, frappes de flammes",
                "Coffre du Capitaine", () -> Items.GOLDEN_HELMET);
        e("harbor:skeleton_king", Cat.BOSS, "Roi Squelette", 200,
                "Ossuaires engloutis", "Mini-boss — invoque sa garde d'os",
                "Couronne du Roi Squelette", () -> Items.SKELETON_SKULL);
        e("harbor:zombie_king", Cat.BOSS, "Roi Zombie", 220,
                "Cales putrides", "Mini-boss — frappe au sol et onde de choc",
                "Couronne du Roi Zombie", () -> Items.ZOMBIE_HEAD);
        e("harbor:drowned_admiral", Cat.BOSS, "Amiral Noyé", 240,
                "Vaisseau amiral coulé", "Mini-boss — trident, tourbillon, renforts",
                "Tricorne de l'Amiral", () -> Items.TRIDENT);
    }

    /** catalogue complet (ordre d'affichage = ordre de déclaration). */
    public static List<Entry> entries() { return ENTRIES; }
    public static int count() { return ENTRIES.size(); }
    public static Entry entry(int i) { return i >= 0 && i < ENTRIES.size() ? ENTRIES.get(i) : null; }

    /** index de fiche d'un type d'entité, −1 si l'espèce n'est pas au bestiaire. */
    public static int indexOf(EntityType<?> t) {
        if (t == null) return -1;
        Integer i = BY_KEY.get(EntityType.getId(t));
        return i == null ? -1 : i;
    }

    // ── paliers ──────────────────────────────────────────────────────────
    /** palier 0..4 atteint par un score dans une catégorie. */
    public static int tier(Cat cat, int score) {
        int[] s = cat.steps();
        int t = 0;
        for (int i = 0; i < s.length; i++) if (score >= s[i]) t = i + 1;
        return t;
    }

    /** score requis pour le palier suivant, 0 si déjà maîtrisée. */
    public static int nextStep(Cat cat, int score) {
        int[] s = cat.steps();
        for (int v : s) if (score < v) return v;
        return 0;
    }

    // ── état joueur ──────────────────────────────────────────────────────
    private static final Map<UUID, int[]> KILLS = new HashMap<>();
    private static final Map<UUID, int[]> SEEN = new HashMap<>();
    /** anti-farm d'observation : tick de la dernière observation créditée. */
    private static final Map<UUID, long[]> LAST_SEEN = new HashMap<>();

    private static MinecraftServer server;
    private static volatile boolean dirty;

    /** portée d'observation (blocs) et délai mini entre deux observations. */
    private static final double OBS_RANGE = 20.0;
    private static final int OBS_COOLDOWN = 600;   // 30 s
    private static final int SCAN_PERIOD = 40;     // 2 s

    private MobBestiary() {}

    private static int[] arr(Map<UUID, int[]> m, UUID id) {
        int[] a = m.get(id);
        if (a == null || a.length < ENTRIES.size()) {
            int[] n = new int[ENTRIES.size()];
            if (a != null) System.arraycopy(a, 0, n, 0, a.length);
            m.put(id, n);
            return n;
        }
        return a;
    }

    public static int kills(UUID id, int i) { return get(KILLS, id, i); }
    public static int seen(UUID id, int i) { return get(SEEN, id, i); }
    public static int score(UUID id, int i) { return kills(id, i) + seen(id, i); }

    private static int get(Map<UUID, int[]> m, UUID id, int i) {
        int[] a = m.get(id);
        return a == null || i < 0 || i >= a.length ? 0 : a[i];
    }

    /** l'espèce est-elle MAÎTRISÉE par ce joueur (dernier palier) ? */
    public static boolean mastered(UUID id, int i) {
        Entry en = entry(i);
        return en != null && tier(en.cat, score(id, i)) >= 4;
    }

    /** nombre d'espèces découvertes / total (compteur global de l'écran). */
    public static int discoveredCount(UUID id) {
        int n = 0;
        for (int i = 0; i < ENTRIES.size(); i++) if (score(id, i) > 0) n++;
        return n;
    }

    // ── init ─────────────────────────────────────────────────────────────
    public static void init() {
        PayloadTypeRegistry.playS2C().register(MobDexDataPayload.ID, MobDexDataPayload.CODEC);

        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> { if (dirty) save(); });

        // ── ÉLIMINATION : le crédit le plus fort du bestiaire ───────────────
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (!(source.getAttacker() instanceof ServerPlayerEntity pl)) return;
            int i = indexOf(entity.getType());
            if (i < 0) return;
            boolean wasMastered = mastered(pl.getUuid(), i);
            credit(pl, i, arr(KILLS, pl.getUuid()), 1);
            // BONUS DE MAÎTRISE : un butin supplémentaire garanti sur l'espèce.
            if (wasMastered && entity.getWorld() instanceof ServerWorld sw) {
                Entry en = ENTRIES.get(i);
                Item it = en.icon();
                if (it != null && it != Items.AIR) {
                    sw.spawnEntity(new ItemEntity(sw, entity.getX(), entity.getBodyY(0.5), entity.getZ(),
                            new ItemStack(it, 1)));
                }
            }
        });

        // ── BONUS DE MAÎTRISE : +10 % de dégâts contre l'espèce étudiée ─────
        // (patron ZirconWeapons/Dungeons : dégât ajouté APRÈS le coup vanilla,
        //  i-frames remises à zéro, garde ré-entrante obligatoire.)
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> {
            if (reentrant || blocked || taken <= 0f) return;
            if (!(source.getAttacker() instanceof ServerPlayerEntity pl) || source.getSource() != pl) return;
            if (!(entity.getWorld() instanceof ServerWorld world)) return;
            int i = indexOf(entity.getType());
            if (i < 0 || !mastered(pl.getUuid(), i) || !entity.isAlive()) return;
            reentrant = true;
            try {
                entity.timeUntilRegen = 0;
                entity.damage(world.getDamageSources().playerAttack(pl), taken * MASTERY_DAMAGE);
            } finally {
                reentrant = false;
            }
        });

        // ── OBSERVATION : voir de près suffit à ouvrir la fiche ─────────────
        Perf.tick("bestiaire_mobs", srv -> {
            if (srv.getTicks() % SCAN_PERIOD != 0) return;
            for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) scan(pl);
            if (dirty && srv.getTicks() % 1200 == 0) flushNow();
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> {
            // fusionne avec le /bestiaire du VIVIER (Bestiary) : Brigadier
            // fusionne deux nœuds littéraux de même nom, la racine garde son
            // exécution d'origine — /bestiaire ouvre toujours le codex poissons.
            dispatcher.register(literal("bestiaire")
                    .then(literal("mobs").executes(c -> openCmd(c.getSource().getPlayer()))));
            dispatcher.register(literal("creatures").executes(c -> openCmd(c.getSource().getPlayer())));
        });
    }

    /** part du dégât ajoutée par la maîtrise (+10 %). */
    private static final float MASTERY_DAMAGE = 0.10f;
    private static boolean reentrant;

    private static int openCmd(ServerPlayerEntity pl) {
        if (pl != null) open(pl);
        return 1;
    }

    private static void scan(ServerPlayerEntity pl) {
        ServerWorld world = pl.getServerWorld();
        Box box = pl.getBoundingBox().expand(OBS_RANGE);
        long now = world.getTime();
        long[] last = LAST_SEEN.computeIfAbsent(pl.getUuid(), k -> new long[ENTRIES.size()]);
        if (last.length < ENTRIES.size()) {
            long[] n = new long[ENTRIES.size()];
            System.arraycopy(last, 0, n, 0, last.length);
            LAST_SEEN.put(pl.getUuid(), n);
            last = n;
        }
        for (Entity ent : world.getOtherEntities(pl, box, en -> en instanceof LivingEntity)) {
            int i = indexOf(ent.getType());
            if (i < 0) continue;
            if (last[i] != 0 && now - last[i] < OBS_COOLDOWN) continue;
            last[i] = now;
            credit(pl, i, arr(SEEN, pl.getUuid()), 1);
        }
    }

    /** incrémente un compteur et annonce le franchissement de palier. */
    private static void credit(ServerPlayerEntity pl, int i, int[] target, int n) {
        Entry en = ENTRIES.get(i);
        int before = score(pl.getUuid(), i);
        target[i] += n;
        dirty = true;
        int after = score(pl.getUuid(), i);
        int t0 = tier(en.cat, before), t1 = tier(en.cat, after);
        if (t1 <= t0) return;

        ServerWorld w = pl.getServerWorld();
        if (t1 == 1) {
            pl.sendMessage(Text.literal("§a✦ Bestiaire — nouvelle espèce : §f" + en.name), false);
            w.playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_EXPERIENCE_ORB_PICKUP,
                    SoundCategory.PLAYERS, 0.7f, 1.5f);
        } else if (t1 >= 4) {
            pl.sendMessage(Text.literal("§6★ §e" + en.name.toUpperCase()
                    + " §6MAÎTRISÉ§7 — +10 % de dégâts et +1 butin contre cette espèce."), false);
            w.playSound(null, pl.getBlockPos(), SoundEvents.UI_TOAST_CHALLENGE_COMPLETE,
                    SoundCategory.PLAYERS, 0.9f, 1.1f);
        } else {
            pl.sendMessage(Text.literal("§b✎ " + en.name + " §7— palier §f"
                    + TIER_NAMES[t1] + "§7 débloqué."), true);
            w.playSound(null, pl.getBlockPos(), SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME,
                    SoundCategory.PLAYERS, 0.6f, 1.2f + 0.15f * t1);
        }
        send(pl, false);
    }

    // ── réseau ───────────────────────────────────────────────────────────
    public static void open(ServerPlayerEntity pl) { send(pl, true); }

    private static void send(ServerPlayerEntity pl, boolean open) {
        ServerPlayNetworking.send(pl, new MobDexDataPayload(open,
                arr(KILLS, pl.getUuid()).clone(), arr(SEEN, pl.getUuid()).clone()));
    }

    // ── persistance (clé = identifiant de registre, jamais un ordinal) ────
    public static synchronized void flushNow() {
        if (!dirty) return;
        dirty = false;
        save();
    }

    private static Path file() {
        return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_mobdex.json");
    }

    private static void save() {
        if (server == null) return;
        try {
            JsonObject root = new JsonObject();
            for (var en : KILLS.entrySet()) writePlayer(root, en.getKey());
            for (var en : SEEN.entrySet()) if (!root.has(en.getKey().toString())) writePlayer(root, en.getKey());
            SafeIO.writeString(file(), root.toString());
        } catch (Exception ex) {
            Harbor.LOGGER.error("Sauvegarde bestiaire des créatures impossible", ex);
        }
    }

    private static void writePlayer(JsonObject root, UUID id) {
        JsonObject o = new JsonObject();
        int[] k = KILLS.get(id), s = SEEN.get(id);
        for (int i = 0; i < ENTRIES.size(); i++) {
            int kv = k != null && i < k.length ? k[i] : 0;
            int sv = s != null && i < s.length ? s[i] : 0;
            if (kv == 0 && sv == 0) continue;
            o.addProperty(ENTRIES.get(i).id, kv + "/" + sv);
        }
        if (!o.isEmpty()) root.add(id.toString(), o);
    }

    private static void load() {
        KILLS.clear();
        SEEN.clear();
        LAST_SEEN.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(
                    Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            for (String pk : root.keySet()) {
                UUID id = UUID.fromString(pk);
                int[] k = arr(KILLS, id), s = arr(SEEN, id);
                JsonObject o = root.getAsJsonObject(pk);
                for (String sk : o.keySet()) {
                    Integer i = BY_KEY.get(Identifier.of(sk.substring(0, sk.indexOf(':')),
                            sk.substring(sk.indexOf(':') + 1)));
                    if (i == null) continue;            // espèce retirée du catalogue
                    String[] parts = o.get(sk).getAsString().split("/");
                    k[i] = Integer.parseInt(parts[0]);
                    if (parts.length > 1) s[i] = Integer.parseInt(parts[1]);
                }
            }
            Harbor.LOGGER.info("Harbor — bestiaire des créatures : {} espèce(s), {} joueur(s).",
                    ENTRIES.size(), KILLS.size());
        } catch (Exception ex) {
            Harbor.LOGGER.error("Chargement bestiaire des créatures impossible", ex);
        }
    }
}
