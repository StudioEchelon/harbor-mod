package gg.echelon.harbor.game;

import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.HarborNewItems;
import gg.echelon.harbor.HarborNitro;
import gg.echelon.harbor.HarborRunes;
import gg.echelon.harbor.network.NitroSpinPayload;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.LoreComponent;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.particle.DustParticleEffect;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.math.random.Random;
import net.minecraft.world.World;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;

/**
 * LE LUCKY BLOCK <b>NITRO</b> — 40 issues, toutes différentes de celles du
 * lucky block doré ({@code LuckyDrift}), tirées au sort pondéré quand le joueur
 * CASSE un {@link gg.echelon.harbor.block.NitroLuckyBlock}.
 *
 * <h2>Pourquoi un fichier séparé de {@code LuckyDrift}</h2>
 * {@code LuckyDrift} est en cours de retouche par un autre chantier (écran
 * catalogue). On duplique donc volontairement le squelette — planificateur,
 * anti-perte de récompense, tirage pondéré — au lieu de le factoriser dans une
 * classe partagée qu'il faudrait modifier des deux côtés. La grammaire est
 * strictement la même, seule la table des issues change.
 *
 * <h2>Cadrage d'équilibrage — le Nitro n'est PAS un pay2win</h2>
 * Le bloc est adossé à un abonnement (Discord Nitro / booster). Ses
 * récompenses vont donc vers le <b>distinctif</b> et le <b>confort</b>, jamais
 * vers la puissance brute :
 * <ul>
 *   <li>la <b>Panoplie du Mécène</b> ({@link HarborNitro}) a des stats
 *       <i>identiques</i> au meilleur set déjà atteignable en jeu (le set
 *       Capitaine : 4/7/9/4, ténacité 3, kb 0.1). Elle se remarque
 *       (violet, particules, nom stylé) ; elle ne domine pas ;</li>
 *   <li>le reste est cosmétique, confortable ou monétaire (Or, CoinZ,
 *       xp de métier, clés, réparations, auras) ;</li>
 *   <li><b>aucune punition.</b> Les 4 issues « clin d'œil » (36-39) sont
 *       purement comiques et livrent TOUJOURS un lot de consolation : on ne
 *       punit pas quelqu'un qui soutient le serveur.</li>
 * </ul>
 *
 * <h2>Règles de sécurité maison — non négociables (héritées du classique)</h2>
 * <ul>
 *   <li><b>ZÉRO explosion, ZÉRO TNT.</b> Aucun {@code createExplosion}, aucune
 *       fusée d'artifice lancée par le mod (les fusées offertes en 15 sont des
 *       <i>items</i>, le joueur en fait ce qu'il veut), pas de
 *       {@code WIND_CHARGED}.</li>
 *   <li><b>ZÉRO bloc du joueur cassé ou posé.</b> On est sur un radeau : ce
 *       fichier n'appelle ni {@code breakBlock} ni {@code setBlockState}. Rien
 *       à restaurer, donc pas de registre de blocs temporaires ici.</li>
 *   <li><b>ZÉRO feu, ZÉRO mob hostile.</b> Les seules entités invoquées sont
 *       apprivoisées ou pacifiques (cheval, perroquet, allays).</li>
 * </ul>
 */
public final class NitroLucky {

    // ══════════════════════════ TABLE DES 40 ISSUES ═══════════════════════

    /** 0-4 légendaires · 5-16 prestige · 17-27 confort · 28-35 richesse · 36-39 clin d'œil. */
    public static final String[] NAMES = {
            // ── LÉGENDAIRES (0-4) ──
            "Panoplie du Mécène",          // 0
            "Coffre du Bienfaiteur",       // 1
            "Cape du Mécène",              // 2
            "Bourse d'Améthyste",          // 3
            "Écrin de Zircon",             // 4
            // ── PRESTIGE / DISTINCTIF (5-16) ──
            "Aura Vespérale",              // 5
            "Sillage d'Améthyste",         // 6
            "Fanion du Mécène",            // 7
            "Trophée du Bienfaiteur",      // 8
            "Couronne d'apparat",          // 9
            "Carillon du Mécène",          // 10
            "Livrée Cramoisie",            // 11
            "Tricorne d'apparat",          // 12
            "Monture Vespérale",           // 13
            "Escorte de Lueurs",           // 14
            "Salve d'honneur",             // 15
            "Vitrail Vespéral",            // 16
            // ── CONFORT (17-27) ──
            "Forge instantanée",           // 17
            "Souffle du retour",           // 18
            "Grand large",                 // 19
            "Second souffle",              // 20
            "Illumination du Mécène",      // 21
            "Fortune de métier",           // 22
            "Clés du Bienfaiteur",         // 23
            "Laissez-passer",              // 24
            "Vivres du Mécène",            // 25
            "Ascension de saison",         // 26
            "Cargaison de matériaux",      // 27
            // ── RICHESSE (28-35) ──
            "Pluie d'Améthyste",           // 28
            "Dividende du Mécène",         // 29
            "Filon Vespéral",              // 30
            "Écrin de diamants",           // 31
            "Lingotière",                  // 32
            "Coffre-fort du port",         // 33
            "Runes de faveur",             // 34
            "Accessoire de prestige",      // 35
            // ── CLIN D'ŒIL (36-39) — aucune punition ──
            "Le Mécène est modeste",       // 36
            "Confettis",                   // 37
            "Le perroquet du bienfaiteur", // 38
            "Note de remerciement",        // 39
    };

    /** DESCRIPTION COURTE — même indexation que {@link #NAMES}. */
    public static final String[] DESCS = {
            "La panoplie violette complète, enchantée, plus une cape.",
            "4000 à 6500 Or, trésor doré et blocs d'or.",
            "Débloque la Cape du Mécène dans tes cosmétiques.",
            "25 à 60 CoinZ.",
            "12 à 20 lingots de zircon et de l'Échelonium.",
            "Aura de particules violettes pendant 5 minutes.",
            "Sillage d'améthyste scintillant pendant 8 minutes.",
            "Deux fanions violets à ton nom.",
            "Un trophée posable, gravé à ton nom.",
            "Débloque la couronne dans tes cosmétiques.",
            "Fanfare personnelle, cloche et blocs de note.",
            "Débloque la cape cramoisie dans tes cosmétiques.",
            "Débloque le tricorne dans tes cosmétiques.",
            "Un cheval apprivoisé, sa selle et son armure dorée.",
            "Trois allays t'escortent.",
            "12 fusées d'artifice violettes — à toi de les tirer.",
            "32 verres violets, lanternes d'âme et améthystes.",
            "Tout ton équipement est réparé à neuf.",
            "6 perles d'ender et 5 min de chute lente.",
            "6 min de vitesse II, apnée, vision nocturne et grâce du dauphin.",
            "Soin complet, saturation et absorption 3 min.",
            "1400 à 2600 xp dans un métier au hasard, +25 niveaux.",
            "200 à 400 xp dans CHAQUE métier.",
            "3 à 5 clés de caisse.",
            "2 à 3 jetons de laboratoire et une carte de donjon.",
            "Pommes d'or enchantées, carottes dorées, gâteau.",
            "900 à 1600 xp de passe de saison.",
            "Grosse cargaison : bois, fer, verre, corde, Échelonium.",
            "900 à 1600 Or, plus une pluie d'améthystes.",
            "8 à 18 CoinZ.",
            "10 à 16 Échelonium et 4 minerais bruts.",
            "18 à 28 diamants.",
            "20 à 30 lingots d'or et 12 blocs d'or.",
            "1800 à 2900 Or.",
            "Deux runes anciennes.",
            "Un accessoire rare au hasard.",
            "Un seul lingot… et 120 Or quand même.",
            "Une pluie de confettis et un gâteau.",
            "Un perroquet apprivoisé se pose sur toi.",
            "Un mot de remerciement et 200 Or.",
    };

    /** poids du tirage — légendaires à 2-3. Somme = 205. */
    private static final int[] WEIGHTS = {
            2, 2, 2, 3, 3,                                   // légendaires →  12
            5, 4, 5, 4, 4, 5, 5, 5, 4, 4, 6, 6,              // prestige    →  57
            7, 6, 7, 7, 5, 4, 6, 6, 6, 6, 7,                 // confort     →  67
            8, 7, 6, 6, 6, 7, 5, 4,                          // richesse    →  49
            5, 5, 5, 5,                                      // clin d'œil  →  20
    };

    public static final int COUNT = NAMES.length;

    private static final int FIRST_PRESTIGE = 5;
    private static final int FIRST_COMFORT = 17;
    private static final int FIRST_WEALTH = 28;
    private static final int FIRST_WINK = 36;

    private static final int TOTAL_WEIGHT;
    static {
        // garde-fou : un poids oublié en ajoutant une issue ferait sortir
        // pick() du tableau en pleine partie. On casse au chargement, pas en jeu.
        if (WEIGHTS.length != NAMES.length)
            throw new IllegalStateException("NitroLucky : " + NAMES.length
                    + " issues mais " + WEIGHTS.length + " poids");
        if (DESCS.length != NAMES.length)
            throw new IllegalStateException("NitroLucky : " + NAMES.length
                    + " issues mais " + DESCS.length + " descriptions");
        int s = 0;
        for (int w : WEIGHTS) s += w;
        TOTAL_WEIGHT = s;
    }

    private NitroLucky() {}

    /** 0 légendaire · 1 prestige · 2 confort · 3 richesse · 4 clin d'œil. */
    public static int category(int outcome) {
        if (outcome < FIRST_PRESTIGE) return 0;
        if (outcome < FIRST_COMFORT) return 1;
        if (outcome < FIRST_WEALTH) return 2;
        if (outcome < FIRST_WINK) return 3;
        return 4;
    }

    public static boolean isLegendary(int outcome) { return outcome < FIRST_PRESTIGE; }
    public static boolean isWink(int outcome) { return outcome >= FIRST_WINK; }

    public static int[] weightsCopy() { return WEIGHTS.clone(); }
    public static int weight(int outcome) { return WEIGHTS[outcome]; }
    public static int totalWeight() { return TOTAL_WEIGHT; }

    // ═══════ ISSUES EN ATTENTE DE RÉVÉLATION (machine à sous 5 rouleaux) ═══

    /** durée de l'animation client, en ms — le serveur applique juste après. */
    public static final int SPIN_MS = 5200;
    /** même durée en ticks, + une marge d'un demi-tick réseau. */
    private static final int SPIN_TICKS = SPIN_MS / 50 + 2;

    /** une issue TIRÉE, en attente de la fin de l'animation. */
    private record Pending(UUID player, net.minecraft.registry.RegistryKey<World> dim,
                           Vec3d pos, int outcome, long due) {}

    private static final List<Pending> PENDING = new ArrayList<>();

    /** une aura de particules personnelle, purement cosmétique. */
    private static final class Aura {
        final UUID player;
        final int style;      // 0 poussière violette · 1 améthyste scintillante
        long until;
        Aura(UUID p, int style, long until) { this.player = p; this.style = style; this.until = until; }
    }

    private static final List<Aura> AURAS = new ArrayList<>();
    /** garde-fou anti-spam : jamais plus d'auras que ça en vol. */
    private static final int AURA_CAP = 200;

    private static long tick;
    private static boolean inited;

    private static final DustParticleEffect VESPER =
            new DustParticleEffect(new Vector3f(0x8B / 255f, 0x49 / 255f, 0xA5 / 255f), 1.1f);

    /** planificateur + réseau — appelé par {@code HarborNitro.init()}. */
    public static void init() {
        if (inited) return;
        inited = true;

        net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry.playS2C()
                .register(NitroSpinPayload.ID, NitroSpinPayload.CODEC);

        Perf.tick("nitro", srv -> {
            tick++;

            // ── issues dont l'animation est finie : on applique ──
            if (!PENDING.isEmpty()) {
                Iterator<Pending> ip = PENDING.iterator();
                while (ip.hasNext()) {
                    Pending p = ip.next();
                    if (tick < p.due()) continue;
                    ip.remove();
                    resolve(srv, p);
                }
            }

            // ── auras cosmétiques : 4 fois par seconde, jamais plus ──
            if (!AURAS.isEmpty() && tick % 5 == 0) {
                Iterator<Aura> ia = AURAS.iterator();
                while (ia.hasNext()) {
                    Aura a = ia.next();
                    if (tick >= a.until) { ia.remove(); continue; }
                    ServerPlayerEntity pl = srv.getPlayerManager().getPlayer(a.player);
                    if (pl == null) continue;                 // déconnecté : l'aura court quand même
                    emitAura(pl, a.style);
                }
            }
        });

        // ── ANTI-PERTE DE RÉCOMPENSE ──
        // le joueur se déconnecte pendant que les rouleaux tournent : on ne
        // laisse JAMAIS l'issue tomber dans le vide, on l'applique tout de suite
        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.DISCONNECT
                .register((handler, srv) -> {
                    UUID id = handler.getPlayer().getUuid();
                    Iterator<Pending> ip = PENDING.iterator();
                    while (ip.hasNext()) {
                        Pending p = ip.next();
                        if (!p.player().equals(id)) continue;
                        ip.remove();
                        resolve(srv, p);
                    }
                });

        // ne jamais laisser une issue non appliquée si le serveur s'arrête
        // pendant le compte à rebours
        ServerLifecycleEvents.SERVER_STOPPING.register(srv -> {
            for (Pending p : PENDING) resolve(srv, p);
            PENDING.clear();
            AURAS.clear();
        });
    }

    /** applique une issue en attente — une seule fois, jamais deux. */
    private static void resolve(MinecraftServer srv, Pending p) {
        ServerPlayerEntity pl = srv.getPlayerManager().getPlayer(p.player());
        if (pl == null) return;                       // joueur parti pour de bon
        ServerWorld w = srv.getWorld(p.dim());
        if (w == null) w = pl.getServerWorld();
        // le joueur a pu bouger (ou mourir) : on recale sur lui plutôt que sur
        // le bloc cassé, sinon les entités/objets apparaissent à l'autre bout
        Vec3d at = pl.getServerWorld() == w ? pl.getPos() : p.pos();
        apply(pl, w, at, w.random, p.outcome());
    }

    // ══════════════════════════ POINTS D'ENTRÉE ═══════════════════════════

    /**
     * LE JOUEUR VIENT DE CASSER UN LUCKY BLOCK NITRO.
     *
     * <p>L'issue est tirée <b>ici, côté serveur</b>, avant toute animation.
     * Le client ne fait que la révéler.</p>
     *
     * @return l'index de l'issue tirée (0-39)
     */
    public static int trigger(PlayerEntity pl, ServerWorld world, Vec3d pos) {
        int outcome = pick(world.random);

        if (pl instanceof ServerPlayerEntity sp) {
            net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(sp,
                    new NitroSpinPayload((byte) outcome, SPIN_MS));
            world.playSound(null, BlockPos.ofFloored(pos),
                    SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, SoundCategory.PLAYERS, 0.9f, 1.2f);
            PENDING.add(new Pending(sp.getUuid(), world.getRegistryKey(), pos,
                    outcome, tick + SPIN_TICKS));
        } else {
            apply(pl, world, pos, world.random, outcome);
        }
        return outcome;
    }

    /**
     * API D'OCTROI — <b>point d'entrée du bot Discord</b>.
     *
     * <p>Le mod ne parle PAS à Discord et ne doit pas essayer : aucune requête
     * HTTP, aucun token, rien à la compilation. Le déclenchement réel viendra
     * d'un <b>bot Discord externe</b> (celui qui voit les boosts Nitro du
     * serveur) qui exécutera sur la console/RCON :</p>
     * <pre>  /nitro give &lt;joueur&gt; [n]</pre>
     * <p>…laquelle appelle exactement cette méthode. C'est la seule couture
     * entre Discord et le jeu, et elle est volontairement bête : un UUID, un
     * nombre de blocs.</p>
     *
     * <p>Fonctionne <b>hors ligne</b> : si le joueur n'est pas connecté, les
     * blocs sont mis en attente et lui sont remis à sa prochaine connexion
     * (cf. {@link #PENDING_GRANTS}).</p>
     *
     * @param player UUID du joueur destinataire
     * @param count  nombre de blocs Nitro (borné à 1..64 par octroi)
     * @return true si l'octroi a été remis ou mis en file
     */
    public static boolean grant(UUID player, int count) {
        if (player == null) return false;
        int n = Math.max(1, Math.min(64, count));
        MinecraftServer srv = CoinZ.server();
        ServerPlayerEntity pl = srv == null ? null : srv.getPlayerManager().getPlayer(player);
        if (pl == null) {
            PENDING_GRANTS.merge(player, n, Integer::sum);
            saveGrants();                 // avantage PAYANT : écrit tout de suite
            return true;
        }
        deliver(pl, n);
        return true;
    }

    /**
     * octrois destinés à un joueur hors ligne, remis au prochain join.
     *
     * <p><b>Persistée sur disque</b> ({@code harbor_nitro_grants.json}, SafeIO,
     * même gabarit que {@code Gold}/{@code CoinZ}) et écrite <b>immédiatement</b>
     * à chaque octroi, pas en flush différé : c'est un avantage payé par le
     * joueur, un redémarrage entre l'octroi et sa connexion ne doit pas le lui
     * faire perdre. La coalescence d'écriture n'a pas de sens ici — les octrois
     * sont rares (quelques-uns par jour), le coût est nul.</p>
     */
    private static final java.util.Map<UUID, Integer> PENDING_GRANTS = new java.util.HashMap<>();

    private static java.nio.file.Path grantsFile() {
        MinecraftServer srv = CoinZ.server();
        return srv.getSavePath(net.minecraft.util.WorldSavePath.ROOT)
                .resolve("harbor_nitro_grants.json");
    }

    private static void saveGrants() {
        MinecraftServer srv = CoinZ.server();
        if (srv == null) return;
        com.google.gson.JsonObject root = new com.google.gson.JsonObject();
        for (var e : PENDING_GRANTS.entrySet()) root.addProperty(e.getKey().toString(), e.getValue());
        try {
            gg.echelon.harbor.util.SafeIO.writeString(grantsFile(), root.toString());
        } catch (Exception e) {
            gg.echelon.harbor.Harbor.LOGGER.error("Sauvegarde des octrois Nitro impossible", e);
        }
    }

    /** recharge la file au démarrage — appelé par {@code HarborNitro}. */
    public static void loadGrants() {
        PENDING_GRANTS.clear();
        try {
            java.nio.file.Path f = grantsFile();
            if (!java.nio.file.Files.exists(f)) return;
            com.google.gson.JsonObject root = com.google.gson.JsonParser
                    .parseString(java.nio.file.Files.readString(f, java.nio.charset.StandardCharsets.UTF_8))
                    .getAsJsonObject();
            for (var e : root.entrySet()) {
                PENDING_GRANTS.put(UUID.fromString(e.getKey()), e.getValue().getAsInt());
            }
            if (!PENDING_GRANTS.isEmpty()) {
                gg.echelon.harbor.Harbor.LOGGER.info(
                        "Harbor — Nitro : {} octroi(s) en attente rechargé(s).", PENDING_GRANTS.size());
            }
        } catch (Exception e) {
            gg.echelon.harbor.Harbor.LOGGER.error("Chargement des octrois Nitro impossible", e);
        }
    }

    /** remet réellement les blocs et prévient le joueur. */
    private static void deliver(ServerPlayerEntity pl, int n) {
        give(pl, new ItemStack(HarborNitro.NITRO_LUCKY_BLOCK_ITEM, n));
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, SoundCategory.PLAYERS, 1f, 1.4f);
        pl.getServerWorld().spawnParticles(VESPER, pl.getX(), pl.getY() + 1.2, pl.getZ(),
                40, 0.6, 0.8, 0.6, 0.02);
        pl.sendMessage(Text.literal("§5✦ §dLucky Block Nitro §8· §d×" + n
                + " §7— merci pour ton soutien, pose-le et §5casse-le§7"), false);
    }

    /** vidage de la file d'attente au join — câblé par {@code HarborNitro}. */
    public static void flushGrants(ServerPlayerEntity pl) {
        Integer n = PENDING_GRANTS.remove(pl.getUuid());
        if (n != null && n > 0) {
            deliver(pl, n);
            saveGrants();                 // remis : on retire de la file sur disque
        }
    }

    /** tirage pondéré sur {@link #WEIGHTS}. */
    private static int pick(Random rnd) {
        int r = rnd.nextInt(TOTAL_WEIGHT);
        for (int i = 0; i < COUNT; i++) {
            r -= WEIGHTS[i];
            if (r < 0) return i;
        }
        return COUNT - 1;
    }

    // ═════════════════════════════ LES 40 ISSUES ══════════════════════════

    private static void apply(PlayerEntity pl, ServerWorld world, Vec3d pos,
                              Random rnd, int outcome) {
        ServerPlayerEntity sp = pl instanceof ServerPlayerEntity s ? s : null;
        fanfare(pl, world, pos, outcome);
        String extra = null;

        switch (outcome) {

            // ═══════════════════ LÉGENDAIRES (0-4) ═════════════════════════

            case 0 -> {                                     // Panoplie du Mécène
                ItemStack[] set = {
                        new ItemStack(HarborNitro.MECENE_SET[0]),
                        new ItemStack(HarborNitro.MECENE_SET[1]),
                        new ItemStack(HarborNitro.MECENE_SET[2]),
                        new ItemStack(HarborNitro.MECENE_SET[3]),
                };
                for (ItemStack st : set) {
                    ench(world, st, "minecraft:protection", 4);
                    ench(world, st, "minecraft:unbreaking", 3);
                    ench(world, st, "minecraft:mending", 1);
                    give(pl, st);
                }
                if (sp != null) Cosmetics.unlock(sp, "cape_mecene");
                extra = "§5panoplie complète §8+ §dcape";
            }
            case 1 -> {                                     // Coffre du Bienfaiteur
                long n = 4000 + rnd.nextInt(2501);
                Gold.add(pl.getUuid(), n);
                give(pl, new ItemStack(HarborBlocks.GOLDEN_TREASURE, 2));
                give(pl, new ItemStack(Items.GOLD_BLOCK, 8 + rnd.nextInt(5)));
                extra = "§6+" + n + " " + Gold.SYMBOL;
            }
            case 2 -> {                                     // Cape du Mécène
                if (sp != null) Cosmetics.unlock(sp, "cape_mecene");
                extra = "§d/cosmetiques";
            }
            case 3 -> {                                     // Bourse d'Améthyste
                long n = 25 + rnd.nextInt(36);
                CoinZ.add(pl.getUuid(), n);
                extra = "§d+" + n + " " + CoinZ.SYMBOL;
            }
            case 4 -> {                                     // Écrin de Zircon
                give(pl, new ItemStack(HarborBlocks.ZIRCON_INGOT, 12 + rnd.nextInt(9)));
                give(pl, new ItemStack(HarborBlocks.ECHELONIUM, 6 + rnd.nextInt(5)));
            }

            // ═══════════════════ PRESTIGE (5-16) ═══════════════════════════

            case 5 -> {                                     // Aura Vespérale
                if (sp != null) addAura(sp, 0, 5 * 60 * 20);
                extra = "§55 min";
            }
            case 6 -> {                                     // Sillage d'Améthyste
                if (sp != null) addAura(sp, 1, 8 * 60 * 20);
                extra = "§d8 min";
            }
            case 7 -> {                                     // Fanion du Mécène
                ItemStack banner = new ItemStack(Items.PURPLE_BANNER, 2);
                named(banner, "Fanion du Mécène", Formatting.LIGHT_PURPLE,
                        "Hissé par " + pl.getGameProfile().getName() + ".");
                give(pl, banner);
            }
            case 8 -> {                                     // Trophée du Bienfaiteur
                // une tête est POSABLE : c'est un vrai trophée de décoration
                ItemStack trophy = new ItemStack(Items.PLAYER_HEAD);
                named(trophy, "Trophée du Bienfaiteur", Formatting.LIGHT_PURPLE,
                        "Décerné à " + pl.getGameProfile().getName() + ".",
                        "Pour son soutien au port.");
                give(pl, trophy);
            }
            case 9 -> {                                     // Couronne d'apparat
                if (sp != null) Cosmetics.unlock(sp, "crown");
                extra = "§d/cosmetiques";
            }
            case 10 -> {                                    // Carillon du Mécène
                world.playSound(null, BlockPos.ofFloored(pos),
                        SoundEvents.BLOCK_BELL_USE, SoundCategory.PLAYERS, 1f, 1.5f);
                world.playSound(null, BlockPos.ofFloored(pos),
                        SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, SoundCategory.PLAYERS, 1f, 0.8f);
                give(pl, new ItemStack(Items.BELL, 1));
                give(pl, new ItemStack(Items.NOTE_BLOCK, 3));
                give(pl, new ItemStack(Items.AMETHYST_BLOCK, 4));
            }
            case 11 -> {                                    // Livrée Cramoisie
                if (sp != null) Cosmetics.unlock(sp, "cape_crimson");
                extra = "§d/cosmetiques";
            }
            case 12 -> {                                    // Tricorne d'apparat
                if (sp != null) Cosmetics.unlock(sp, "tricorne");
                extra = "§d/cosmetiques";
            }
            case 13 -> {                                    // Monture Vespérale
                var horse = EntityType.HORSE.create(world);
                if (horse != null) {
                    horse.refreshPositionAndAngles(pos.x, pos.y + 0.2, pos.z,
                            rnd.nextFloat() * 360f, 0);
                    horse.setTame(true);
                    horse.setOwnerUuid(pl.getUuid());
                    horse.setCustomName(Text.literal("Monture Vespérale")
                            .formatted(Formatting.LIGHT_PURPLE));
                    world.spawnEntity(horse);
                }
                give(pl, new ItemStack(Items.SADDLE));
                give(pl, new ItemStack(Items.GOLDEN_HORSE_ARMOR));
                extra = "§a+ selle & barde";
            }
            case 14 -> {                                    // Escorte de Lueurs
                for (int i = 0; i < 3; i++) {
                    var allay = EntityType.ALLAY.create(world);
                    if (allay == null) continue;
                    allay.refreshPositionAndAngles(
                            pos.x + (rnd.nextDouble() - 0.5) * 2, pos.y + 1,
                            pos.z + (rnd.nextDouble() - 0.5) * 2, rnd.nextFloat() * 360f, 0);
                    world.spawnEntity(allay);
                }
                extra = "§b×3";
            }
            case 15 -> {                                    // Salve d'honneur
                // ATTENTION : on DONNE des fusées, on n'en LANCE aucune.
                // Aucune détonation déclenchée par le mod (règle « zéro explosion »).
                ItemStack rockets = new ItemStack(Items.FIREWORK_ROCKET, 12);
                named(rockets, "Salve d'honneur", Formatting.LIGHT_PURPLE,
                        "À tirer quand ça te chante.");
                give(pl, rockets);
            }
            case 16 -> {                                    // Vitrail Vespéral
                give(pl, new ItemStack(Items.PURPLE_STAINED_GLASS, 32));
                give(pl, new ItemStack(Items.SOUL_LANTERN, 6));
                give(pl, new ItemStack(Items.AMETHYST_SHARD, 12));
            }

            // ═══════════════════ CONFORT (17-27) ═══════════════════════════

            case 17 -> {                                    // Forge instantanée
                int fixed = repairAll(pl);
                extra = "§b" + fixed + " pièce" + (fixed > 1 ? "s" : "") + " à neuf";
            }
            case 18 -> {                                    // Souffle du retour
                give(pl, new ItemStack(Items.ENDER_PEARL, 6));
                buff(pl, StatusEffects.SLOW_FALLING, 20 * 300, 0);
                extra = "§b×6 §8· §7chute lente 5 min";
            }
            case 19 -> {                                    // Grand large
                int d = 20 * 360;
                buff(pl, StatusEffects.SPEED, d, 1);
                buff(pl, StatusEffects.WATER_BREATHING, d, 0);
                buff(pl, StatusEffects.NIGHT_VISION, d, 0);
                buff(pl, StatusEffects.DOLPHINS_GRACE, d, 0);
                extra = "§b6 min";
            }
            case 20 -> {                                    // Second souffle
                pl.setHealth(pl.getMaxHealth());
                pl.getHungerManager().setFoodLevel(20);
                pl.getHungerManager().setSaturationLevel(20f);
                buff(pl, StatusEffects.ABSORPTION, 20 * 180, 2);
                buff(pl, StatusEffects.REGENERATION, 20 * 20, 1);
                extra = "§c❤ §7plein";
            }
            case 21 -> {                                    // Illumination du Mécène
                if (sp != null) {
                    Jobs.Job j = Jobs.Job.values()[rnd.nextInt(Jobs.Job.values().length)];
                    int xp = 1400 + rnd.nextInt(1201);
                    Jobs.addXp(sp, j, xp);
                    sp.addExperienceLevels(25);
                    extra = "§b" + Jobs.displayName(j) + " §8· §a+" + xp + " xp";
                }
            }
            case 22 -> {                                    // Fortune de métier
                if (sp != null) {
                    for (Jobs.Job j : Jobs.Job.values()) Jobs.addXp(sp, j, 200 + rnd.nextInt(201));
                    extra = "§btous les métiers";
                }
            }
            case 23 -> {                                    // Clés du Bienfaiteur
                int n = 3 + rnd.nextInt(3);
                if (sp != null) Crates.giveKey(sp, n);
                extra = "§e×" + n;
            }
            case 24 -> {                                    // Laissez-passer
                give(pl, new ItemStack(HarborNewItems.LAB_TOKEN, 2 + rnd.nextInt(2)));
                give(pl, new ItemStack(HarborBlocks.DUNGEON_MAP, 1));
            }
            case 25 -> {                                    // Vivres du Mécène
                give(pl, new ItemStack(Items.ENCHANTED_GOLDEN_APPLE, 2));
                give(pl, new ItemStack(Items.GOLDEN_CARROT, 16));
                give(pl, new ItemStack(Items.CAKE, 2));
                buff(pl, StatusEffects.SATURATION, 20 * 10, 1);
            }
            case 26 -> {                                    // Ascension de saison
                if (sp != null) {
                    int n = 900 + rnd.nextInt(701);
                    BattlePass.addXp(sp, n, "Lucky Block Nitro");
                    extra = "§d+" + n + " xp de saison";
                }
            }
            case 27 -> {                                    // Cargaison de matériaux
                give(pl, new ItemStack(Items.OAK_PLANKS, 64));
                give(pl, new ItemStack(Items.IRON_BLOCK, 6));
                give(pl, new ItemStack(Items.GLASS, 64));
                give(pl, new ItemStack(Items.STRING, 32));
                give(pl, new ItemStack(HarborBlocks.ECHELONIUM, 8));
            }

            // ═══════════════════ RICHESSE (28-35) ══════════════════════════

            case 28 -> {                                    // Pluie d'Améthyste
                long n = 900 + rnd.nextInt(701);
                Gold.add(pl.getUuid(), n);
                rain(world, pos, rnd, new ItemStack(Items.AMETHYST_SHARD, 4), 8);
                extra = "§6+" + n + " " + Gold.SYMBOL;
            }
            case 29 -> {                                    // Dividende du Mécène
                long n = 8 + rnd.nextInt(11);
                CoinZ.add(pl.getUuid(), n);
                extra = "§d+" + n + " " + CoinZ.SYMBOL;
            }
            case 30 -> {                                    // Filon Vespéral
                give(pl, new ItemStack(HarborBlocks.ECHELONIUM, 10 + rnd.nextInt(7)));
                give(pl, new ItemStack(HarborBlocks.ECHELONIUM_ORE_ITEM, 4));
            }
            case 31 -> {                                    // Écrin de diamants
                rain(world, pos, rnd, new ItemStack(Items.DIAMOND, 1), 18 + rnd.nextInt(11));
                extra = "§b☄";
            }
            case 32 -> {                                    // Lingotière
                give(pl, new ItemStack(Items.GOLD_INGOT, 20 + rnd.nextInt(11)));
                give(pl, new ItemStack(Items.GOLD_BLOCK, 12));
            }
            case 33 -> {                                    // Coffre-fort du port
                long n = 1800 + rnd.nextInt(1101);
                Gold.add(pl.getUuid(), n);
                extra = "§6+" + n + " " + Gold.SYMBOL;
            }
            case 34 -> {                                    // Runes de faveur
                List<Item> runes = new ArrayList<>(HarborRunes.RUNE_ITEMS.values());
                if (!runes.isEmpty()) for (int i = 0; i < 2; i++)
                    give(pl, new ItemStack(runes.get(rnd.nextInt(runes.size()))));
            }
            case 35 -> {                                    // Accessoire de prestige
                List<Item> amu = new ArrayList<>();
                for (var e : Accessories.ITEMS.entrySet())
                    if (e.getKey().lootable) amu.add(e.getValue());
                if (!amu.isEmpty()) give(pl, new ItemStack(amu.get(rnd.nextInt(amu.size()))));
            }

            // ═══════════ CLIN D'ŒIL (36-39) — jamais de punition ═══════════
            // Le Nitro est adossé à un abonnement : on ne sanctionne PAS
            // quelqu'un qui soutient le serveur. Ces quatre issues sont
            // purement comiques et livrent TOUJOURS un lot de consolation.

            case 36 -> {                                    // Le Mécène est modeste
                give(pl, new ItemStack(Items.GOLD_INGOT, 1));
                Gold.add(pl.getUuid(), 120);
                extra = "§7un lingot. §8(et §6120 " + Gold.SYMBOL + "§8, quand même)";
            }
            case 37 -> {                                    // Confettis
                for (int i = 0; i < 5; i++)
                    world.spawnParticles(VESPER, pos.x, pos.y + 1.2 + i * 0.25, pos.z,
                            50, 1.2, 0.6, 1.2, 0.05);
                give(pl, new ItemStack(Items.CAKE, 1));
                extra = "§d🎉";
            }
            case 38 -> {                                    // Le perroquet du bienfaiteur
                var parrot = EntityType.PARROT.create(world);
                if (parrot != null) {
                    parrot.refreshPositionAndAngles(pos.x, pos.y + 1, pos.z,
                            rnd.nextFloat() * 360f, 0);
                    parrot.setTamed(true, true);
                    parrot.setOwner(pl);
                    world.spawnEntity(parrot);
                }
                give(pl, new ItemStack(Items.COOKIE, 4));
                extra = "§7il te suit.";
            }
            default -> {                                    // 39 : Note de remerciement
                ItemStack note = new ItemStack(Items.BOOK);
                named(note, "Note de remerciement", Formatting.LIGHT_PURPLE,
                        "« Merci de faire vivre le port. »",
                        "— la capitainerie");
                give(pl, note);
                Gold.add(pl.getUuid(), 200);
                extra = "§6+200 " + Gold.SYMBOL;
            }
        }

        announce(pl, outcome, extra);
    }

    // ══════════════════════════════ OUTILS ════════════════════════════════

    /** aura cosmétique personnelle : aucune stat, uniquement des particules. */
    private static void addAura(ServerPlayerEntity pl, int style, int ticks) {
        for (Aura a : AURAS) {
            if (!a.player.equals(pl.getUuid()) || a.style != style) continue;
            a.until = Math.max(a.until, tick) + ticks;      // cumul, pas de doublon
            return;
        }
        if (AURAS.size() >= AURA_CAP) return;
        AURAS.add(new Aura(pl.getUuid(), style, tick + ticks));
    }

    private static void emitAura(ServerPlayerEntity pl, int style) {
        ServerWorld w = pl.getServerWorld();
        double x = pl.getX(), y = pl.getY() + 0.15, z = pl.getZ();
        if (style == 0) {
            w.spawnParticles(VESPER, x, y + 0.9, z, 6, 0.42, 0.75, 0.42, 0.01);
        } else {
            w.spawnParticles(ParticleTypes.WITCH, x, y + 1.1, z, 3, 0.35, 0.6, 0.35, 0.0);
            w.spawnParticles(ParticleTypes.END_ROD, x, y + 0.2, z, 1, 0.3, 0.1, 0.3, 0.005);
        }
    }

    /** remet à neuf tout l'équipement porté et l'inventaire. */
    private static int repairAll(PlayerEntity pl) {
        int n = 0;
        var inv = pl.getInventory();
        for (List<ItemStack> part : List.of(inv.main, inv.armor, inv.offHand)) {
            for (ItemStack st : part) {
                if (st.isEmpty() || !st.isDamaged()) continue;
                st.setDamage(0);
                n++;
            }
        }
        return n;
    }

    /** nomme et documente une pile — les objets « signature » du Nitro. */
    private static void named(ItemStack st, String name, Formatting color, String... lore) {
        st.set(DataComponentTypes.CUSTOM_NAME, Text.literal(name).formatted(color));
        if (lore.length == 0) return;
        List<Text> lines = new ArrayList<>(lore.length);
        for (String l : lore) lines.add(Text.literal(l).formatted(Formatting.GRAY));
        st.set(DataComponentTypes.LORE, new LoreComponent(lines));
    }

    /** son + particules AVANT l'effet — palette violette, jamais celle du doré. */
    private static void fanfare(PlayerEntity pl, ServerWorld world, Vec3d pos, int outcome) {
        BlockPos bp = BlockPos.ofFloored(pos);
        int cat = category(outcome);
        if (cat == 0) {                                     // légendaire
            world.playSound(null, bp, SoundEvents.BLOCK_BEACON_POWER_SELECT,
                    SoundCategory.PLAYERS, 1f, 1.3f);
            world.playSound(null, bp, SoundEvents.ENTITY_PLAYER_LEVELUP,
                    SoundCategory.PLAYERS, 1f, 1.7f);
            world.spawnParticles(ParticleTypes.TOTEM_OF_UNDYING, pos.x, pos.y + 0.8, pos.z,
                    70, 0.8, 0.6, 0.8, 0.25);
            world.spawnParticles(VESPER, pos.x, pos.y + 0.8, pos.z, 90, 0.9, 0.8, 0.9, 0.03);
        } else if (cat == 4) {                              // clin d'œil
            world.playSound(null, bp, SoundEvents.BLOCK_NOTE_BLOCK_BIT.value(),
                    SoundCategory.PLAYERS, 0.9f, 1.4f);
            world.spawnParticles(ParticleTypes.WITCH, pos.x, pos.y + 0.7, pos.z,
                    22, 0.5, 0.4, 0.5, 0.01);
        } else {
            world.playSound(null, bp, SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME,
                    SoundCategory.PLAYERS, 1f, 1.1f);
            world.playSound(null, bp, SoundEvents.BLOCK_NOTE_BLOCK_CHIME.value(),
                    SoundCategory.PLAYERS, 0.7f, 1.6f);
            world.spawnParticles(VESPER, pos.x, pos.y + 0.7, pos.z, 55, 0.7, 0.6, 0.7, 0.02);
            world.spawnParticles(ParticleTypes.END_ROD, pos.x, pos.y + 0.7, pos.z,
                    14, 0.5, 0.5, 0.5, 0.02);
        }
    }

    /** actionbar : « ✦ Lucky Block Nitro — <nom de l'issue> » (+ détail). */
    private static void announce(PlayerEntity pl, int outcome, String extra) {
        String tag = switch (category(outcome)) {
            case 0 -> "§6★ LÉGENDAIRE";
            case 1 -> "§d✦ PRESTIGE";
            case 2 -> "§b✦ CONFORT";
            case 3 -> "§e✦ RICHESSE";
            default -> "§7• clin d'œil";
        };
        pl.sendMessage(Text.literal("§5✦ §dLucky Block Nitro §8· " + tag + " §8· §f"
                + NAMES[outcome] + (extra == null ? "" : " §8· " + extra)), true);
    }

    private static void give(PlayerEntity pl, ItemStack s) {
        if (!pl.giveItemStack(s)) pl.dropItem(s, false);
    }

    /** fait pleuvoir {@code n} exemplaires de la pile au-dessus du bloc cassé. */
    private static void rain(ServerWorld world, Vec3d pos, Random rnd, ItemStack proto, int n) {
        for (int i = 0; i < n; i++) {
            ItemEntity ie = new ItemEntity(world,
                    pos.x + (rnd.nextDouble() - 0.5) * 3.5,
                    pos.y + 3.5 + rnd.nextDouble() * 2,
                    pos.z + (rnd.nextDouble() - 0.5) * 3.5, proto.copy());
            ie.setVelocity(0, -0.08, 0);
            world.spawnEntity(ie);
        }
    }

    private static void buff(PlayerEntity pl,
                             RegistryEntry<net.minecraft.entity.effect.StatusEffect> e,
                             int dur, int amp) {
        pl.addStatusEffect(new StatusEffectInstance(e, dur, amp));
    }

    /** enchante une pile via le registre dynamique (1.21 : plus de constantes). */
    private static void ench(ServerWorld world, ItemStack st, String id, int lvl) {
        Identifier ident = Identifier.tryParse(id);
        if (ident == null) return;
        RegistryEntry<Enchantment> e = world.getRegistryManager()
                .get(RegistryKeys.ENCHANTMENT).getEntry(ident).orElse(null);
        if (e != null) st.addEnchantment(e, lvl);
    }

    /**
     * SYMBOLE de l'issue — l'item sur lequel les cinq rouleaux de la machine à
     * sous s'arrêtent. Appelé côté CLIENT : n'utilise que des items déjà
     * enregistrés, jamais d'état serveur.
     */
    public static Item icon(int outcome) {
        return switch (outcome) {
            // ── légendaires ──
            case 0 -> HarborNitro.MECENE_SET[1];
            case 1 -> Items.GOLD_BLOCK;
            case 2 -> Items.PURPLE_WOOL;
            case 3 -> Items.AMETHYST_SHARD;
            case 4 -> HarborBlocks.ZIRCON_INGOT;
            // ── prestige ──
            case 5 -> Items.AMETHYST_CLUSTER;
            case 6 -> Items.END_ROD;
            case 7 -> Items.PURPLE_BANNER;
            case 8 -> Items.PLAYER_HEAD;
            case 9 -> Items.GOLDEN_HELMET;
            case 10 -> Items.BELL;
            case 11 -> Items.RED_WOOL;
            case 12 -> Items.LEATHER_HELMET;
            case 13 -> Items.SADDLE;
            case 14 -> Items.ALLAY_SPAWN_EGG;
            case 15 -> Items.FIREWORK_ROCKET;
            case 16 -> Items.PURPLE_STAINED_GLASS;
            // ── confort ──
            case 17 -> Items.ANVIL;
            case 18 -> Items.ENDER_PEARL;
            case 19 -> Items.POTION;
            case 20 -> Items.GOLDEN_APPLE;
            case 21 -> Items.EXPERIENCE_BOTTLE;
            case 22 -> Items.IRON_PICKAXE;
            case 23 -> HarborBlocks.CRATE_KEY;
            case 24 -> HarborNewItems.LAB_TOKEN;
            case 25 -> Items.ENCHANTED_GOLDEN_APPLE;
            case 26 -> Items.NETHER_STAR;
            case 27 -> Items.CHEST;
            // ── richesse ──
            case 28 -> Items.AMETHYST_BLOCK;
            case 29 -> Items.ECHO_SHARD;
            case 30 -> HarborBlocks.ECHELONIUM;
            case 31 -> Items.DIAMOND;
            case 32 -> Items.GOLD_INGOT;
            case 33 -> Items.GOLD_NUGGET;
            case 34 -> Items.AMETHYST_SHARD;
            case 35 -> Items.HEART_OF_THE_SEA;
            // ── clin d'œil ──
            case 36 -> Items.GOLD_INGOT;
            case 37 -> Items.CAKE;
            case 38 -> Items.FEATHER;
            default -> Items.BOOK;
        };
    }
}
