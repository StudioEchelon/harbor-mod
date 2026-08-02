package gg.echelon.harbor.game;

import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.HarborLuckyBlock;
import gg.echelon.harbor.HarborNewItems;
import gg.echelon.harbor.HarborRunes;
import gg.echelon.harbor.entity.DriftEntity;
import gg.echelon.harbor.entity.MimicEntity;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.PotionContentsComponent;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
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
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.math.random.Random;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

/**
 * LE LUCKY BLOCK HARBOR — 40 issues tirées au SORT PONDÉRÉ quand le joueur
 * CASSE un {@link gg.echelon.harbor.block.LuckyBlock}.
 *
 * <p>Répartition : 19 bonnes (poids 89) · 17 très chiantes (poids 89) ·
 * 4 troll (poids 20). Les jackpots (panoplie, coffre du capitaine, amulette)
 * sont à poids 2 ; les issues « moyennes » à 5-9.</p>
 *
 * <h2>Règles de sécurité maison — non négociables</h2>
 * <ul>
 *   <li><b>ZÉRO explosion.</b> Aucun appel à {@code createExplosion} sous
 *       aucune forme, aucune TNT, aucun baril explosif, pas d'effet
 *       {@code WIND_CHARGED} (son onde de choc est une explosion interne).</li>
 *   <li><b>ZÉRO bloc du joueur cassé.</b> On est sur un radeau : lui détruire
 *       son sol serait irréparable. Aucune issue n'appelle {@code breakBlock}.
 *       Les trois issues qui POSENT des blocs (cage de verre, toile, neige
 *       poudreuse) passent par {@link #placeTemp} qui refuse toute case non
 *       remplaçable, mémorise l'état d'origine et le restitue à l'échéance
 *       (et aussi au {@code SERVER_STOPPING}, pour ne rien laisser derrière).</li>
 *   <li><b>ZÉRO feu.</b> Pas de foudre, pas de {@code setOnFire} : un radeau,
 *       c'est du bois.</li>
 *   <li><b>Rien de permanent.</b> Effets minutés, vol d'Or plafonné et
 *       incapable de rendre le solde négatif, mobs non-persistants (ils
 *       despawnent), items éparpillés toujours ramassables sur place.</li>
 * </ul>
 */
public final class LuckyDrift {

    // ══════════════════════════ TABLE DES 40 ISSUES ═══════════════════════

    /** 0-18 bonnes · 19-35 chiantes · 36-39 troll. L'ordre EST l'index. */
    public static final String[] NAMES = {
            // ── BONNES (0-18) ──
            "Pluie d'Or",                 // 0
            "Coffre du Capitaine",        // 1
            "Panoplie du Corsaire",       // 2
            "Jeton de laboratoire",       // 3
            "Pluie de diamants",          // 4
            "Filon d'Échelonium",         // 5
            "Éclat de Zircon",            // 6
            "Monture surgie des flots",   // 7
            "Cave à potions",             // 8
            "Illumination de métier",     // 9
            "Coffre de matériaux",        // 10
            "Rune ancienne",              // 11
            "Amulette oubliée",           // 12
            "Armurerie du contrebandier", // 13
            "Souffle du large",           // 14
            "Banc de poissons rares",     // 15
            "Ça se multiplie !",          // 16
            "Festin du Gouverneur",       // 17
            "Carte au trésor",            // 18
            // ── TRÈS CHIANTES (19-35) ──
            "Embuscade des noyés",        // 19
            "Ça tombe du ciel",           // 20
            "Cage de verre",              // 21
            "Boussole folle",             // 22
            "Nuit noire",                 // 23
            "Bourse coupée",              // 24
            "Sens dessus dessous",        // 25
            "Catapulte",                  // 26
            "Saut de puce",               // 27
            "Famine",                     // 28
            "Butin lâché",                // 29
            "Nuée de piranhas",           // 30
            "Gel du grand large",         // 31
            "Toile du Kraken",            // 32
            "Rôdeur invisible",           // 33
            "Armure éparpillée",          // 34
            "Un mimic en sort",           // 35
            // ── TROLL / NEUTRES (36-39) ──
            "…rien du tout",              // 36
            "Un œuf.",                    // 37
            "Poulet du bord",             // 38
            "Arnaque du bazar",           // 39
    };

    /**
     * DESCRIPTION COURTE de chaque issue — même indexation que {@link #NAMES}.
     * Sert au CATALOGUE consultable ({@code LuckyCatalogScreen}) : le joueur doit
     * pouvoir lire ce qu'il risque avant de frapper le bloc. Une ligne, pas de
     * chiffre inventé : les valeurs collent à ce que fait vraiment {@link #apply}.
     */
    public static final String[] DESCS = {
            // ── BONNES (0-18) ──
            "260 à 620 Or, plus des pépites qui pleuvent.",
            "1400 à 2300 Or, trésor doré et blocs d'or.",
            "Set diamant enchanté, épée et totem d'immortalité.",
            "1 à 2 jetons de laboratoire.",
            "7 à 12 diamants tombent au-dessus de toi.",
            "4 à 8 Échelonium et 2 minerais bruts.",
            "3 à 6 lingots de zircon.",
            "Un cheval apprivoisé rien qu'à toi, avec sa selle.",
            "3 potions Harbor tirées au hasard.",
            "420 à 940 xp dans un métier au hasard, +12 niveaux.",
            "Planches, fer, verre, ficelle et Échelonium.",
            "Une rune ancienne au hasard.",
            "Un accessoire rare au hasard.",
            "Une arme à feu, plus balles légères, lourdes et cartouches.",
            "3 min de vitesse, résistance, régén, apnée, ignifuge, vision.",
            "16 à 24 poissons crus et cuits éparpillés autour.",
            "2 à 4 lucky blocks de plus. Rejoue.",
            "Pommes d'or, carottes dorées, viande, gâteau, saturation.",
            "Carte au trésor, carte de donjon et clés rouillées.",
            // ── TRÈS CHIANTES (19-35) ──
            "4 à 6 noyés surgissent et te prennent pour cible.",
            "3 monstres te tombent dessus de 9 blocs de haut.",
            "Emmuré dans une cage de verre pendant 12 s.",
            "Demi-tour forcé, nausée 21 s et lenteur II.",
            "Ténèbres et cécité, plus 3 momies dans le noir.",
            "On te vole 15 % de ton Or, 500 au maximum.",
            "Tout ton inventaire est mélangé, case par case.",
            "Éjecté en l'air, chute lente et nausée au retour.",
            "Téléporté 6 à 13 blocs plus loin, au hasard.",
            "Faim vidée à 1, faim II et faiblesse.",
            "Toute ta hotbar tombe au sol — ramassable sur place.",
            "5 « piranhas » agressifs te foncent dessus.",
            "Neige poudreuse sous les pieds, gel et lenteur III.",
            "Bloqué dans des toiles d'araignée pendant 11 s.",
            "Un zombie invisible et rapide se met à te traquer.",
            "Ton armure est éjectée au sol autour de toi.",
            "Un mimic déguisé en baril te saute dessus.",
            // ── TROLL / NEUTRES (36-39) ──
            "Rien. Absolument rien.",
            "Un œuf. Un seul.",
            "Une poule apparaît. Cot.",
            "Un objet sans valeur : bâton, buisson mort, papier…",
    };

    /** poids du tirage — jackpots à 2, moyennes à 5-9. Somme = 198. */
    private static final int[] WEIGHTS = {
            9, 2, 2, 5, 5, 4, 5, 3, 6, 5, 7, 3, 2, 4, 7, 6, 4, 6, 4,   // bonnes  → 89
            8, 6, 5, 6, 5, 6, 5, 6, 5, 6, 4, 5, 5, 5, 4, 4, 4,          // chiantes → 89
            6, 5, 4, 5,                                                  // troll    → 20
    };

    public static final int COUNT = NAMES.length;

    private static final int FIRST_BAD = 19;
    private static final int FIRST_TROLL = 36;

    private static final int TOTAL_WEIGHT;
    static {
        // garde-fou : un poids oublié en ajoutant une issue ferait sortir
        // pick() du tableau en pleine partie. On casse au chargement, pas en jeu.
        if (WEIGHTS.length != NAMES.length)
            throw new IllegalStateException("LuckyDrift : " + NAMES.length
                    + " issues mais " + WEIGHTS.length + " poids");
        if (DESCS.length != NAMES.length)
            throw new IllegalStateException("LuckyDrift : " + NAMES.length
                    + " issues mais " + DESCS.length + " descriptions");
        int s = 0;
        for (int w : WEIGHTS) s += w;
        TOTAL_WEIGHT = s;
    }

    private LuckyDrift() {}

    /** bon / chiant / troll — sert aussi au son et à la couleur de l'annonce. */
    public static boolean isGood(int outcome)  { return outcome < FIRST_BAD; }
    public static boolean isTroll(int outcome) { return outcome >= FIRST_TROLL; }
    public static boolean isBad(int outcome)   { return outcome >= FIRST_BAD && outcome < FIRST_TROLL; }

    /** catégorie d'une issue : 0 bonne · 1 chiante · 2 troll. */
    public static int category(int outcome) {
        return outcome < FIRST_BAD ? 0 : outcome < FIRST_TROLL ? 1 : 2;
    }

    // ═══════════════ TABLE DES POIDS — LECTURE PUBLIQUE (catalogue) ════════
    // Le catalogue N'A PAS le droit de recopier des pourcentages à la main :
    // ils divergeraient au premier rééquilibrage. Il lit ces accesseurs, et
    // le serveur lui envoie SA copie à l'ouverture (LuckyCatalogPayload) pour
    // qu'un client d'une autre version n'affiche jamais des cotes fausses.

    /** copie défensive des poids — le tableau interne n'est jamais exposé. */
    public static int[] weightsCopy() { return WEIGHTS.clone(); }

    public static int weight(int outcome) { return WEIGHTS[outcome]; }

    public static int totalWeight() { return TOTAL_WEIGHT; }

    /** envoie au joueur la table des poids et lui ouvre le CATALOGUE. */
    public static void openCatalog(ServerPlayerEntity sp) {
        net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(sp,
                new gg.echelon.harbor.network.LuckyCatalogPayload(
                        weightsCopy(), JobLucky.weightsCopy(), (byte) 0));
    }

    // ═══════════════ BLOCS TEMPORAIRES (cage / toile / neige) ═════════════

    /** une case posée par une issue, avec son état d'origine et son échéance. */
    private record Temp(RegistryKey<World> dim, BlockPos pos, Block placed,
                        BlockState old, long due) {}

    private static final List<Temp> TEMPS = new ArrayList<>();
    /** garde-fou : jamais plus de cases en attente que ça (anti-spam de blocs). */
    private static final int TEMP_CAP = 4000;
    private static long tick;
    private static boolean inited;

    // ═══════ ISSUES EN ATTENTE DE RÉVÉLATION (machine à sous) ═════════════

    /** durée de l'animation client, en ms — le serveur applique juste après. */
    public static final int SPIN_MS = 4200;
    /** même durée en ticks, + une marge d'un demi-tick réseau. */
    private static final int SPIN_TICKS = SPIN_MS / 50 + 2;

    /** une issue TIRÉE, en attente de la fin de l'animation. */
    private static final class Pending {
        final java.util.UUID player;
        final RegistryKey<World> dim;
        final Vec3d pos;
        final int outcome;
        long due;
        Pending(java.util.UUID p, RegistryKey<World> d, Vec3d v, int o, long due) {
            this.player = p; this.dim = d; this.pos = v; this.outcome = o; this.due = due;
        }
    }

    private static final List<Pending> PENDING = new ArrayList<>();

    /** planificateur — appelé par {@code HarborLuckyBlock.init()}. */
    public static void init() {
        if (inited) return;
        inited = true;

        net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry.playS2C()
                .register(gg.echelon.harbor.network.LuckySpinPayload.ID,
                          gg.echelon.harbor.network.LuckySpinPayload.CODEC);
        net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry.playS2C()
                .register(gg.echelon.harbor.network.LuckyCatalogPayload.ID,
                          gg.echelon.harbor.network.LuckyCatalogPayload.CODEC);

        ServerTickEvents.END_SERVER_TICK.register(srv -> {
            tick++;

            // ── issues dont l'animation est finie : on applique ──
            if (!PENDING.isEmpty()) {
                Iterator<Pending> ip = PENDING.iterator();
                while (ip.hasNext()) {
                    Pending p = ip.next();
                    if (tick < p.due) continue;
                    ip.remove();
                    resolve(srv, p);
                }
            }

            if (TEMPS.isEmpty()) return;
            Iterator<Temp> it = TEMPS.iterator();
            while (it.hasNext()) {
                Temp t = it.next();
                if (tick < t.due()) continue;
                restore(srv, t);
                it.remove();
            }
        });

        // ── ANTI-PERTE DE RÉCOMPENSE ──
        // le joueur se déconnecte pendant que les rouleaux tournent : on ne
        // laisse JAMAIS l'issue tomber dans le vide, on l'applique tout de suite
        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.DISCONNECT
                .register((handler, srv) -> {
                    java.util.UUID id = handler.getPlayer().getUuid();
                    Iterator<Pending> ip = PENDING.iterator();
                    while (ip.hasNext()) {
                        Pending p = ip.next();
                        if (!p.player.equals(id)) continue;
                        ip.remove();
                        resolve(srv, p);
                    }
                });

        // ne JAMAIS laisser une cage derrière soi, ni une issue non appliquée,
        // si le serveur s'arrête pendant le compte à rebours
        ServerLifecycleEvents.SERVER_STOPPING.register(srv -> {
            for (Pending p : PENDING) resolve(srv, p);
            PENDING.clear();
            for (Temp t : TEMPS) restore(srv, t);
            TEMPS.clear();
        });
    }

    /** applique une issue en attente — une seule fois, jamais deux. */
    private static void resolve(MinecraftServer srv, Pending p) {
        ServerPlayerEntity pl = srv.getPlayerManager().getPlayer(p.player);
        if (pl == null) return;                       // joueur parti pour de bon
        ServerWorld w = srv.getWorld(p.dim);
        if (w == null) w = pl.getServerWorld();
        // le joueur a pu bouger (ou mourir) : on recale sur lui plutôt que sur
        // le bloc cassé, sinon les mobs/objets apparaissent à l'autre bout
        Vec3d at = pl.getServerWorld() == w ? pl.getPos() : p.pos;
        apply(pl, w, at, w.random, p.outcome);
    }

    private static void restore(MinecraftServer srv, Temp t) {
        ServerWorld w = srv.getWorld(t.dim());
        if (w == null) return;
        // le joueur a pu casser la vitre lui-même : on ne remet rien par-dessus
        if (w.getBlockState(t.pos()).getBlock() != t.placed()) return;
        w.setBlockState(t.pos(), t.old(), Block.NOTIFY_ALL);
    }

    /**
     * pose une case TEMPORAIRE. Refuse catégoriquement toute case qui n'est pas
     * de l'air / un fluide / une plante remplaçable : un bloc posé par le
     * joueur n'est jamais écrasé, donc jamais perdu.
     */
    private static void placeTemp(ServerWorld w, BlockPos pos, BlockState st,
                                  int ticks, boolean allowFluid) {
        if (TEMPS.size() >= TEMP_CAP) return;
        if (!w.isInBuildLimit(pos)) return;
        BlockState old = w.getBlockState(pos);
        if (!old.isAir() && !old.isReplaceable()) return;          // ← la garde
        if (!allowFluid && !old.getFluidState().isEmpty()) return;
        w.setBlockState(pos, st, Block.NOTIFY_ALL);
        TEMPS.add(new Temp(w.getRegistryKey(), pos.toImmutable(), st.getBlock(),
                old, tick + ticks));
    }

    // ══════════════════════════ POINTS D'ENTRÉE ═══════════════════════════

    /**
     * LE DÉBRIS FLOTTANT (variante {@value DriftEntity#V_LUCKY}, fichier en
     * lecture seule) : au harpon il rend désormais 1 à 2 <b>blocs</b> à poser,
     * il ne déclenche plus l'issue en pleine mer. Le patron veut qu'on CASSE
     * un vrai bloc — le débris est donc devenu une source d'approvisionnement.
     *
     * @return -1 (aucune issue tirée ici) — la valeur n'est pas lue par l'appelant.
     */
    public static int open(PlayerEntity pl, ServerWorld world, Vec3d pos) {
        int n = 1 + world.random.nextInt(2);
        give(pl, new ItemStack(HarborLuckyBlock.LUCKY_BLOCK_ITEM, n));
        world.playSound(null, pl.getBlockPos(), SoundEvents.BLOCK_NOTE_BLOCK_BELL.value(),
                SoundCategory.PLAYERS, 0.9f, 1.6f);
        world.spawnParticles(ParticleTypes.HAPPY_VILLAGER,
                pos.x, pos.y + 0.6, pos.z, 20, 0.5, 0.4, 0.5, 0.06);
        pl.sendMessage(Text.literal("§e🎲 §7Lucky Block §8· §6×" + n
                + " §7— pose-le et §ecasse-le§7 pour tenter ta chance"), true);
        return -1;
    }

    /**
     * LE JOUEUR VIENT DE CASSER UN LUCKY BLOCK.
     *
     * <p>L'issue est tirée <b>ici, côté serveur</b>, avant toute animation :
     * le client ne fait que la révéler. On envoie l'index au joueur pour qu'il
     * joue la machine à sous, et on programme l'application de l'effet à la fin
     * des rouleaux. Si le joueur n'est pas un vrai joueur serveur (cas
     * théorique), l'effet part immédiatement.</p>
     *
     * @return l'index de l'issue tirée (0-39)
     */
    public static int trigger(PlayerEntity pl, ServerWorld world, Vec3d pos) {
        int outcome = pick(world.random);

        if (pl instanceof ServerPlayerEntity sp) {
            net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(sp,
                    new gg.echelon.harbor.network.LuckySpinPayload(
                            (byte) outcome, SPIN_MS, (byte) -1));
            // le levier se baisse : cliquetis d'amorce, le reste vient de l'écran
            world.playSound(null, BlockPos.ofFloored(pos),
                    SoundEvents.BLOCK_NOTE_BLOCK_HAT.value(), SoundCategory.PLAYERS, 0.8f, 1.4f);
            PENDING.add(new Pending(sp.getUuid(), world.getRegistryKey(), pos,
                    outcome, tick + SPIN_TICKS));
        } else {
            apply(pl, world, pos, world.random, outcome);
        }
        return outcome;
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

            // ══════════════════════ BONNES (0-18) ══════════════════════════

            case 0 -> {                                     // Pluie d'Or
                long n = 260 + rnd.nextInt(360);
                Gold.add(pl.getUuid(), n);
                extra = "§6+" + n + " " + Gold.SYMBOL;
                rain(world, pos, rnd, new ItemStack(Items.GOLD_NUGGET, 8), 6);
            }
            case 1 -> {                                     // Coffre du Capitaine (JACKPOT)
                long n = 1400 + rnd.nextInt(900);
                Gold.add(pl.getUuid(), n);
                give(pl, new ItemStack(HarborBlocks.GOLDEN_TREASURE, 1));
                give(pl, new ItemStack(Items.GOLD_BLOCK, 3 + rnd.nextInt(3)));
                extra = "§6+" + n + " " + Gold.SYMBOL;
            }
            case 2 -> {                                     // Panoplie du Corsaire (JACKPOT)
                ItemStack helm = new ItemStack(Items.DIAMOND_HELMET);
                ItemStack ches = new ItemStack(Items.DIAMOND_CHESTPLATE);
                ItemStack legs = new ItemStack(Items.DIAMOND_LEGGINGS);
                ItemStack boot = new ItemStack(Items.DIAMOND_BOOTS);
                ItemStack swrd = new ItemStack(Items.DIAMOND_SWORD);
                for (ItemStack st : new ItemStack[]{helm, ches, legs, boot}) {
                    ench(world, st, "minecraft:protection", 4);
                    ench(world, st, "minecraft:unbreaking", 3);
                }
                ench(world, helm, "minecraft:respiration", 3);
                ench(world, boot, "minecraft:depth_strider", 3);
                ench(world, swrd, "minecraft:sharpness", 4);
                ench(world, swrd, "minecraft:looting", 3);
                ench(world, swrd, "minecraft:unbreaking", 3);
                give(pl, helm); give(pl, ches); give(pl, legs); give(pl, boot); give(pl, swrd);
                give(pl, new ItemStack(Items.TOTEM_OF_UNDYING, 1));
                extra = "§bset diamant ench. §8+ §etotem";
            }
            case 3 -> {                                     // Jeton de laboratoire
                int n = 1 + (rnd.nextInt(4) == 0 ? 1 : 0);
                give(pl, new ItemStack(HarborNewItems.LAB_TOKEN, n));
                extra = "§d×" + n;
            }
            case 4 -> {                                     // Pluie de diamants
                rain(world, pos, rnd, new ItemStack(Items.DIAMOND, 1), 7 + rnd.nextInt(6));
                extra = "§b☄";
            }
            case 5 -> {                                     // Filon d'Échelonium
                give(pl, new ItemStack(HarborBlocks.ECHELONIUM, 4 + rnd.nextInt(5)));
                give(pl, new ItemStack(HarborBlocks.ECHELONIUM_ORE_ITEM, 2));
            }
            case 6 -> give(pl, new ItemStack(HarborBlocks.ZIRCON_INGOT, 3 + rnd.nextInt(4)));
            case 7 -> {                                     // Monture surgie des flots
                var horse = EntityType.HORSE.create(world);
                if (horse != null) {
                    horse.refreshPositionAndAngles(pos.x, pos.y + 0.2, pos.z,
                            rnd.nextFloat() * 360f, 0);
                    horse.setTame(true);
                    horse.setOwnerUuid(pl.getUuid());
                    world.spawnEntity(horse);
                }
                give(pl, new ItemStack(Items.SADDLE));
                extra = "§a+ selle";
            }
            case 8 -> {                                     // Cave à potions Harbor
                for (int i = 0; i < 3; i++) {
                    ItemStack p = new ItemStack(Items.POTION);
                    p.set(DataComponentTypes.POTION_CONTENTS,
                            new PotionContentsComponent(switch (rnd.nextInt(7)) {
                                case 0 -> HarborPotions.STRENGTH_KRAKEN;
                                case 1 -> HarborPotions.SWIFTNESS_ABYSSAL;
                                case 2 -> HarborPotions.REGENERATION_CORAIL;
                                case 3 -> HarborPotions.SEA_LEGS;
                                case 4 -> HarborPotions.DEEP_EYE;
                                case 5 -> HarborPotions.SHARK_BLOOD;
                                default -> HarborPotions.DEAD_CALM;
                            }));
                    give(pl, p);
                }
                extra = "§d×3";
            }
            case 9 -> {                                     // Illumination de métier
                if (sp != null) {
                    Jobs.Job j = Jobs.Job.values()[rnd.nextInt(Jobs.Job.values().length)];
                    int xp = 420 + rnd.nextInt(520);
                    Jobs.addXp(sp, j, xp);
                    sp.addExperienceLevels(12);
                    extra = "§b" + Jobs.displayName(j) + " §8· §a+" + xp + " xp";
                }
            }
            case 10 -> {                                    // Coffre de matériaux
                give(pl, new ItemStack(Items.OAK_PLANKS, 64));
                give(pl, new ItemStack(Items.IRON_INGOT, 10 + rnd.nextInt(10)));
                give(pl, new ItemStack(Items.GLASS, 24));
                give(pl, new ItemStack(Items.STRING, 16));
                give(pl, new ItemStack(HarborBlocks.ECHELONIUM, 2));
            }
            case 11 -> {                                    // Rune ancienne
                List<Item> runes = new ArrayList<>(HarborRunes.RUNE_ITEMS.values());
                if (!runes.isEmpty()) give(pl, new ItemStack(runes.get(rnd.nextInt(runes.size()))));
            }
            case 12 -> {                                    // Amulette oubliée (JACKPOT)
                List<Item> amu = new ArrayList<>();
                for (var e : Accessories.ITEMS.entrySet())
                    if (e.getKey().lootable) amu.add(e.getValue());
                if (!amu.isEmpty()) give(pl, new ItemStack(amu.get(rnd.nextInt(amu.size()))));
            }
            case 13 -> {                                    // Armurerie du contrebandier
                Item[] guns = {
                        HarborBlocks.PIRATE_PISTOL, HarborBlocks.TROMBLON,
                        HarborBlocks.LONG_MUSKET, HarborBlocks.CRANK_SMG,
                        HarborBlocks.ESPINGOLE, HarborBlocks.REVOLVER,
                        HarborBlocks.BURST_CARBINE, HarborBlocks.HARPOON_GUN,
                };
                give(pl, new ItemStack(guns[rnd.nextInt(guns.length)]));
                give(pl, new ItemStack(HarborBlocks.LIGHT_BULLETS, 24));
                give(pl, new ItemStack(HarborBlocks.HEAVY_BULLETS, 12));
                give(pl, new ItemStack(HarborBlocks.CARTRIDGES, 12));
            }
            case 14 -> {                                    // Souffle du large
                buff(pl, StatusEffects.SPEED, 3600, 1);
                buff(pl, StatusEffects.RESISTANCE, 3600, 1);
                buff(pl, StatusEffects.REGENERATION, 600, 1);
                buff(pl, StatusEffects.WATER_BREATHING, 4800, 0);
                buff(pl, StatusEffects.FIRE_RESISTANCE, 3600, 0);
                buff(pl, StatusEffects.NIGHT_VISION, 4800, 0);
                extra = "§a3 min de bénédiction";
            }
            case 15 -> {                                    // Banc de poissons rares
                for (int i = 0; i < 16 + rnd.nextInt(9); i++) {
                    Item f = switch (rnd.nextInt(6)) {
                        case 0 -> Items.COD;
                        case 1 -> Items.SALMON;
                        case 2 -> Items.TROPICAL_FISH;
                        case 3 -> Items.PUFFERFISH;
                        case 4 -> Items.COOKED_SALMON;
                        default -> Items.COOKED_COD;
                    };
                    rain(world, pos, rnd, new ItemStack(f, 1 + rnd.nextInt(3)), 1);
                }
            }
            case 16 -> {                                    // Ça se multiplie !
                int n = 2 + rnd.nextInt(3);
                give(pl, new ItemStack(HarborLuckyBlock.LUCKY_BLOCK_ITEM, n));
                extra = "§e×" + n + " lucky blocks";
            }
            case 17 -> {                                    // Festin du Gouverneur
                give(pl, new ItemStack(Items.GOLDEN_APPLE, 2 + rnd.nextInt(3)));
                give(pl, new ItemStack(Items.GOLDEN_CARROT, 12));
                give(pl, new ItemStack(Items.COOKED_BEEF, 20));
                give(pl, new ItemStack(Items.CAKE, 1));
                buff(pl, StatusEffects.SATURATION, 60, 2);
            }
            case 18 -> {                                    // Carte au trésor
                give(pl, new ItemStack(HarborBlocks.TREASURE_MAP, 1));
                give(pl, new ItemStack(HarborBlocks.DUNGEON_MAP, 1));
                give(pl, new ItemStack(gg.echelon.harbor.item.HarborKeys.RUSTY_KEY,
                        2 + rnd.nextInt(2)));
            }

            // ═══════════════════ TRÈS CHIANTES (19-35) ═════════════════════

            case 19 -> {                                    // Embuscade des noyés
                int n = 4 + rnd.nextInt(3);
                for (int i = 0; i < n; i++) hostile(world, pl, rnd, EntityType.DROWNED, pos, 0.5, 5);
                extra = "§c×" + n;
            }
            case 20 -> {                                    // Ça tombe du ciel
                for (int i = 0; i < 3; i++) {
                    EntityType<? extends MobEntity> t = switch (rnd.nextInt(3)) {
                        case 0 -> EntityType.ZOMBIE;
                        case 1 -> EntityType.SKELETON;
                        default -> EntityType.SPIDER;
                    };
                    hostile(world, pl, rnd, t, pos, 9, 2);
                }
            }
            case 21 -> {                                    // Cage de verre (12 s)
                BlockPos c = pl.getBlockPos();
                for (int dx = -2; dx <= 2; dx++)
                    for (int dy = -1; dy <= 3; dy++)
                        for (int dz = -2; dz <= 2; dz++) {
                            boolean shell = Math.abs(dx) == 2 || Math.abs(dz) == 2
                                    || dy == -1 || dy == 3;
                            if (!shell) continue;
                            placeTemp(world, c.add(dx, dy, dz),
                                    Blocks.GLASS.getDefaultState(), 240, true);
                        }
                world.playSound(null, c, SoundEvents.BLOCK_GLASS_PLACE,
                        SoundCategory.BLOCKS, 1f, 0.7f);
                extra = "§712 s";
            }
            case 22 -> {                                    // Boussole folle
                if (sp != null) sp.networkHandler.requestTeleport(pl.getX(), pl.getY(), pl.getZ(),
                        pl.getYaw() + 180f, -20f);
                debuff(pl, StatusEffects.NAUSEA, 420, 0);
                debuff(pl, StatusEffects.SLOWNESS, 260, 1);
            }
            case 23 -> {                                    // Nuit noire (effet de VUE, pas de temps monde)
                debuff(pl, StatusEffects.DARKNESS, 320, 0);
                debuff(pl, StatusEffects.BLINDNESS, 120, 0);
                for (int i = 0; i < 3; i++) hostile(world, pl, rnd, EntityType.HUSK, pos, 0.5, 6);
            }
            case 24 -> {                                    // Bourse coupée (plafonnée)
                long bal = Gold.balance(pl.getUuid());
                long stolen = Math.min(500, Math.max(0, bal) * 15 / 100);
                if (stolen > 0) Gold.add(pl.getUuid(), -stolen);
                extra = "§c-" + stolen + " " + Gold.SYMBOL;
            }
            case 25 -> {                                    // Sens dessus dessous
                PlayerInventory inv = pl.getInventory();
                List<ItemStack> l = new ArrayList<>(inv.main);
                Collections.shuffle(l);
                for (int i = 0; i < inv.main.size(); i++) inv.main.set(i, l.get(i));
                inv.markDirty();
                if (sp != null) sp.currentScreenHandler.sendContentUpdates();
            }
            case 26 -> {                                    // Catapulte
                pl.setVelocity(pl.getVelocity().x, 1.55, pl.getVelocity().z);
                pl.velocityModified = true;
                buff(pl, StatusEffects.SLOW_FALLING, 260, 0);   // chiant, pas létal
                debuff(pl, StatusEffects.NAUSEA, 180, 0);
            }
            case 27 -> {                                    // Saut de puce
                if (sp != null) {
                    for (int i = 0; i < 20; i++) {
                        double a = rnd.nextDouble() * Math.PI * 2;
                        double d = 6 + rnd.nextDouble() * 7;
                        BlockPos t = BlockPos.ofFloored(pl.getX() + Math.cos(a) * d,
                                pl.getY(), pl.getZ() + Math.sin(a) * d);
                        if (!world.getBlockState(t).isAir()) continue;
                        if (!world.getBlockState(t.up()).isAir()) continue;
                        sp.networkHandler.requestTeleport(t.getX() + 0.5, t.getY(), t.getZ() + 0.5,
                                rnd.nextFloat() * 360f, pl.getPitch());
                        break;
                    }
                }
                debuff(pl, StatusEffects.NAUSEA, 140, 0);
            }
            case 28 -> {                                    // Famine
                pl.getHungerManager().setFoodLevel(1);
                pl.getHungerManager().setSaturationLevel(0f);
                debuff(pl, StatusEffects.HUNGER, 500, 1);
                debuff(pl, StatusEffects.WEAKNESS, 400, 0);
            }
            case 29 -> {                                    // Butin lâché (hotbar seulement)
                PlayerInventory inv = pl.getInventory();
                int n = 0;
                for (int i = 0; i < 9 && i < inv.main.size(); i++) {
                    ItemStack st = inv.main.get(i);
                    if (st.isEmpty()) continue;
                    inv.main.set(i, ItemStack.EMPTY);
                    pl.dropItem(st, true);      // retainOwnership : ramassable direct
                    n++;
                }
                inv.markDirty();
                if (sp != null) sp.currentScreenHandler.sendContentUpdates();
                extra = "§c" + n + " pile(s) au sol";
            }
            case 30 -> {                                    // Nuée de piranhas
                for (int i = 0; i < 5; i++) {
                    MobEntity m = hostile(world, pl, rnd, EntityType.SILVERFISH, pos, 0.4, 3);
                    if (m != null) {
                        m.setCustomName(Text.literal("§bPiranha"));
                        m.setCustomNameVisible(true);
                    }
                }
            }
            case 31 -> {                                    // Gel du grand large
                BlockPos c = pl.getBlockPos();
                for (int dx = -1; dx <= 1; dx++)
                    for (int dz = -1; dz <= 1; dz++)
                        placeTemp(world, c.add(dx, 0, dz),
                                Blocks.POWDER_SNOW.getDefaultState(), 200, false);
                pl.setFrozenTicks(420);
                debuff(pl, StatusEffects.SLOWNESS, 320, 2);
                world.playSound(null, c, SoundEvents.BLOCK_POWDER_SNOW_PLACE,
                        SoundCategory.BLOCKS, 1f, 0.8f);
            }
            case 32 -> {                                    // Toile du Kraken
                BlockPos c = pl.getBlockPos();
                for (int dx = -1; dx <= 1; dx++)
                    for (int dy = 0; dy <= 2; dy++)
                        for (int dz = -1; dz <= 1; dz++)
                            placeTemp(world, c.add(dx, dy, dz),
                                    Blocks.COBWEB.getDefaultState(), 220, false);
                debuff(pl, StatusEffects.SLOWNESS, 240, 1);
            }
            case 33 -> {                                    // Rôdeur invisible
                MobEntity m = hostile(world, pl, rnd, EntityType.ZOMBIE, pos, 0.5, 7);
                if (m != null) {
                    m.addStatusEffect(new StatusEffectInstance(StatusEffects.INVISIBILITY, 3600, 0, false, false));
                    m.addStatusEffect(new StatusEffectInstance(StatusEffects.SPEED, 3600, 1, false, false));
                    m.setCustomName(Text.literal("§8Rôdeur"));
                }
                world.playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_ZOMBIE_AMBIENT,
                        SoundCategory.HOSTILE, 1f, 0.5f);
            }
            case 34 -> {                                    // Armure éparpillée
                PlayerInventory inv = pl.getInventory();
                int n = 0;
                for (int i = 0; i < inv.armor.size(); i++) {
                    ItemStack st = inv.armor.get(i);
                    if (st.isEmpty()) continue;
                    inv.armor.set(i, ItemStack.EMPTY);
                    ItemEntity ie = new ItemEntity(world, pos.x, pos.y + 1.0, pos.z, st);
                    ie.setVelocity((rnd.nextDouble() - 0.5) * 0.55, 0.38,
                            (rnd.nextDouble() - 0.5) * 0.55);
                    ie.setPickupDelay(30);
                    world.spawnEntity(ie);
                    n++;
                }
                inv.markDirty();
                if (sp != null) sp.currentScreenHandler.sendContentUpdates();
                extra = "§c" + n + " pièce(s) éjectée(s)";
            }
            case 35 -> {                                    // Un mimic en sort
                MimicEntity m = Harbor.MIMIC.create(world);
                if (m != null) {
                    m.setMimicked(DriftEntity.V_BARREL);
                    m.refreshPositionAndAngles(pos.x, pos.y, pos.z, rnd.nextFloat() * 360f, 0);
                    world.spawnEntity(m);
                    m.setTarget(pl);
                    m.playReveal(world);
                }
            }

            // ═══════════════════ TROLL / NEUTRES (36-39) ═══════════════════

            case 36 -> extra = "§8(sérieusement, rien)";
            case 37 -> {                                    // Un œuf.
                give(pl, new ItemStack(Items.EGG, 1));
                extra = "§7voilà. un œuf.";
            }
            case 38 -> {                                    // Poulet du bord
                var chick = EntityType.CHICKEN.create(world);
                if (chick != null) {
                    chick.refreshPositionAndAngles(pos.x, pos.y + 0.2, pos.z,
                            rnd.nextFloat() * 360f, 0);
                    world.spawnEntity(chick);
                }
                extra = "§7cot.";
            }
            default -> {                                    // 39 : Arnaque du bazar
                Item junk = switch (rnd.nextInt(5)) {
                    case 0 -> Items.STICK;
                    case 1 -> Items.DEAD_BUSH;
                    case 2 -> Items.ROTTEN_FLESH;
                    case 3 -> Items.WOODEN_HOE;
                    default -> Items.PAPER;
                };
                give(pl, new ItemStack(junk, 1));
                extra = "§7« c'est cadeau »";
            }
        }

        announce(pl, outcome, extra);
    }

    // ══════════════════════════════ OUTILS ════════════════════════════════

    /** son + particules AVANT l'effet : le joueur sait tout de suite dans quel camp il est. */
    private static void fanfare(PlayerEntity pl, ServerWorld world, Vec3d pos, int outcome) {
        BlockPos bp = BlockPos.ofFloored(pos);
        if (isTroll(outcome)) {
            world.playSound(null, bp, SoundEvents.BLOCK_NOTE_BLOCK_BASS.value(),
                    SoundCategory.PLAYERS, 0.9f, 0.55f);
            world.spawnParticles(ParticleTypes.SMOKE, pos.x, pos.y + 0.6, pos.z,
                    16, 0.4, 0.3, 0.4, 0.03);
        } else if (isGood(outcome)) {
            world.playSound(null, bp, SoundEvents.ENTITY_PLAYER_LEVELUP,
                    SoundCategory.PLAYERS, 1f, 1.5f);
            world.playSound(null, bp, SoundEvents.BLOCK_NOTE_BLOCK_CHIME.value(),
                    SoundCategory.PLAYERS, 0.8f, 1.9f);
            world.spawnParticles(ParticleTypes.TOTEM_OF_UNDYING, pos.x, pos.y + 0.7, pos.z,
                    40, 0.6, 0.5, 0.6, 0.18);
            world.spawnParticles(ParticleTypes.HAPPY_VILLAGER, pos.x, pos.y + 0.6, pos.z,
                    24, 0.6, 0.4, 0.6, 0.06);
        } else {
            world.playSound(null, bp, SoundEvents.ENTITY_ELDER_GUARDIAN_CURSE,
                    SoundCategory.PLAYERS, 0.7f, 1.2f);
            world.playSound(null, bp, SoundEvents.BLOCK_NOTE_BLOCK_BASS.value(),
                    SoundCategory.PLAYERS, 1f, 0.5f);
            world.spawnParticles(ParticleTypes.LARGE_SMOKE, pos.x, pos.y + 0.6, pos.z,
                    40, 0.7, 0.5, 0.7, 0.04);
            world.spawnParticles(ParticleTypes.ANGRY_VILLAGER, pos.x, pos.y + 1.0, pos.z,
                    12, 0.5, 0.3, 0.5, 0.02);
        }
    }

    /** actionbar : « 🎲 Lucky Block — <nom de l'issue> » (+ détail éventuel). */
    private static void announce(PlayerEntity pl, int outcome, String extra) {
        String color = isTroll(outcome) ? "§7" : (isGood(outcome) ? "§a" : "§c");
        String icon  = isTroll(outcome) ? "§8•" : (isGood(outcome) ? "§a✦" : "§4✖");
        pl.sendMessage(Text.literal("§e🎲 §7Lucky Block " + icon + " " + color + NAMES[outcome]
                + (extra == null ? "" : " §8· " + extra)), true);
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

    private static void buff(PlayerEntity pl, RegistryEntry<net.minecraft.entity.effect.StatusEffect> e,
                             int dur, int amp) {
        pl.addStatusEffect(new StatusEffectInstance(e, dur, amp));
    }

    private static void debuff(PlayerEntity pl, RegistryEntry<net.minecraft.entity.effect.StatusEffect> e,
                               int dur, int amp) {
        pl.addStatusEffect(new StatusEffectInstance(e, dur, amp));
    }

    /**
     * fait apparaître un hostile qui prend le joueur pour cible. Volontairement
     * NON persistant : il despawne tout seul, aucune pollution durable du monde.
     */
    private static MobEntity hostile(ServerWorld world, PlayerEntity pl, Random rnd,
                                     EntityType<? extends MobEntity> type, Vec3d pos,
                                     double dy, double spread) {
        MobEntity m = type.create(world);
        if (m == null) return null;
        m.refreshPositionAndAngles(
                pos.x + (rnd.nextDouble() - 0.5) * spread, pos.y + dy,
                pos.z + (rnd.nextDouble() - 0.5) * spread, rnd.nextFloat() * 360f, 0);
        world.spawnEntity(m);
        m.setTarget(pl);
        return m;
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
     * SYMBOLE de l'issue — l'item sur lequel les trois rouleaux de la machine
     * à sous s'arrêtent. Appelé côté CLIENT (écran) : n'utilise que des items
     * déjà enregistrés par l'initialiseur commun, jamais d'état serveur.
     */
    public static Item icon(int outcome) {
        return switch (outcome) {
            // ── bonnes ──
            case 0 -> Items.GOLD_INGOT;
            case 1 -> Items.GOLD_BLOCK;
            case 2 -> Items.DIAMOND_CHESTPLATE;
            case 3 -> HarborNewItems.LAB_TOKEN;
            case 4 -> Items.DIAMOND;
            case 5 -> HarborBlocks.ECHELONIUM;
            case 6 -> HarborBlocks.ZIRCON_INGOT;
            case 7 -> Items.SADDLE;
            case 8 -> Items.POTION;
            case 9 -> Items.EXPERIENCE_BOTTLE;
            case 10 -> Items.CHEST;
            case 11 -> Items.AMETHYST_SHARD;
            case 12 -> Items.HEART_OF_THE_SEA;
            case 13 -> HarborBlocks.PIRATE_PISTOL;
            case 14 -> Items.BEACON;
            case 15 -> Items.TROPICAL_FISH;
            case 16 -> HarborLuckyBlock.LUCKY_BLOCK_ITEM;
            case 17 -> Items.GOLDEN_APPLE;
            case 18 -> HarborBlocks.TREASURE_MAP;
            // ── chiantes ──
            case 19 -> Items.ROTTEN_FLESH;
            case 20 -> Items.SKELETON_SKULL;
            case 21 -> Items.GLASS;
            case 22 -> Items.COMPASS;
            case 23 -> Items.BLACK_DYE;
            case 24 -> Items.SHEARS;
            case 25 -> Items.HOPPER;
            case 26 -> Items.FIREWORK_ROCKET;
            case 27 -> Items.ENDER_PEARL;
            case 28 -> Items.BONE;
            case 29 -> Items.DROPPER;
            case 30 -> Items.COD;
            case 31 -> Items.POWDER_SNOW_BUCKET;
            case 32 -> Items.COBWEB;
            case 33 -> Items.POTION;
            case 34 -> Items.IRON_CHESTPLATE;
            case 35 -> Items.TRAPPED_CHEST;
            // ── troll ──
            case 36 -> Items.BARRIER;
            case 37 -> Items.EGG;
            case 38 -> Items.CHICKEN;
            default -> Items.STICK;
        };
    }
}
