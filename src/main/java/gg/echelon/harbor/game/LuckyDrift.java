package gg.echelon.harbor.game;

import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.HarborNewItems;
import gg.echelon.harbor.entity.DriftEntity;
import gg.echelon.harbor.entity.MimicEntity;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.PotionContentsComponent;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.math.random.Random;
import net.minecraft.world.World;

/**
 * LUCKYBLOCK AQUATIQUE — le débris doré (variante
 * {@value DriftEntity#V_LUCKY}). L'ouvrir tire UNE issue parmi 20, dix bonnes
 * et dix mauvaises, chacune unique et annoncée en actionbar par son nom.
 *
 * <p>Règles de sécurité maison :</p>
 * <ul>
 *   <li>l'explosion utilise {@link World.ExplosionSourceType#NONE} : elle fait
 *       mal au joueur mais ne casse AUCUN bloc — un radeau ne doit jamais être
 *       détruit par un objet ramassé dessus ;</li>
 *   <li>l'« extinction des lumières » est un effet de VUE (Darkness) et non une
 *       modification de blocs, pour la même raison ;</li>
 *   <li>le vol d'Or est plafonné et ne peut pas rendre le solde négatif.</li>
 * </ul>
 */
public final class LuckyDrift {

    /** 10 bonnes + 10 mauvaises — l'ordre EST l'index d'issue (0-19). */
    public static final String[] NAMES = {
            // ── bonnes (0-9) ──
            "Tas d'Or", "Jeton de laboratoire", "Trouvaille rare", "Pluie de poissons",
            "Potion Harbor", "Souffle du large", "Caisse d'outils", "XP de métier",
            "Ça se multiplie !", "Coffre de matériaux",
            // ── mauvaises (10-19) ──
            "Baril piégé", "Embuscade", "Bourse coupée", "Colère du ciel",
            "Eau croupie", "Un mimic en sort", "Roulis inversé", "Extinction des feux",
            "Nuage d'encre", "…rien du tout",
    };

    public static final int COUNT = NAMES.length;

    private LuckyDrift() {}

    /** tire et applique une issue ; rend son index (0-19). */
    public static int open(PlayerEntity pl, ServerWorld world, Vec3d pos) {
        Random rnd = world.random;
        int outcome = rnd.nextInt(COUNT);
        boolean good = outcome < 10;

        world.playSound(null, pl.getBlockPos(),
                good ? SoundEvents.ENTITY_PLAYER_LEVELUP : SoundEvents.ENTITY_ITEM_BREAK,
                SoundCategory.PLAYERS, 0.9f, good ? 1.4f : 0.7f);
        world.spawnParticles(good ? ParticleTypes.HAPPY_VILLAGER : ParticleTypes.SMOKE,
                pos.x, pos.y + 0.6, pos.z, 22, 0.5, 0.4, 0.5, 0.06);

        switch (outcome) {
            // ══ BONNES ═══════════════════════════════════════════════════
            case 0 -> {                                       // gros tas d'Or
                long n = 260 + rnd.nextInt(360);
                Gold.add(pl.getUuid(), n);
                announce(pl, outcome, "§6+" + n + " " + Gold.SYMBOL);
                return outcome;
            }
            case 1 -> give(pl, new ItemStack(HarborNewItems.LAB_TOKEN, 1));
            case 2 -> give(pl, rareItem(rnd));                // item rare aléatoire
            case 3 -> {                                       // pluie de poissons
                for (int i = 0; i < 14 + rnd.nextInt(7); i++) {
                    ItemStack fish = new ItemStack(switch (rnd.nextInt(4)) {
                        case 0 -> Items.COD;
                        case 1 -> Items.SALMON;
                        case 2 -> Items.TROPICAL_FISH;
                        default -> Items.COOKED_SALMON;
                    }, 1 + rnd.nextInt(2));
                    ItemEntity ie = new ItemEntity(world,
                            pos.x + (rnd.nextDouble() - 0.5) * 4, pos.y + 4 + rnd.nextDouble() * 2,
                            pos.z + (rnd.nextDouble() - 0.5) * 4, fish);
                    ie.setVelocity(0, -0.1, 0);
                    world.spawnEntity(ie);
                }
            }
            case 4 -> {                                       // potion Harbor
                ItemStack p = new ItemStack(Items.POTION);
                p.set(DataComponentTypes.POTION_CONTENTS, new PotionContentsComponent(switch (rnd.nextInt(5)) {
                    case 0 -> HarborPotions.STRENGTH_KRAKEN;
                    case 1 -> HarborPotions.SWIFTNESS_ABYSSAL;
                    case 2 -> HarborPotions.REGENERATION_CORAIL;
                    case 3 -> HarborPotions.SEA_LEGS;
                    default -> HarborPotions.DEEP_EYE;
                }));
                give(pl, p);
            }
            case 5 -> {                                       // buff temporaire
                pl.addStatusEffect(new StatusEffectInstance(StatusEffects.SPEED, 1800, 1));
                pl.addStatusEffect(new StatusEffectInstance(StatusEffects.RESISTANCE, 1800, 0));
                pl.addStatusEffect(new StatusEffectInstance(StatusEffects.REGENERATION, 400, 0));
                pl.addStatusEffect(new StatusEffectInstance(StatusEffects.WATER_BREATHING, 2400, 0));
            }
            case 6 -> {                                       // caisse d'outils
                give(pl, new ItemStack(Items.IRON_PICKAXE));
                give(pl, new ItemStack(Items.IRON_AXE));
                give(pl, new ItemStack(Items.IRON_SHOVEL));
                give(pl, new ItemStack(Items.TORCH, 24));
                give(pl, new ItemStack(Items.BUCKET));
            }
            case 7 -> {                                       // XP de métier
                if (pl instanceof net.minecraft.server.network.ServerPlayerEntity sp) {
                    Jobs.Job j = Jobs.Job.values()[rnd.nextInt(Jobs.Job.values().length)];
                    Jobs.addXp(sp, j, 120 + rnd.nextInt(120));
                    announce(pl, outcome, "§b" + Jobs.displayName(j));
                    return outcome;
                }
            }
            case 8 -> {                                       // un SECOND luckyblock
                DriftEntity d = Harbor.DRIFT.create(world);
                if (d != null) {
                    d.setVariant(DriftEntity.V_LUCKY);
                    d.refreshPositionAndAngles(pos.x + (rnd.nextDouble() - 0.5) * 3, pos.y,
                            pos.z + (rnd.nextDouble() - 0.5) * 3, rnd.nextFloat() * 360f, 0);
                    world.spawnEntity(d);
                }
            }
            case 9 -> {                                       // coffre de matériaux
                give(pl, new ItemStack(Items.OAK_PLANKS, 48));
                give(pl, new ItemStack(Items.IRON_INGOT, 8 + rnd.nextInt(8)));
                give(pl, new ItemStack(Items.GLASS, 16));
                give(pl, new ItemStack(Items.STRING, 12));
                give(pl, new ItemStack(HarborBlocks.ECHELONIUM, 2));
            }

            // ══ MAUVAISES ════════════════════════════════════════════════
            case 10 -> {                                      // explosion (0 bloc cassé)
                world.createExplosion(null, pos.x, pos.y + 0.4, pos.z, 2.4f,
                        World.ExplosionSourceType.NONE);
            }
            case 11 -> {                                      // 3 mobs hostiles
                for (int i = 0; i < 3; i++) {
                    var m = EntityType.DROWNED.create(world);
                    if (m == null) continue;
                    m.refreshPositionAndAngles(pos.x + (rnd.nextDouble() - 0.5) * 5, pos.y + 0.5,
                            pos.z + (rnd.nextDouble() - 0.5) * 5, rnd.nextFloat() * 360f, 0);
                    m.setTarget(pl);
                    world.spawnEntity(m);
                }
            }
            case 12 -> {                                      // vol d'Or (plafonné)
                long bal = Gold.balance(pl.getUuid());
                long stolen = Math.min(400, Math.max(0, bal) * 15 / 100);
                if (stolen > 0) Gold.add(pl.getUuid(), -stolen);
                announce(pl, outcome, "§c-" + stolen + " " + Gold.SYMBOL);
                return outcome;
            }
            case 13 -> {                                      // foudre
                var bolt = EntityType.LIGHTNING_BOLT.create(world);
                if (bolt != null) {
                    bolt.refreshPositionAfterTeleport(pos.x, pos.y, pos.z);
                    world.spawnEntity(bolt);
                }
            }
            case 14 -> {                                      // effets négatifs
                pl.addStatusEffect(new StatusEffectInstance(StatusEffects.POISON, 200, 0));
                pl.addStatusEffect(new StatusEffectInstance(StatusEffects.SLOWNESS, 300, 1));
                pl.addStatusEffect(new StatusEffectInstance(StatusEffects.WEAKNESS, 300, 0));
                pl.addStatusEffect(new StatusEffectInstance(StatusEffects.HUNGER, 300, 0));
            }
            case 15 -> {                                      // un mimic en sort
                MimicEntity m = Harbor.MIMIC.create(world);
                if (m != null) {
                    m.setMimicked(DriftEntity.V_BARREL);
                    m.refreshPositionAndAngles(pos.x, pos.y, pos.z, rnd.nextFloat() * 360f, 0);
                    world.spawnEntity(m);
                    m.setTarget(pl);
                    m.playReveal(world);
                }
            }
            case 16 -> {                                      // inversion / roulis
                pl.addStatusEffect(new StatusEffectInstance(StatusEffects.NAUSEA, 260, 0));
                pl.addStatusEffect(new StatusEffectInstance(StatusEffects.LEVITATION, 40, 0));
                pl.addStatusEffect(new StatusEffectInstance(StatusEffects.SLOWNESS, 120, 2));
            }
            case 17 -> {                                      // extinction des feux (effet de VUE)
                pl.addStatusEffect(new StatusEffectInstance(StatusEffects.DARKNESS, 300, 0));
                world.playSound(null, pl.getBlockPos(), SoundEvents.BLOCK_FIRE_EXTINGUISH,
                        SoundCategory.PLAYERS, 1f, 0.6f);
            }
            case 18 -> {                                      // nuage d'encre
                pl.addStatusEffect(new StatusEffectInstance(StatusEffects.BLINDNESS, 160, 0));
                world.spawnParticles(ParticleTypes.SQUID_INK,
                        pos.x, pos.y + 0.8, pos.z, 90, 1.6, 1.0, 1.6, 0.05);
                give(pl, new ItemStack(Items.INK_SAC, 2));
            }
            default -> {                                      // 19 : rien du tout (troll)
                world.playSound(null, pl.getBlockPos(), SoundEvents.BLOCK_NOTE_BLOCK_BASS.value(),
                        SoundCategory.PLAYERS, 0.8f, 0.6f);
            }
        }
        announce(pl, outcome, null);
        return outcome;
    }

    /** item rare aléatoire — pioché dans les emblématiques Harbor. */
    private static ItemStack rareItem(Random rnd) {
        return switch (rnd.nextInt(7)) {
            case 0 -> new ItemStack(HarborBlocks.ZIRCON_INGOT, 2 + rnd.nextInt(3));
            case 1 -> new ItemStack(HarborBlocks.TREASURE_MAP, 1);
            case 2 -> new ItemStack(HarborBlocks.HARPOON, 1);
            case 3 -> new ItemStack(HarborBlocks.PIRATE_PISTOL, 1);
            case 4 -> new ItemStack(gg.echelon.harbor.item.HarborKeys.RUSTY_KEY, 1 + rnd.nextInt(2));
            case 5 -> new ItemStack(HarborBlocks.GOLDEN_TREASURE, 1);
            default -> new ItemStack(Items.DIAMOND, 2 + rnd.nextInt(3));
        };
    }

    private static void give(PlayerEntity pl, ItemStack s) {
        if (!pl.giveItemStack(s)) pl.dropItem(s, false);
    }

    /** actionbar : « 🎲 Luckyblock — <nom de l'issue> » (+ détail éventuel). */
    private static void announce(PlayerEntity pl, int outcome, String extra) {
        String color = outcome < 10 ? "§a" : "§c";
        pl.sendMessage(Text.literal("§e🎲 §7Luckyblock — " + color + NAMES[outcome]
                + (extra == null ? "" : " §8· " + extra)), true);
    }
}
