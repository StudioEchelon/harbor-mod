package gg.echelon.harbor.game;

import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.HarborFisher;
import gg.echelon.harbor.HarborFoods;
import gg.echelon.harbor.HarborNewItems;
import gg.echelon.harbor.HarborRunes;
import gg.echelon.harbor.item.HarborKeys;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.LoreComponent;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.RegistryKey;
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

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * LES LUCKY BLOCKS DE MÉTIER — un bloc par métier ({@link Jobs.Job}), gagné à
 * CHAQUE montée de niveau du métier. Casser le bloc tire une des
 * {@value #COUNT} issues de la table du métier, toutes THÉMATISÉES (le bloc du
 * pêcheur donne des appâts et des poissons, celui du bûcheron du bois et des
 * haches, etc.).
 *
 * <h2>La révélation passe par la MÊME machine à sous que le lucky block doré</h2>
 * On ne duplique pas le moteur d'animation : le serveur tire l'issue ici, envoie
 * le MÊME {@code LuckySpinPayload} que {@link LuckyDrift} (avec, en plus, le
 * numéro du métier) et applique l'effet à la fin des rouleaux. L'écran
 * {@code LuckySlotScreen} lit alors les tables de ce fichier au lieu de celles
 * de {@link LuckyDrift}, et se teinte de la couleur du métier. Un seul écran,
 * un seul minutage, deux jeux de tables.
 *
 * <h2>Cadrage d'équilibrage — récompense de PROGRESSION, pas de puissance</h2>
 * <ul>
 *   <li>le bloc est gagné en jouant (1 par niveau de métier), <b>jamais vendu
 *       ni achetable</b> : rien de pay2win ;</li>
 *   <li>le ton est GÉNÉREUX — c'est une récompense de montée de niveau : 3
 *       jackpots, 20 issues de métier réellement désirables, 4 de richesse, et
 *       seulement 3 « clin d'œil » comiques qui livrent TOUJOURS une
 *       consolation en Or.</li>
 * </ul>
 *
 * <h2>Règles de sécurité maison — non négociables (héritées du classique)</h2>
 * <ul>
 *   <li><b>ZÉRO explosion, ZÉRO TNT</b>, aucune poudre à canon offerte ;</li>
 *   <li><b>ZÉRO bloc du joueur cassé ou posé</b> — ni {@code breakBlock} ni
 *       {@code setBlockState} ici ;</li>
 *   <li><b>ZÉRO feu, ZÉRO mob hostile.</b> Aucune entité n'est invoquée.</li>
 * </ul>
 */
public final class JobLucky {

    public static final int COUNT = 30;

    private static final int FIRST_THEME = 3;    // 0-2   jackpot
    private static final int FIRST_WEALTH = 23;  // 23-26 richesse
    private static final int FIRST_WINK = 27;    // 27-29 clin d'œil

    /** poids partagés par les 5 tables — somme = 210. */
    private static final int[] WEIGHTS = {
            4, 3, 3,                                       // jackpot    →  10
            8, 8, 8, 8, 8, 8, 8, 8, 8, 8,                  // métier     →  80
            8, 8, 8, 8, 8, 8, 8, 8, 8, 8,                  // métier     →  80
            7, 7, 7, 7,                                    // richesse   →  28
            4, 4, 4,                                       // clin d'œil →  12
    };

    private static final int TOTAL_WEIGHT;

    /** NOMS — [métier (ordinal Jobs.Job)][issue]. L'ordre EST l'index. */
    public static final String[][] NAMES = {
            { // ── MINEUR ──
                "Filon d'Échelonium", "Pioche du contremaître", "Coffre du chantier",
                "Veine de diamants", "Poche d'or", "Coffre à fer",
                "Caisse de charbon", "Ferraille brute", "Cuivre luisant",
                "Or brut", "Lapis et redstone", "Géode d'améthyste",
                "Lingots de Zircon", "Casque de Zircon", "Panoplie de chantier",
                "Pioche de secours", "Pioche du collectionneur", "Chariot de mine",
                "Jeton de laboratoire", "Vision des profondeurs", "Rune ancienne",
                "Éclairage de galerie", "Provisions de mine",
                "Prime du contremaître", "Salaire double", "Bourse de la guilde",
                "Coffre-fort du chantier",
                "Caillou porte-bonheur", "Gravats", "Casse-croûte du mineur",
            },
            { // ── BÛCHERON ──
                "Hache du maître bûcheron", "Cargaison de bois précieux", "Coffre de la scierie",
                "Réserve de chêne", "Bois du nord", "Bois exotiques",
                "Bosquet de cerisiers", "Pousses rares", "Charpente prête",
                "Récolte de la canopée", "Sous-bois généreux", "Bambou et cordages",
                "Lanternes de veillée", "Ruche sauvage", "Tenue de forestier",
                "Hache de secours", "Scie à soie", "Atelier du menuisier",
                "Jardin suspendu", "Vigueur du bûcheron", "Rune ancienne",
                "Coffres et tonneaux", "Repas du camp",
                "Prime de la scierie", "Cernes comptées", "Bourse de la guilde",
                "Coffre-fort de la scierie",
                "Écharde", "Tas de feuilles", "Goûter volé par l'écureuil",
            },
            { // ── CHASSEUR ──
                "Arc du traqueur", "Trophée du grand gibier", "Arbalète du braconnier",
                "Carquois garni", "Lame affûtée", "Munitions du chasseur",
                "Arme de contrebande", "Ration du trappeur", "Filins et laisses",
                "Cuirs tannés", "Panoplie du traqueur", "Bouclier renforcé",
                "Œil de lynx", "Fortifiant de chasse", "Longue-vue du guetteur",
                "Trophées d'os", "Flèches spectrales", "Sonar du guetteur",
                "Compagnon de chasse", "Clés rouillées", "Rune ancienne",
                "Vivres et remèdes", "Gilet du guetteur",
                "Prime du guet", "Récits de chasse", "Bourse de la guilde",
                "Coffre-fort du pavillon",
                "Fausse piste", "Plumes au vent", "Un lapin te nargue",
            },
            { // ── PÊCHEUR ──
                "Canne du vieux loup de mer", "Trident des abysses", "Perle des abysses",
                "Boîte d'appâts", "Leurres de concours", "Canne des abysses",
                "Couteau à filets", "Banc de poissons rares", "Prises d'exception",
                "Filets du matin", "Casiers et nasses", "Encre et tentacules",
                "Trésor remonté", "Chapeau de pêcheur", "Casque de plongée",
                "Grâce du dauphin", "Sushis du chef", "Trésor de corail",
                "Seaux vivants", "Foëne du marin", "Rune ancienne",
                "Barque et provisions", "Perles de nacre",
                "Prime de la criée", "Histoires de pêche", "Bourse de la guilde",
                "Coffre-fort de la criée",
                "Vieille botte", "Paquet d'algues", "Un poisson-globe te fixe",
            },
            { // ── AGRICULTEUR ──
                "Houe du maître fermier", "Corne d'abondance", "Grange du fermier",
                "Sacs de semences", "Graines exotiques", "Récolte du verger",
                "Bananeraie", "Noix de coco", "Poulailler garni",
                "Farine et fournil", "Engrais riche", "Ruche bourdonnante",
                "Tenue du fermier", "Outils de la ferme", "Cheptel",
                "Vigueur paysanne", "Serre à melons", "Jardin fleuri",
                "Cannes et cactus", "Réserve de la ferme", "Rune ancienne",
                "Festin du marché", "Marmite du fermier",
                "Prime du marché", "Almanach du fermier", "Bourse de la guilde",
                "Coffre-fort de la grange",
                "Mauvaises herbes", "Épouvantail", "Une poule s'invite",
            },
    };

    /** DESCRIPTIONS COURTES — même indexation que {@link #NAMES}. */
    public static final String[][] DESCS = {
            { // mineur
                "8 à 14 Échelonium et 4 minerais bruts.",
                "Pioche diamant Efficacité V, Fortune III, Solidité III, Raccommodage.",
                "Un trésor doré, un bloc de diamant et 400 à 700 Or.",
                "6 à 10 diamants.",
                "12 à 20 lingots d'or.",
                "24 à 40 lingots de fer.",
                "64 charbons et 32 torches.",
                "24 à 40 fer brut.",
                "32 à 48 cuivre brut.",
                "12 à 20 or brut.",
                "32 lapis et 32 redstone.",
                "16 à 24 éclats et 2 blocs d'améthyste.",
                "5 à 8 lingots de zircon.",
                "Le casque en Zircon.",
                "Casque et plastron en fer Protection III, Solidité III.",
                "Pioche en fer Efficacité IV, Fortune II, Solidité III.",
                "Pioche diamant Toucher de soie, Solidité III.",
                "Un wagonnet, 32 rails, 8 rails alimentés, 16 torches.",
                "1 à 2 jetons de laboratoire et 6 émeraudes.",
                "10 min de vision nocturne, 6 min de célérité II, résistance.",
                "Une rune ancienne au hasard.",
                "16 lanternes, 32 torches et 16 échafaudages.",
                "16 pains, 16 steaks et 3 pommes dorées.",
                "250 à 500 Or.",
                "300 à 600 xp de Mineur.",
                "500 à 900 Or.",
                "200 Or, 200 xp de Mineur et 8 niveaux d'expérience.",
                "Un silex fétiche… et 80 Or.",
                "32 pierres taillées et 80 Or de dédommagement.",
                "Un pain, la saturation… et 80 Or.",
            },
            { // bûcheron
                "Hache diamant Efficacité V, Solidité III, Raccommodage.",
                "64 bûches de cerisier, 64 de chêne noir, 32 de palétuvier.",
                "Un trésor doré, 64 planches et 400 à 700 Or.",
                "64 bûches de chêne.",
                "48 bûches de sapin et 32 de bouleau.",
                "32 bûches d'acajou et 32 d'acacia.",
                "48 bûches de cerisier et 4 pousses.",
                "4 pousses de chaque essence, 7 essences.",
                "128 planches, 64 bâtons et 32 dalles.",
                "24 pommes et 3 pommes dorées.",
                "16 champignons rouges, 16 bruns et 8 blocs de mousse.",
                "64 bambous, 32 ficelles et 16 échafaudages.",
                "64 torches et 8 lanternes.",
                "2 nids d'abeilles, 6 rayons et 4 fioles de miel.",
                "Tunique et bottes en cuir Protection II, Solidité III.",
                "Hache en fer Efficacité IV, Solidité III.",
                "Hache diamant Toucher de soie, Solidité III.",
                "Un établi, 4 coffres, 2 tonneaux et 64 planches.",
                "8 azalées fleuries, 8 mousses, 16 lianes, 8 baies lumineuses.",
                "8 min de célérité II, 4 min de force, saturation.",
                "Une rune ancienne au hasard.",
                "6 coffres, 4 tonneaux et 4 bibliothèques.",
                "16 pains, 12 steaks et 2 gâteaux.",
                "250 à 500 Or.",
                "300 à 600 xp de Bûcheron.",
                "500 à 900 Or.",
                "200 Or, 200 xp de Bûcheron et 8 niveaux d'expérience.",
                "Un bâton légendaire… et 80 Or.",
                "32 feuillages et 80 Or de dédommagement.",
                "Un cookie rescapé… et 80 Or.",
            },
            { // chasseur
                "Arc Puissance V, Projectile infini, Solidité III et 64 flèches.",
                "Un trophée gravé à ton nom et 500 à 900 Or.",
                "Arbalète Charge rapide III, Salve, Perforation IV, Solidité III.",
                "96 flèches et 16 flèches spectrales.",
                "Épée diamant Tranchant IV, Butin III, Solidité III.",
                "48 balles légères, 24 lourdes et 24 cartouches.",
                "Une arme à feu au hasard, plus ses munitions.",
                "24 steaks, 16 poulets et 12 moutons rôtis.",
                "16 toiles, 32 ficelles et 8 laisses.",
                "32 cuirs et 8 peaux de lapin.",
                "Panoplie de cuir Protection II, Protection projectiles II.",
                "Bouclier Solidité III et Raccommodage.",
                "12 min de vision nocturne et 6 min de vitesse II.",
                "5 min de force II, régénération, absorption II, résistance.",
                "Une longue-vue, une boussole et 4 étiquettes.",
                "32 os et 16 poudres d'os.",
                "32 flèches spectrales et 32 flèches.",
                "Un sonar et une longue-vue.",
                "6 laisses, 8 os et 2 étiquettes.",
                "3 clés rouillées et une carte de donjon.",
                "Une rune ancienne au hasard.",
                "3 pommes dorées et 8 carottes dorées.",
                "Le gilet de flottaison et 16 flèches.",
                "250 à 500 Or.",
                "300 à 600 xp de Chasseur.",
                "500 à 900 Or.",
                "200 Or, 200 xp de Chasseur et 8 niveaux d'expérience.",
                "Une boussole qui ne mène nulle part… et 80 Or.",
                "32 plumes et 80 Or de dédommagement.",
                "Une patte de lapin… et 80 Or.",
            },
            { // pêcheur
                "Canne Appât III, Chance de la mer III, Solidité III, Raccommodage.",
                "Trident Loyauté III, Empalement IV, Solidité III.",
                "Un cœur de la mer, 6 nacres, 3 nautiles et 400 à 700 Or.",
                "16 vers de vase, 16 crevettes, 8 appâts lumineux, 4 d'œufs.",
                "4 leurres chromés et 8 appâts d'œufs.",
                "La canne des abysses.",
                "Le couteau à filets et 16 filets de poisson.",
                "12 poissons tropicaux, 8 poissons-globes, 8 saumons, 8 morues.",
                "6 poissons-lanternes, 4 baudroies, 4 viandes de requin.",
                "24 morues et 16 filets de poisson.",
                "3 nasses à poissons et 2 filets de pêche.",
                "16 poches d'encre et 8 encres luisantes.",
                "5 nautiles, une carte au trésor et 2 clés rouillées.",
                "Le chapeau de pêcheur et 6 nacres.",
                "Le casque de plongée.",
                "10 min de grâce du dauphin et d'apnée, 5 min de conduit.",
                "12 sushis, 8 brochettes et 6 soupes de corail.",
                "8 éclats et 8 cristaux de prismarine, 4 cornichons, 3 lanternes.",
                "Un seau de morue, un de poisson tropical, un d'axolotl.",
                "La foëne du marin et 8 nacres.",
                "Une rune ancienne au hasard.",
                "Une barque et 12 biscuits de mer.",
                "10 à 16 nacres.",
                "250 à 500 Or.",
                "300 à 600 xp de Pêcheur.",
                "500 à 900 Or.",
                "200 Or, 200 xp de Pêcheur et 8 niveaux d'expérience.",
                "Une vieille botte détrempée… et 80 Or.",
                "32 algues et 80 Or de dédommagement.",
                "Un poisson-globe très concerné… et 80 Or.",
            },
            { // agriculteur
                "Houe diamant Efficacité V, Fortune III, Solidité III, Raccommodage.",
                "32 carottes dorées, 6 pommes dorées et 1 pomme dorée enchantée.",
                "Un trésor doré, 20 bottes de foin et 400 à 700 Or.",
                "48 graines de blé, 24 carottes, 24 pommes de terre, 16 betteraves.",
                "16 graines de melon, 16 de citrouille, 8 cacao, 8 baies lumineuses.",
                "32 pommes, 16 baies sucrées et 8 melons.",
                "24 bananes et 3 bananiers à planter.",
                "12 noix de coco entières et 8 noix de coco.",
                "16 œufs, 8 œufs de mouette et 8 poulets rôtis.",
                "64 blés, 24 pains, 4 gâteaux et 8 cookies.",
                "64 poudres d'os et 8 composteurs.",
                "2 nids d'abeilles, 8 rayons et 6 fioles de miel.",
                "Chapeau et tunique en cuir Protection II, Solidité III.",
                "Houe et cisailles en fer enchantées, plus 4 seaux.",
                "4 laisses, 4 étiquettes, 16 bottes de foin et une selle.",
                "5 min d'absorption II, régénération, vie augmentée, saturation.",
                "16 melons, 16 citrouilles et 8 tartes à la citrouille.",
                "16 azalées fleuries, 16 mousses et 4 jardinières marines.",
                "32 cannes à sucre, 16 cactus et 16 papiers.",
                "12 tonneaux, 6 coffres et 4 composteurs.",
                "Une rune ancienne au hasard.",
                "6 pommes dorées et 24 carottes dorées.",
                "8 ragoûts du marin, 8 jus de fruits et 12 pains.",
                "250 à 500 Or.",
                "300 à 600 xp d'Agriculteur.",
                "500 à 900 Or.",
                "200 Or, 200 xp d'Agriculteur et 8 niveaux d'expérience.",
                "Une poignée de graines… et 80 Or.",
                "Une citrouille de compagnie et 80 Or.",
                "16 œufs bien frais… et 80 Or.",
            },
    };

    static {
        // garde-fou : une table déséquilibrée casse au chargement, pas en jeu.
        if (NAMES.length != Jobs.Job.values().length || DESCS.length != NAMES.length)
            throw new IllegalStateException("JobLucky : tables ≠ nombre de métiers");
        for (int j = 0; j < NAMES.length; j++)
            if (NAMES[j].length != COUNT || DESCS[j].length != COUNT)
                throw new IllegalStateException("JobLucky : table du métier " + j
                        + " incomplète (" + NAMES[j].length + "/" + DESCS[j].length + ")");
        if (WEIGHTS.length != COUNT)
            throw new IllegalStateException("JobLucky : " + COUNT + " issues mais "
                    + WEIGHTS.length + " poids");
        int s = 0;
        for (int w : WEIGHTS) s += w;
        TOTAL_WEIGHT = s;
    }

    private JobLucky() {}

    /** 0 jackpot · 1 métier · 2 richesse · 3 clin d'œil. */
    public static int category(int outcome) {
        if (outcome < FIRST_THEME) return 0;
        if (outcome < FIRST_WEALTH) return 1;
        if (outcome < FIRST_WINK) return 2;
        return 3;
    }

    public static int[] weightsCopy() { return WEIGHTS.clone(); }

    public static int totalWeight() { return TOTAL_WEIGHT; }

    // ═══════ ISSUES EN ATTENTE DE RÉVÉLATION (machine à sous partagée) ═════

    /** même minutage que le lucky block doré : c'est le MÊME écran. */
    private static final int SPIN_TICKS = LuckyDrift.SPIN_MS / 50 + 2;

    private record Pending(java.util.UUID player, RegistryKey<World> dim, Vec3d pos,
                           Jobs.Job job, int outcome, long due) {}

    private static final List<Pending> PENDING = new ArrayList<>();
    private static long tick;
    private static boolean inited;

    /**
     * planificateur — appelé par {@code HarborJobLucky.init()}. On ne réenregistre
     * AUCUN type de paquet ici : {@link LuckyDrift#init()} l'a déjà fait, on
     * réutilise {@code LuckySpinPayload} tel quel (avec le champ métier).
     */
    public static void init() {
        if (inited) return;
        inited = true;

        ServerTickEvents.END_SERVER_TICK.register(srv -> {
            tick++;
            if (PENDING.isEmpty()) return;
            Iterator<Pending> ip = PENDING.iterator();
            while (ip.hasNext()) {
                Pending p = ip.next();
                if (tick < p.due()) continue;
                ip.remove();
                resolve(srv, p);
            }
        });

        // ── ANTI-PERTE DE RÉCOMPENSE : déconnexion pendant les rouleaux ──
        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.DISCONNECT
                .register((handler, srv) -> {
                    java.util.UUID id = handler.getPlayer().getUuid();
                    Iterator<Pending> ip = PENDING.iterator();
                    while (ip.hasNext()) {
                        Pending p = ip.next();
                        if (!p.player().equals(id)) continue;
                        ip.remove();
                        resolve(srv, p);
                    }
                });

        ServerLifecycleEvents.SERVER_STOPPING.register(srv -> {
            for (Pending p : PENDING) resolve(srv, p);
            PENDING.clear();
        });
    }

    /** applique une issue en attente — une seule fois, jamais deux. */
    private static void resolve(MinecraftServer srv, Pending p) {
        ServerPlayerEntity pl = srv.getPlayerManager().getPlayer(p.player());
        if (pl == null) return;
        ServerWorld w = srv.getWorld(p.dim());
        if (w == null) w = pl.getServerWorld();
        Vec3d at = pl.getServerWorld() == w ? pl.getPos() : p.pos();
        apply(p.job(), pl, w, at, w.random, p.outcome());
    }

    // ══════════════════════════ POINT D'ENTRÉE ════════════════════════════

    /**
     * LE JOUEUR VIENT DE CASSER UN LUCKY BLOCK DE MÉTIER. Tirage serveur, envoi
     * de l'issue au client qui joue la machine à sous, application à la fin des
     * rouleaux (le serveur garde son propre minuteur : fermer l'écran, mourir ou
     * se déconnecter ne change rien).
     */
    public static int trigger(Jobs.Job job, PlayerEntity pl, ServerWorld world, Vec3d pos) {
        int outcome = pick(world.random);

        if (pl instanceof ServerPlayerEntity sp) {
            net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(sp,
                    new gg.echelon.harbor.network.LuckySpinPayload(
                            (byte) outcome, LuckyDrift.SPIN_MS, (byte) job.ordinal()));
            world.playSound(null, BlockPos.ofFloored(pos),
                    SoundEvents.BLOCK_NOTE_BLOCK_HAT.value(), SoundCategory.PLAYERS, 0.8f, 1.4f);
            PENDING.add(new Pending(sp.getUuid(), world.getRegistryKey(), pos, job,
                    outcome, tick + SPIN_TICKS));
        } else {
            apply(job, pl, world, pos, world.random, outcome);
        }
        return outcome;
    }

    /** clic droit sur le bloc posé : ouvre le CATALOGUE sur l'onglet du métier. */
    public static void describe(ServerPlayerEntity sp, Jobs.Job job) {
        net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(sp,
                new gg.echelon.harbor.network.LuckyCatalogPayload(
                        LuckyDrift.weightsCopy(), weightsCopy(), (byte) (job.ordinal() + 1)));
    }

    /** « du Mineur », « de l'Agriculteur »… — partagé avec l'annonce. */
    public static String du(Jobs.Job j) {
        return j == Jobs.Job.AGRICULTEUR ? "de l'Agriculteur" : "du " + Jobs.displayName(j);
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

    // ═════════════════════════════ LES ISSUES ═════════════════════════════

    private static void apply(Jobs.Job job, PlayerEntity pl, ServerWorld world,
                              Vec3d pos, Random rnd, int outcome) {
        ServerPlayerEntity sp = pl instanceof ServerPlayerEntity s ? s : null;
        fanfare(world, pos, outcome);
        String extra = switch (job) {
            case MINEUR -> mineur(pl, sp, world, rnd, outcome);
            case BUCHERON -> bucheron(pl, sp, world, rnd, outcome);
            case CHASSEUR -> chasseur(pl, sp, world, rnd, outcome);
            case PECHEUR -> pecheur(pl, sp, world, rnd, outcome);
            case AGRICULTEUR -> agriculteur(pl, sp, world, rnd, outcome);
        };
        announce(pl, job, outcome, extra);
    }

    // ────────────────────────────── MINEUR ────────────────────────────────

    private static String mineur(PlayerEntity pl, ServerPlayerEntity sp,
                                 ServerWorld w, Random rnd, int o) {
        switch (o) {
            case 0 -> {                                     // JACKPOT
                give(pl, new ItemStack(HarborBlocks.ECHELONIUM, 8 + rnd.nextInt(7)));
                give(pl, new ItemStack(HarborBlocks.ECHELONIUM_ORE_ITEM, 4));
            }
            case 1 -> {                                     // JACKPOT
                ItemStack pick = new ItemStack(Items.DIAMOND_PICKAXE);
                ench(w, pick, "minecraft:efficiency", 5);
                ench(w, pick, "minecraft:fortune", 3);
                ench(w, pick, "minecraft:unbreaking", 3);
                ench(w, pick, "minecraft:mending", 1);
                named(pick, "Pioche du contremaître", Formatting.GOLD,
                        "Gagnée à la sueur du front.");
                give(pl, pick);
            }
            case 2 -> {                                     // JACKPOT
                give(pl, new ItemStack(HarborBlocks.GOLDEN_TREASURE, 1));
                give(pl, new ItemStack(Items.DIAMOND_BLOCK, 1));
                return gold(pl, 400 + rnd.nextInt(301));
            }
            case 3 -> give(pl, new ItemStack(Items.DIAMOND, 6 + rnd.nextInt(5)));
            case 4 -> give(pl, new ItemStack(Items.GOLD_INGOT, 12 + rnd.nextInt(9)));
            case 5 -> give(pl, new ItemStack(Items.IRON_INGOT, 24 + rnd.nextInt(17)));
            case 6 -> {
                give(pl, new ItemStack(Items.COAL, 64));
                give(pl, new ItemStack(Items.TORCH, 32));
            }
            case 7 -> give(pl, new ItemStack(Items.RAW_IRON, 24 + rnd.nextInt(17)));
            case 8 -> give(pl, new ItemStack(Items.RAW_COPPER, 32 + rnd.nextInt(17)));
            case 9 -> give(pl, new ItemStack(Items.RAW_GOLD, 12 + rnd.nextInt(9)));
            case 10 -> {
                give(pl, new ItemStack(Items.LAPIS_LAZULI, 32));
                give(pl, new ItemStack(Items.REDSTONE, 32));
            }
            case 11 -> {
                give(pl, new ItemStack(Items.AMETHYST_SHARD, 16 + rnd.nextInt(9)));
                give(pl, new ItemStack(Items.AMETHYST_BLOCK, 2));
            }
            case 12 -> give(pl, new ItemStack(HarborBlocks.ZIRCON_INGOT, 5 + rnd.nextInt(4)));
            case 13 -> give(pl, new ItemStack(HarborBlocks.ZIRCON_HELMET, 1));
            case 14 -> {
                ItemStack helm = new ItemStack(Items.IRON_HELMET);
                ItemStack ches = new ItemStack(Items.IRON_CHESTPLATE);
                for (ItemStack st : new ItemStack[]{helm, ches}) {
                    ench(w, st, "minecraft:protection", 3);
                    ench(w, st, "minecraft:unbreaking", 3);
                }
                named(helm, "Casque de chantier", Formatting.YELLOW);
                named(ches, "Plastron de chantier", Formatting.YELLOW);
                give(pl, helm); give(pl, ches);
            }
            case 15 -> {
                ItemStack pick = new ItemStack(Items.IRON_PICKAXE);
                ench(w, pick, "minecraft:efficiency", 4);
                ench(w, pick, "minecraft:fortune", 2);
                ench(w, pick, "minecraft:unbreaking", 3);
                named(pick, "Pioche de secours", Formatting.AQUA);
                give(pl, pick);
            }
            case 16 -> {
                ItemStack pick = new ItemStack(Items.DIAMOND_PICKAXE);
                ench(w, pick, "minecraft:silk_touch", 1);
                ench(w, pick, "minecraft:unbreaking", 3);
                named(pick, "Pioche du collectionneur", Formatting.LIGHT_PURPLE,
                        "Elle prend le bloc, pas les morceaux.");
                give(pl, pick);
            }
            case 17 -> {
                give(pl, new ItemStack(Items.MINECART, 1));
                give(pl, new ItemStack(Items.RAIL, 32));
                give(pl, new ItemStack(Items.POWERED_RAIL, 8));
                give(pl, new ItemStack(Items.TORCH, 16));
            }
            case 18 -> {
                give(pl, new ItemStack(HarborNewItems.LAB_TOKEN, 1 + (rnd.nextInt(2))));
                give(pl, new ItemStack(Items.EMERALD, 6));
            }
            case 19 -> {
                buff(pl, StatusEffects.NIGHT_VISION, 20 * 600, 0);
                buff(pl, StatusEffects.HASTE, 20 * 360, 1);
                buff(pl, StatusEffects.RESISTANCE, 20 * 180, 0);
                return "§b10 min";
            }
            case 20 -> { return rune(pl, rnd); }
            case 21 -> {
                give(pl, new ItemStack(Items.LANTERN, 16));
                give(pl, new ItemStack(Items.TORCH, 32));
                give(pl, new ItemStack(Items.SCAFFOLDING, 16));
            }
            case 22 -> {
                give(pl, new ItemStack(Items.BREAD, 16));
                give(pl, new ItemStack(Items.COOKED_BEEF, 16));
                give(pl, new ItemStack(Items.GOLDEN_APPLE, 3));
            }
            case 23 -> { return gold(pl, 250 + rnd.nextInt(251)); }
            case 24 -> { return jobXp(sp, Jobs.Job.MINEUR, 300 + rnd.nextInt(301)); }
            case 25 -> { return gold(pl, 500 + rnd.nextInt(401)); }
            case 26 -> { return vault(pl, sp, Jobs.Job.MINEUR); }
            case 27 -> {
                ItemStack flint = new ItemStack(Items.FLINT);
                named(flint, "Caillou porte-bonheur", Formatting.GRAY,
                        "Il te sourit, à sa manière.");
                give(pl, flint);
                return gold(pl, 80);
            }
            case 28 -> {
                give(pl, new ItemStack(Items.COBBLESTONE, 32));
                return gold(pl, 80);
            }
            default -> {
                give(pl, new ItemStack(Items.BREAD, 1));
                buff(pl, StatusEffects.SATURATION, 20 * 8, 1);
                return gold(pl, 80);
            }
        }
        return null;
    }

    // ───────────────────────────── BÛCHERON ───────────────────────────────

    private static String bucheron(PlayerEntity pl, ServerPlayerEntity sp,
                                   ServerWorld w, Random rnd, int o) {
        switch (o) {
            case 0 -> {                                     // JACKPOT
                ItemStack axe = new ItemStack(Items.DIAMOND_AXE);
                ench(w, axe, "minecraft:efficiency", 5);
                ench(w, axe, "minecraft:unbreaking", 3);
                ench(w, axe, "minecraft:mending", 1);
                named(axe, "Hache du maître bûcheron", Formatting.GOLD,
                        "Elle chante dans le bois.");
                give(pl, axe);
            }
            case 1 -> {                                     // JACKPOT
                give(pl, new ItemStack(Items.CHERRY_LOG, 64));
                give(pl, new ItemStack(Items.DARK_OAK_LOG, 64));
                give(pl, new ItemStack(Items.MANGROVE_LOG, 32));
            }
            case 2 -> {                                     // JACKPOT
                give(pl, new ItemStack(HarborBlocks.GOLDEN_TREASURE, 1));
                give(pl, new ItemStack(Items.OAK_PLANKS, 64));
                return gold(pl, 400 + rnd.nextInt(301));
            }
            case 3 -> give(pl, new ItemStack(Items.OAK_LOG, 64));
            case 4 -> {
                give(pl, new ItemStack(Items.SPRUCE_LOG, 48));
                give(pl, new ItemStack(Items.BIRCH_LOG, 32));
            }
            case 5 -> {
                give(pl, new ItemStack(Items.JUNGLE_LOG, 32));
                give(pl, new ItemStack(Items.ACACIA_LOG, 32));
            }
            case 6 -> {
                give(pl, new ItemStack(Items.CHERRY_LOG, 48));
                give(pl, new ItemStack(Items.CHERRY_SAPLING, 4));
            }
            case 7 -> {
                give(pl, new ItemStack(Items.OAK_SAPLING, 4));
                give(pl, new ItemStack(Items.SPRUCE_SAPLING, 4));
                give(pl, new ItemStack(Items.BIRCH_SAPLING, 4));
                give(pl, new ItemStack(Items.JUNGLE_SAPLING, 4));
                give(pl, new ItemStack(Items.ACACIA_SAPLING, 4));
                give(pl, new ItemStack(Items.DARK_OAK_SAPLING, 4));
                give(pl, new ItemStack(Items.CHERRY_SAPLING, 4));
            }
            case 8 -> {
                give(pl, new ItemStack(Items.OAK_PLANKS, 64));
                give(pl, new ItemStack(Items.OAK_PLANKS, 64));
                give(pl, new ItemStack(Items.STICK, 64));
                give(pl, new ItemStack(Items.OAK_SLAB, 32));
            }
            case 9 -> {
                give(pl, new ItemStack(Items.APPLE, 24));
                give(pl, new ItemStack(Items.GOLDEN_APPLE, 3));
            }
            case 10 -> {
                give(pl, new ItemStack(Items.RED_MUSHROOM, 16));
                give(pl, new ItemStack(Items.BROWN_MUSHROOM, 16));
                give(pl, new ItemStack(Items.MOSS_BLOCK, 8));
            }
            case 11 -> {
                give(pl, new ItemStack(Items.BAMBOO, 64));
                give(pl, new ItemStack(Items.STRING, 32));
                give(pl, new ItemStack(Items.SCAFFOLDING, 16));
            }
            case 12 -> {
                give(pl, new ItemStack(Items.TORCH, 64));
                give(pl, new ItemStack(Items.LANTERN, 8));
            }
            case 13 -> {
                give(pl, new ItemStack(Items.BEE_NEST, 2));
                give(pl, new ItemStack(Items.HONEYCOMB, 6));
                give(pl, new ItemStack(Items.HONEY_BOTTLE, 4));
            }
            case 14 -> {
                ItemStack tunic = new ItemStack(Items.LEATHER_CHESTPLATE);
                ItemStack boots = new ItemStack(Items.LEATHER_BOOTS);
                for (ItemStack st : new ItemStack[]{tunic, boots}) {
                    ench(w, st, "minecraft:protection", 2);
                    ench(w, st, "minecraft:unbreaking", 3);
                }
                named(tunic, "Tenue de forestier", Formatting.DARK_GREEN);
                named(boots, "Bottes de forestier", Formatting.DARK_GREEN);
                give(pl, tunic); give(pl, boots);
            }
            case 15 -> {
                ItemStack axe = new ItemStack(Items.IRON_AXE);
                ench(w, axe, "minecraft:efficiency", 4);
                ench(w, axe, "minecraft:unbreaking", 3);
                named(axe, "Hache de secours", Formatting.AQUA);
                give(pl, axe);
            }
            case 16 -> {
                ItemStack axe = new ItemStack(Items.DIAMOND_AXE);
                ench(w, axe, "minecraft:silk_touch", 1);
                ench(w, axe, "minecraft:unbreaking", 3);
                named(axe, "Scie à soie", Formatting.LIGHT_PURPLE,
                        "Elle emporte la ruche avec les abeilles.");
                give(pl, axe);
            }
            case 17 -> {
                give(pl, new ItemStack(Items.CRAFTING_TABLE, 1));
                give(pl, new ItemStack(Items.CHEST, 4));
                give(pl, new ItemStack(Items.BARREL, 2));
                give(pl, new ItemStack(Items.OAK_PLANKS, 64));
            }
            case 18 -> {
                give(pl, new ItemStack(Items.FLOWERING_AZALEA, 8));
                give(pl, new ItemStack(Items.MOSS_BLOCK, 8));
                give(pl, new ItemStack(Items.VINE, 16));
                give(pl, new ItemStack(Items.GLOW_BERRIES, 8));
            }
            case 19 -> {
                buff(pl, StatusEffects.HASTE, 20 * 480, 1);
                buff(pl, StatusEffects.STRENGTH, 20 * 240, 0);
                buff(pl, StatusEffects.SATURATION, 20 * 8, 1);
                return "§b8 min";
            }
            case 20 -> { return rune(pl, rnd); }
            case 21 -> {
                give(pl, new ItemStack(Items.CHEST, 6));
                give(pl, new ItemStack(Items.BARREL, 4));
                give(pl, new ItemStack(Items.BOOKSHELF, 4));
            }
            case 22 -> {
                give(pl, new ItemStack(Items.BREAD, 16));
                give(pl, new ItemStack(Items.COOKED_BEEF, 12));
                give(pl, new ItemStack(Items.CAKE, 2));
            }
            case 23 -> { return gold(pl, 250 + rnd.nextInt(251)); }
            case 24 -> { return jobXp(sp, Jobs.Job.BUCHERON, 300 + rnd.nextInt(301)); }
            case 25 -> { return gold(pl, 500 + rnd.nextInt(401)); }
            case 26 -> { return vault(pl, sp, Jobs.Job.BUCHERON); }
            case 27 -> {
                ItemStack stick = new ItemStack(Items.STICK);
                named(stick, "Écharde", Formatting.GRAY, "Aïe.");
                give(pl, stick);
                return gold(pl, 80);
            }
            case 28 -> {
                give(pl, new ItemStack(Items.OAK_LEAVES, 32));
                return gold(pl, 80);
            }
            default -> {
                ItemStack cookie = new ItemStack(Items.COOKIE);
                named(cookie, "Goûter rescapé", Formatting.GRAY,
                        "L'écureuil a pris le reste.");
                give(pl, cookie);
                return gold(pl, 80);
            }
        }
        return null;
    }

    // ───────────────────────────── CHASSEUR ───────────────────────────────

    private static String chasseur(PlayerEntity pl, ServerPlayerEntity sp,
                                   ServerWorld w, Random rnd, int o) {
        switch (o) {
            case 0 -> {                                     // JACKPOT
                ItemStack bow = new ItemStack(Items.BOW);
                ench(w, bow, "minecraft:power", 5);
                ench(w, bow, "minecraft:punch", 2);
                ench(w, bow, "minecraft:infinity", 1);
                ench(w, bow, "minecraft:unbreaking", 3);
                named(bow, "Arc du traqueur", Formatting.GOLD,
                        "Il ne rate que ce qu'on lui pardonne.");
                give(pl, bow);
                give(pl, new ItemStack(Items.ARROW, 64));
            }
            case 1 -> {                                     // JACKPOT
                ItemStack trophy = new ItemStack(Items.PLAYER_HEAD);
                named(trophy, "Trophée du grand gibier", Formatting.GOLD,
                        "Abattu par " + pl.getGameProfile().getName() + ".");
                give(pl, trophy);
                return gold(pl, 500 + rnd.nextInt(401));
            }
            case 2 -> {                                     // JACKPOT
                ItemStack cb = new ItemStack(Items.CROSSBOW);
                ench(w, cb, "minecraft:quick_charge", 3);
                ench(w, cb, "minecraft:multishot", 1);
                ench(w, cb, "minecraft:piercing", 4);
                ench(w, cb, "minecraft:unbreaking", 3);
                named(cb, "Arbalète du braconnier", Formatting.GOLD);
                give(pl, cb);
                give(pl, new ItemStack(Items.ARROW, 64));
            }
            case 3 -> {
                give(pl, new ItemStack(Items.ARROW, 64));
                give(pl, new ItemStack(Items.ARROW, 32));
                give(pl, new ItemStack(Items.SPECTRAL_ARROW, 16));
            }
            case 4 -> {
                ItemStack sword = new ItemStack(Items.DIAMOND_SWORD);
                ench(w, sword, "minecraft:sharpness", 4);
                ench(w, sword, "minecraft:looting", 3);
                ench(w, sword, "minecraft:unbreaking", 3);
                named(sword, "Lame affûtée", Formatting.RED);
                give(pl, sword);
            }
            case 5 -> {
                give(pl, new ItemStack(HarborBlocks.LIGHT_BULLETS, 48));
                give(pl, new ItemStack(HarborBlocks.HEAVY_BULLETS, 24));
                give(pl, new ItemStack(HarborBlocks.CARTRIDGES, 24));
            }
            case 6 -> {
                Item[] guns = {
                        HarborBlocks.PIRATE_PISTOL, HarborBlocks.TROMBLON,
                        HarborBlocks.LONG_MUSKET, HarborBlocks.CRANK_SMG,
                        HarborBlocks.ESPINGOLE, HarborBlocks.REVOLVER,
                        HarborBlocks.BURST_CARBINE,
                };
                give(pl, new ItemStack(guns[rnd.nextInt(guns.length)]));
                give(pl, new ItemStack(HarborBlocks.LIGHT_BULLETS, 24));
                give(pl, new ItemStack(HarborBlocks.HEAVY_BULLETS, 12));
            }
            case 7 -> {
                give(pl, new ItemStack(Items.COOKED_BEEF, 24));
                give(pl, new ItemStack(Items.COOKED_CHICKEN, 16));
                give(pl, new ItemStack(Items.COOKED_MUTTON, 12));
            }
            case 8 -> {
                give(pl, new ItemStack(Items.COBWEB, 16));
                give(pl, new ItemStack(Items.STRING, 32));
                give(pl, new ItemStack(Items.LEAD, 8));
            }
            case 9 -> {
                give(pl, new ItemStack(Items.LEATHER, 32));
                give(pl, new ItemStack(Items.RABBIT_HIDE, 8));
            }
            case 10 -> {
                ItemStack[] set = {
                        new ItemStack(Items.LEATHER_HELMET),
                        new ItemStack(Items.LEATHER_CHESTPLATE),
                        new ItemStack(Items.LEATHER_LEGGINGS),
                        new ItemStack(Items.LEATHER_BOOTS),
                };
                for (ItemStack st : set) {
                    ench(w, st, "minecraft:protection", 2);
                    ench(w, st, "minecraft:projectile_protection", 2);
                    named(st, "Panoplie du traqueur", Formatting.DARK_RED);
                    give(pl, st);
                }
            }
            case 11 -> {
                ItemStack sh = new ItemStack(Items.SHIELD);
                ench(w, sh, "minecraft:unbreaking", 3);
                ench(w, sh, "minecraft:mending", 1);
                named(sh, "Bouclier renforcé", Formatting.AQUA);
                give(pl, sh);
            }
            case 12 -> {
                buff(pl, StatusEffects.NIGHT_VISION, 20 * 720, 0);
                buff(pl, StatusEffects.SPEED, 20 * 360, 1);
                return "§b12 min";
            }
            case 13 -> {
                buff(pl, StatusEffects.STRENGTH, 20 * 300, 1);
                buff(pl, StatusEffects.REGENERATION, 20 * 45, 0);
                buff(pl, StatusEffects.ABSORPTION, 20 * 300, 1);
                buff(pl, StatusEffects.RESISTANCE, 20 * 180, 0);
                return "§b5 min";
            }
            case 14 -> {
                give(pl, new ItemStack(Items.SPYGLASS, 1));
                give(pl, new ItemStack(Items.COMPASS, 1));
                give(pl, new ItemStack(Items.NAME_TAG, 4));
            }
            case 15 -> {
                give(pl, new ItemStack(Items.BONE, 32));
                give(pl, new ItemStack(Items.BONE_MEAL, 16));
            }
            case 16 -> {
                give(pl, new ItemStack(Items.SPECTRAL_ARROW, 32));
                give(pl, new ItemStack(Items.ARROW, 32));
            }
            case 17 -> {
                give(pl, new ItemStack(HarborBlocks.SONAR_ITEM, 1));
                give(pl, new ItemStack(Items.SPYGLASS, 1));
            }
            case 18 -> {
                give(pl, new ItemStack(Items.LEAD, 6));
                give(pl, new ItemStack(Items.BONE, 8));
                give(pl, new ItemStack(Items.NAME_TAG, 2));
            }
            case 19 -> {
                give(pl, new ItemStack(HarborKeys.RUSTY_KEY, 3));
                give(pl, new ItemStack(HarborBlocks.DUNGEON_MAP, 1));
            }
            case 20 -> { return rune(pl, rnd); }
            case 21 -> {
                give(pl, new ItemStack(Items.GOLDEN_APPLE, 3));
                give(pl, new ItemStack(Items.GOLDEN_CARROT, 8));
            }
            case 22 -> {
                give(pl, new ItemStack(HarborBlocks.FLOAT_VEST, 1));
                give(pl, new ItemStack(Items.ARROW, 16));
            }
            case 23 -> { return gold(pl, 250 + rnd.nextInt(251)); }
            case 24 -> { return jobXp(sp, Jobs.Job.CHASSEUR, 300 + rnd.nextInt(301)); }
            case 25 -> { return gold(pl, 500 + rnd.nextInt(401)); }
            case 26 -> { return vault(pl, sp, Jobs.Job.CHASSEUR); }
            case 27 -> {
                ItemStack compass = new ItemStack(Items.COMPASS);
                named(compass, "Fausse piste", Formatting.GRAY, "Elle pointe vers hier.");
                give(pl, compass);
                return gold(pl, 80);
            }
            case 28 -> {
                give(pl, new ItemStack(Items.FEATHER, 32));
                return gold(pl, 80);
            }
            default -> {
                ItemStack foot = new ItemStack(Items.RABBIT_FOOT);
                named(foot, "Patte de lapin", Formatting.GRAY,
                        "Le lapin, lui, court toujours.");
                give(pl, foot);
                return gold(pl, 80);
            }
        }
        return null;
    }

    // ────────────────────────────── PÊCHEUR ───────────────────────────────

    private static String pecheur(PlayerEntity pl, ServerPlayerEntity sp,
                                  ServerWorld w, Random rnd, int o) {
        switch (o) {
            case 0 -> {                                     // JACKPOT
                ItemStack rod = new ItemStack(Items.FISHING_ROD);
                ench(w, rod, "minecraft:lure", 3);
                ench(w, rod, "minecraft:luck_of_the_sea", 3);
                ench(w, rod, "minecraft:unbreaking", 3);
                ench(w, rod, "minecraft:mending", 1);
                named(rod, "Canne du vieux loup de mer", Formatting.GOLD,
                        "Elle connaît les bancs par leur nom.");
                give(pl, rod);
            }
            case 1 -> {                                     // JACKPOT
                ItemStack tri = new ItemStack(Items.TRIDENT);
                ench(w, tri, "minecraft:loyalty", 3);
                ench(w, tri, "minecraft:impaling", 4);
                ench(w, tri, "minecraft:unbreaking", 3);
                named(tri, "Trident des abysses", Formatting.GOLD);
                give(pl, tri);
            }
            case 2 -> {                                     // JACKPOT
                give(pl, new ItemStack(Items.HEART_OF_THE_SEA, 1));
                give(pl, new ItemStack(HarborFisher.NACRE, 6));
                give(pl, new ItemStack(Items.NAUTILUS_SHELL, 3));
                return gold(pl, 400 + rnd.nextInt(301));
            }
            case 3 -> {
                give(pl, new ItemStack(HarborFisher.MUDWORM_BAIT, 16));
                give(pl, new ItemStack(HarborFisher.SHRIMP_BAIT, 16));
                give(pl, new ItemStack(HarborFisher.GLOW_BAIT, 8));
                give(pl, new ItemStack(HarborFisher.ROE_BAIT, 4));
            }
            case 4 -> {
                give(pl, new ItemStack(HarborFisher.CHROME_LURE, 4));
                give(pl, new ItemStack(HarborFisher.ROE_BAIT, 8));
            }
            case 5 -> give(pl, new ItemStack(HarborFisher.ABYSS_ROD, 1));
            case 6 -> {
                give(pl, new ItemStack(HarborFisher.FILLET_KNIFE, 1));
                give(pl, new ItemStack(HarborFisher.FISH_FILLET, 16));
            }
            case 7 -> {
                give(pl, new ItemStack(Items.TROPICAL_FISH, 12));
                give(pl, new ItemStack(Items.PUFFERFISH, 8));
                give(pl, new ItemStack(Items.SALMON, 8));
                give(pl, new ItemStack(Items.COD, 8));
            }
            case 8 -> {
                give(pl, new ItemStack(HarborFoods.RAW_LANTERNFISH, 6));
                give(pl, new ItemStack(HarborFoods.RAW_ANGLERFISH, 4));
                give(pl, new ItemStack(HarborFoods.RAW_SHARK_MEAT, 4));
            }
            case 9 -> {
                give(pl, new ItemStack(Items.COD, 24));
                give(pl, new ItemStack(HarborFisher.FISH_FILLET, 16));
            }
            case 10 -> {
                give(pl, new ItemStack(HarborFisher.FISH_TRAP_ITEM, 3));
                give(pl, new ItemStack(HarborBlocks.FISHING_NET_ITEM, 2));
            }
            case 11 -> {
                give(pl, new ItemStack(Items.INK_SAC, 16));
                give(pl, new ItemStack(Items.GLOW_INK_SAC, 8));
            }
            case 12 -> {
                give(pl, new ItemStack(Items.NAUTILUS_SHELL, 5));
                give(pl, new ItemStack(HarborBlocks.TREASURE_MAP, 1));
                give(pl, new ItemStack(HarborKeys.RUSTY_KEY, 2));
            }
            case 13 -> {
                give(pl, new ItemStack(HarborFisher.FISHER_HAT, 1));
                give(pl, new ItemStack(HarborFisher.NACRE, 6));
            }
            case 14 -> give(pl, new ItemStack(HarborBlocks.DIVING_HELMET, 1));
            case 15 -> {
                buff(pl, StatusEffects.DOLPHINS_GRACE, 20 * 600, 0);
                buff(pl, StatusEffects.WATER_BREATHING, 20 * 600, 0);
                buff(pl, StatusEffects.CONDUIT_POWER, 20 * 300, 0);
                return "§b10 min";
            }
            case 16 -> {
                give(pl, new ItemStack(HarborFoods.SUSHI, 12));
                give(pl, new ItemStack(HarborFoods.SHRIMP_SKEWER, 8));
                give(pl, new ItemStack(HarborFoods.CORAL_SOUP, 6));
            }
            case 17 -> {
                give(pl, new ItemStack(Items.PRISMARINE_SHARD, 8));
                give(pl, new ItemStack(Items.PRISMARINE_CRYSTALS, 8));
                give(pl, new ItemStack(Items.SEA_PICKLE, 4));
                give(pl, new ItemStack(Items.SEA_LANTERN, 3));
            }
            case 18 -> {
                give(pl, new ItemStack(Items.COD_BUCKET, 1));
                give(pl, new ItemStack(Items.TROPICAL_FISH_BUCKET, 1));
                give(pl, new ItemStack(Items.AXOLOTL_BUCKET, 1));
            }
            case 19 -> {
                give(pl, new ItemStack(HarborFisher.FOENE, 1));
                give(pl, new ItemStack(HarborFisher.NACRE, 8));
            }
            case 20 -> { return rune(pl, rnd); }
            case 21 -> {
                give(pl, new ItemStack(Items.OAK_BOAT, 1));
                give(pl, new ItemStack(HarborFoods.SEA_BISCUIT, 12));
            }
            case 22 -> give(pl, new ItemStack(HarborFisher.NACRE, 10 + rnd.nextInt(7)));
            case 23 -> { return gold(pl, 250 + rnd.nextInt(251)); }
            case 24 -> { return jobXp(sp, Jobs.Job.PECHEUR, 300 + rnd.nextInt(301)); }
            case 25 -> { return gold(pl, 500 + rnd.nextInt(401)); }
            case 26 -> { return vault(pl, sp, Jobs.Job.PECHEUR); }
            case 27 -> {
                ItemStack boot = new ItemStack(Items.LEATHER_BOOTS);
                named(boot, "Vieille botte", Formatting.GRAY,
                        "Elle a beaucoup voyagé. Sans son double.");
                give(pl, boot);
                return gold(pl, 80);
            }
            case 28 -> {
                give(pl, new ItemStack(Items.KELP, 32));
                return gold(pl, 80);
            }
            default -> {
                ItemStack pf = new ItemStack(Items.PUFFERFISH);
                named(pf, "Poisson-globe concerné", Formatting.GRAY,
                        "Il n'a pas cligné une seule fois.");
                give(pl, pf);
                return gold(pl, 80);
            }
        }
        return null;
    }

    // ──────────────────────────── AGRICULTEUR ─────────────────────────────

    private static String agriculteur(PlayerEntity pl, ServerPlayerEntity sp,
                                      ServerWorld w, Random rnd, int o) {
        switch (o) {
            case 0 -> {                                     // JACKPOT
                ItemStack hoe = new ItemStack(Items.DIAMOND_HOE);
                ench(w, hoe, "minecraft:efficiency", 5);
                ench(w, hoe, "minecraft:fortune", 3);
                ench(w, hoe, "minecraft:unbreaking", 3);
                ench(w, hoe, "minecraft:mending", 1);
                named(hoe, "Houe du maître fermier", Formatting.GOLD,
                        "La terre s'ouvre d'elle-même.");
                give(pl, hoe);
            }
            case 1 -> {                                     // JACKPOT
                give(pl, new ItemStack(Items.GOLDEN_CARROT, 32));
                give(pl, new ItemStack(Items.GOLDEN_APPLE, 6));
                give(pl, new ItemStack(Items.ENCHANTED_GOLDEN_APPLE, 1));
            }
            case 2 -> {                                     // JACKPOT
                give(pl, new ItemStack(HarborBlocks.GOLDEN_TREASURE, 1));
                give(pl, new ItemStack(Items.HAY_BLOCK, 20));
                return gold(pl, 400 + rnd.nextInt(301));
            }
            case 3 -> {
                give(pl, new ItemStack(Items.WHEAT_SEEDS, 48));
                give(pl, new ItemStack(Items.CARROT, 24));
                give(pl, new ItemStack(Items.POTATO, 24));
                give(pl, new ItemStack(Items.BEETROOT_SEEDS, 16));
            }
            case 4 -> {
                give(pl, new ItemStack(Items.MELON_SEEDS, 16));
                give(pl, new ItemStack(Items.PUMPKIN_SEEDS, 16));
                give(pl, new ItemStack(Items.COCOA_BEANS, 8));
                give(pl, new ItemStack(Items.GLOW_BERRIES, 8));
            }
            case 5 -> {
                give(pl, new ItemStack(Items.APPLE, 32));
                give(pl, new ItemStack(Items.SWEET_BERRIES, 16));
                give(pl, new ItemStack(Items.MELON, 8));
            }
            case 6 -> {
                give(pl, new ItemStack(HarborBlocks.BANANA, 24));
                give(pl, new ItemStack(HarborBlocks.BANANA_PALM_ITEM, 3));
            }
            case 7 -> {
                give(pl, new ItemStack(HarborFoods.WHOLE_COCONUT, 12));
                give(pl, new ItemStack(HarborFoods.COCONUT, 8));
            }
            case 8 -> {
                give(pl, new ItemStack(Items.EGG, 16));
                give(pl, new ItemStack(HarborFoods.GULL_EGG, 8));
                give(pl, new ItemStack(Items.COOKED_CHICKEN, 8));
            }
            case 9 -> {
                give(pl, new ItemStack(Items.WHEAT, 64));
                give(pl, new ItemStack(Items.BREAD, 24));
                give(pl, new ItemStack(Items.CAKE, 4));
                give(pl, new ItemStack(Items.COOKIE, 8));
            }
            case 10 -> {
                give(pl, new ItemStack(Items.BONE_MEAL, 64));
                give(pl, new ItemStack(Items.COMPOSTER, 8));
            }
            case 11 -> {
                give(pl, new ItemStack(Items.BEE_NEST, 2));
                give(pl, new ItemStack(Items.HONEYCOMB, 8));
                give(pl, new ItemStack(Items.HONEY_BOTTLE, 6));
            }
            case 12 -> {
                ItemStack hat = new ItemStack(Items.LEATHER_HELMET);
                ItemStack tun = new ItemStack(Items.LEATHER_CHESTPLATE);
                for (ItemStack st : new ItemStack[]{hat, tun}) {
                    ench(w, st, "minecraft:protection", 2);
                    ench(w, st, "minecraft:unbreaking", 3);
                }
                named(hat, "Chapeau de paille", Formatting.YELLOW);
                named(tun, "Blouse du fermier", Formatting.YELLOW);
                give(pl, hat); give(pl, tun);
            }
            case 13 -> {
                ItemStack hoe = new ItemStack(Items.IRON_HOE);
                ench(w, hoe, "minecraft:efficiency", 4);
                ench(w, hoe, "minecraft:unbreaking", 3);
                named(hoe, "Houe de la ferme", Formatting.AQUA);
                ItemStack shears = new ItemStack(Items.SHEARS);
                ench(w, shears, "minecraft:efficiency", 3);
                ench(w, shears, "minecraft:unbreaking", 3);
                give(pl, hoe); give(pl, shears);
                give(pl, new ItemStack(Items.BUCKET, 4));
            }
            case 14 -> {
                give(pl, new ItemStack(Items.LEAD, 4));
                give(pl, new ItemStack(Items.NAME_TAG, 4));
                give(pl, new ItemStack(Items.HAY_BLOCK, 16));
                give(pl, new ItemStack(Items.SADDLE, 1));
            }
            case 15 -> {
                buff(pl, StatusEffects.ABSORPTION, 20 * 300, 1);
                buff(pl, StatusEffects.REGENERATION, 20 * 45, 0);
                buff(pl, StatusEffects.HEALTH_BOOST, 20 * 300, 1);
                buff(pl, StatusEffects.SATURATION, 20 * 10, 1);
                return "§b5 min";
            }
            case 16 -> {
                give(pl, new ItemStack(Items.MELON, 16));
                give(pl, new ItemStack(Items.PUMPKIN, 16));
                give(pl, new ItemStack(Items.PUMPKIN_PIE, 8));
            }
            case 17 -> {
                give(pl, new ItemStack(Items.FLOWERING_AZALEA, 16));
                give(pl, new ItemStack(Items.MOSS_BLOCK, 16));
                give(pl, new ItemStack(HarborBlocks.SEA_PLANTER_ITEM, 4));
            }
            case 18 -> {
                give(pl, new ItemStack(Items.SUGAR_CANE, 32));
                give(pl, new ItemStack(Items.CACTUS, 16));
                give(pl, new ItemStack(Items.PAPER, 16));
            }
            case 19 -> {
                give(pl, new ItemStack(Items.BARREL, 12));
                give(pl, new ItemStack(Items.CHEST, 6));
                give(pl, new ItemStack(Items.COMPOSTER, 4));
            }
            case 20 -> { return rune(pl, rnd); }
            case 21 -> {
                give(pl, new ItemStack(Items.GOLDEN_APPLE, 6));
                give(pl, new ItemStack(Items.GOLDEN_CARROT, 24));
            }
            case 22 -> {
                give(pl, new ItemStack(HarborFoods.SAILOR_STEW, 8));
                give(pl, new ItemStack(HarborFoods.FRUIT_JUICE, 8));
                give(pl, new ItemStack(Items.BREAD, 12));
            }
            case 23 -> { return gold(pl, 250 + rnd.nextInt(251)); }
            case 24 -> { return jobXp(sp, Jobs.Job.AGRICULTEUR, 300 + rnd.nextInt(301)); }
            case 25 -> { return gold(pl, 500 + rnd.nextInt(401)); }
            case 26 -> { return vault(pl, sp, Jobs.Job.AGRICULTEUR); }
            case 27 -> {
                give(pl, new ItemStack(Items.WHEAT_SEEDS, 8));
                return gold(pl, 80);
            }
            case 28 -> {
                ItemStack pumpkin = new ItemStack(Items.PUMPKIN);
                named(pumpkin, "Épouvantail", Formatting.GRAY,
                        "Il te regarde. Gentiment.");
                give(pl, pumpkin);
                return gold(pl, 80);
            }
            default -> {
                give(pl, new ItemStack(Items.EGG, 16));
                return gold(pl, 80);
            }
        }
        return null;
    }

    // ══════════════════════════════ OUTILS ════════════════════════════════

    private static String gold(PlayerEntity pl, long n) {
        Gold.add(pl.getUuid(), n);
        return "§6+" + n + " " + Gold.SYMBOL;
    }

    private static String jobXp(ServerPlayerEntity sp, Jobs.Job j, int n) {
        if (sp == null) return null;
        Jobs.addXp(sp, j, n);
        return "§a+" + n + " xp";
    }

    /** le « coffre-fort » : Or + xp de métier + niveaux d'expérience vanille. */
    private static String vault(PlayerEntity pl, ServerPlayerEntity sp, Jobs.Job j) {
        Gold.add(pl.getUuid(), 200);
        if (sp != null) {
            Jobs.addXp(sp, j, 200);
            sp.addExperienceLevels(8);
        }
        return "§6+200 " + Gold.SYMBOL + " §8· §a+200 xp";
    }

    /** une rune ancienne au hasard — item rare du mod, jamais achetable. */
    private static String rune(PlayerEntity pl, Random rnd) {
        List<Item> runes = new ArrayList<>(HarborRunes.RUNE_ITEMS.values());
        if (runes.isEmpty()) return null;
        give(pl, new ItemStack(runes.get(rnd.nextInt(runes.size()))));
        return "§d✧";
    }

    /** nomme et documente une pile — les objets « signature » du bloc. */
    private static void named(ItemStack st, String name, Formatting color, String... lore) {
        st.set(DataComponentTypes.CUSTOM_NAME, Text.literal(name).formatted(color));
        if (lore.length == 0) return;
        List<Text> lines = new ArrayList<>(lore.length);
        for (String l : lore) lines.add(Text.literal(l).formatted(Formatting.GRAY));
        st.set(DataComponentTypes.LORE, new LoreComponent(lines));
    }

    /** son + particules AVANT l'effet — palette dorée sobre (récompense fréquente). */
    private static void fanfare(ServerWorld world, Vec3d pos, int outcome) {
        BlockPos bp = BlockPos.ofFloored(pos);
        if (category(outcome) == 0) {                       // jackpot
            world.playSound(null, bp, SoundEvents.ENTITY_PLAYER_LEVELUP,
                    SoundCategory.PLAYERS, 0.9f, 1.4f);
            world.spawnParticles(ParticleTypes.TOTEM_OF_UNDYING, pos.x, pos.y + 0.8, pos.z,
                    40, 0.7, 0.6, 0.7, 0.2);
        } else {
            world.playSound(null, bp, SoundEvents.BLOCK_NOTE_BLOCK_CHIME.value(),
                    SoundCategory.PLAYERS, 0.8f, 1.5f);
            world.spawnParticles(ParticleTypes.HAPPY_VILLAGER, pos.x, pos.y + 0.7, pos.z,
                    18, 0.6, 0.5, 0.6, 0.02);
        }
    }

    /** fil d'infos : « ❖ Lucky Block du Métier — <issue> » (+ détail). */
    private static void announce(PlayerEntity pl, Jobs.Job job, int outcome, String extra) {
        String tag = switch (category(outcome)) {
            case 0 -> "§6★ JACKPOT";
            case 2 -> "§e✦ richesse";
            case 3 -> "§7• clin d'œil";
            default -> "§a✦";
        };
        Notify.info(pl, Text.literal("§6❖ §eLucky Block " + du(job) + " §8· " + tag
                        + " §8· §f" + NAMES[job.ordinal()][outcome]
                        + (extra == null ? "" : " §8· " + extra)),
                category(outcome) == 0 ? Notify.GOLD : Notify.DEFAULT);
    }

    private static void give(PlayerEntity pl, ItemStack s) {
        if (!pl.giveItemStack(s)) pl.dropItem(s, false);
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

    /** icône d'une issue (client-safe : items déjà enregistrés uniquement). */
    public static Item icon(Jobs.Job job, int outcome) {
        return switch (job) {
            case MINEUR -> switch (outcome) {
                case 0 -> HarborBlocks.ECHELONIUM;
                case 1 -> Items.DIAMOND_PICKAXE;
                case 2 -> HarborBlocks.GOLDEN_TREASURE;
                case 3 -> Items.DIAMOND;
                case 4 -> Items.GOLD_INGOT;
                case 5 -> Items.IRON_INGOT;
                case 6 -> Items.COAL;
                case 7 -> Items.RAW_IRON;
                case 8 -> Items.RAW_COPPER;
                case 9 -> Items.RAW_GOLD;
                case 10 -> Items.LAPIS_LAZULI;
                case 11 -> Items.AMETHYST_SHARD;
                case 12 -> HarborBlocks.ZIRCON_INGOT;
                case 13 -> HarborBlocks.ZIRCON_HELMET;
                case 14 -> Items.IRON_CHESTPLATE;
                case 15 -> Items.IRON_PICKAXE;
                case 16 -> Items.DIAMOND_PICKAXE;
                case 17 -> Items.MINECART;
                case 18 -> HarborNewItems.LAB_TOKEN;
                case 19 -> Items.POTION;
                case 20 -> Items.AMETHYST_BLOCK;
                case 21 -> Items.LANTERN;
                case 22 -> Items.BREAD;
                case 23 -> Items.GOLD_NUGGET;
                case 24 -> Items.EXPERIENCE_BOTTLE;
                case 25 -> Items.GOLD_BLOCK;
                case 26 -> Items.CHEST;
                case 27 -> Items.FLINT;
                case 28 -> Items.COBBLESTONE;
                default -> Items.BREAD;
            };
            case BUCHERON -> switch (outcome) {
                case 0 -> Items.DIAMOND_AXE;
                case 1 -> Items.CHERRY_LOG;
                case 2 -> HarborBlocks.GOLDEN_TREASURE;
                case 3 -> Items.OAK_LOG;
                case 4 -> Items.SPRUCE_LOG;
                case 5 -> Items.JUNGLE_LOG;
                case 6 -> Items.CHERRY_SAPLING;
                case 7 -> Items.OAK_SAPLING;
                case 8 -> Items.OAK_PLANKS;
                case 9 -> Items.APPLE;
                case 10 -> Items.RED_MUSHROOM;
                case 11 -> Items.BAMBOO;
                case 12 -> Items.LANTERN;
                case 13 -> Items.BEE_NEST;
                case 14 -> Items.LEATHER_CHESTPLATE;
                case 15 -> Items.IRON_AXE;
                case 16 -> Items.DIAMOND_AXE;
                case 17 -> Items.CRAFTING_TABLE;
                case 18 -> Items.FLOWERING_AZALEA;
                case 19 -> Items.POTION;
                case 20 -> Items.AMETHYST_BLOCK;
                case 21 -> Items.BARREL;
                case 22 -> Items.CAKE;
                case 23 -> Items.GOLD_NUGGET;
                case 24 -> Items.EXPERIENCE_BOTTLE;
                case 25 -> Items.GOLD_BLOCK;
                case 26 -> Items.CHEST;
                case 27 -> Items.STICK;
                case 28 -> Items.OAK_LEAVES;
                default -> Items.COOKIE;
            };
            case CHASSEUR -> switch (outcome) {
                case 0 -> Items.BOW;
                case 1 -> Items.PLAYER_HEAD;
                case 2 -> Items.CROSSBOW;
                case 3 -> Items.ARROW;
                case 4 -> Items.DIAMOND_SWORD;
                case 5 -> HarborBlocks.LIGHT_BULLETS;
                case 6 -> HarborBlocks.PIRATE_PISTOL;
                case 7 -> Items.COOKED_BEEF;
                case 8 -> Items.LEAD;
                case 9 -> Items.LEATHER;
                case 10 -> Items.LEATHER_HELMET;
                case 11 -> Items.SHIELD;
                case 12 -> Items.POTION;
                case 13 -> Items.POTION;
                case 14 -> Items.SPYGLASS;
                case 15 -> Items.BONE;
                case 16 -> Items.SPECTRAL_ARROW;
                case 17 -> HarborBlocks.SONAR_ITEM;
                case 18 -> Items.NAME_TAG;
                case 19 -> HarborKeys.RUSTY_KEY;
                case 20 -> Items.AMETHYST_BLOCK;
                case 21 -> Items.GOLDEN_APPLE;
                case 22 -> HarborBlocks.FLOAT_VEST;
                case 23 -> Items.GOLD_NUGGET;
                case 24 -> Items.EXPERIENCE_BOTTLE;
                case 25 -> Items.GOLD_BLOCK;
                case 26 -> Items.CHEST;
                case 27 -> Items.COMPASS;
                case 28 -> Items.FEATHER;
                default -> Items.RABBIT_FOOT;
            };
            case PECHEUR -> switch (outcome) {
                case 0 -> Items.FISHING_ROD;
                case 1 -> Items.TRIDENT;
                case 2 -> Items.HEART_OF_THE_SEA;
                case 3 -> HarborFisher.MUDWORM_BAIT;
                case 4 -> HarborFisher.CHROME_LURE;
                case 5 -> HarborFisher.ABYSS_ROD;
                case 6 -> HarborFisher.FILLET_KNIFE;
                case 7 -> Items.TROPICAL_FISH;
                case 8 -> HarborFoods.RAW_ANGLERFISH;
                case 9 -> Items.COD;
                case 10 -> HarborFisher.FISH_TRAP_ITEM;
                case 11 -> Items.INK_SAC;
                case 12 -> HarborBlocks.TREASURE_MAP;
                case 13 -> HarborFisher.FISHER_HAT;
                case 14 -> HarborBlocks.DIVING_HELMET;
                case 15 -> Items.POTION;
                case 16 -> HarborFoods.SUSHI;
                case 17 -> Items.SEA_LANTERN;
                case 18 -> Items.COD_BUCKET;
                case 19 -> HarborFisher.FOENE;
                case 20 -> Items.AMETHYST_BLOCK;
                case 21 -> Items.OAK_BOAT;
                case 22 -> HarborFisher.NACRE;
                case 23 -> Items.GOLD_NUGGET;
                case 24 -> Items.EXPERIENCE_BOTTLE;
                case 25 -> Items.GOLD_BLOCK;
                case 26 -> Items.CHEST;
                case 27 -> Items.LEATHER_BOOTS;
                case 28 -> Items.KELP;
                default -> Items.PUFFERFISH;
            };
            case AGRICULTEUR -> switch (outcome) {
                case 0 -> Items.DIAMOND_HOE;
                case 1 -> Items.ENCHANTED_GOLDEN_APPLE;
                case 2 -> HarborBlocks.GOLDEN_TREASURE;
                case 3 -> Items.WHEAT_SEEDS;
                case 4 -> Items.MELON_SEEDS;
                case 5 -> Items.APPLE;
                case 6 -> HarborBlocks.BANANA;
                case 7 -> HarborFoods.WHOLE_COCONUT;
                case 8 -> Items.EGG;
                case 9 -> Items.BREAD;
                case 10 -> Items.BONE_MEAL;
                case 11 -> Items.HONEY_BOTTLE;
                case 12 -> Items.LEATHER_HELMET;
                case 13 -> Items.IRON_HOE;
                case 14 -> Items.SADDLE;
                case 15 -> Items.POTION;
                case 16 -> Items.PUMPKIN_PIE;
                case 17 -> Items.FLOWERING_AZALEA;
                case 18 -> Items.SUGAR_CANE;
                case 19 -> Items.BARREL;
                case 20 -> Items.AMETHYST_BLOCK;
                case 21 -> Items.GOLDEN_CARROT;
                case 22 -> HarborFoods.SAILOR_STEW;
                case 23 -> Items.GOLD_NUGGET;
                case 24 -> Items.EXPERIENCE_BOTTLE;
                case 25 -> Items.GOLD_BLOCK;
                case 26 -> Items.CHEST;
                case 27 -> Items.WHEAT_SEEDS;
                case 28 -> Items.PUMPKIN;
                default -> Items.EGG;
            };
        };
    }
}
