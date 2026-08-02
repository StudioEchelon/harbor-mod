package gg.echelon.harbor.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.Command;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.network.JobLevelUpPayload;
import gg.echelon.harbor.network.JobXpPayload;
import gg.echelon.harbor.network.JobsDataPayload;
import gg.echelon.harbor.util.SafeIO;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityCombatEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.CropBlock;
import net.minecraft.block.NetherWartBlock;
import net.minecraft.entity.Entity;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.stat.Stats;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static net.minecraft.server.command.CommandManager.literal;

/**
 * MÉTIERS — 5 métiers (mineur, bûcheron, chasseur, pêcheur, agriculteur),
 * 50 niveaux chacun, XP 100 % serveur (aucune confiance au client).
 *
 * <ul>
 *   <li>Courbe : XP(n→n+1) = round(80·n^1,6 / 5)·5 — niveau 2 en ~2 min,
 *       niveau 50 ≈ 783 530 XP cumulée (dizaines d'heures).</li>
 *   <li>Palier tous les 5 niveaux : Or crédité à la volée ; clés de caisse
 *       aux 10/20/25/35/40/50 ; échelonium aux 25/50 ; cosmétique « crown »
 *       au premier niveau 50.</li>
 *   <li>Bonus passifs linéaires (cf. {@link #doubleOreChance} &amp; co) lus par
 *       les hooks de gameplay.</li>
 *   <li>Anti-abus : blocs posés par des joueurs (UseBlockCallback, set borné
 *       à {@link #PLACED_CAP} avec éviction FIFO) → aucune XP au re-cassage ;
 *       cultures mûres uniquement ; kill près d'un spawner → XP nulle.</li>
 *   <li>Persistance : pattern CoinZ — JSON monde {@code harbor_jobs.json},
 *       SafeIO atomique, flush coalescé 1/min.</li>
 * </ul>
 */
public final class Jobs {

    /** l'ordre est le contrat réseau (Job.ordinal() dans les payloads). */
    public enum Job { MINEUR, BUCHERON, CHASSEUR, PECHEUR, AGRICULTEUR }

    public static final int MAX_LEVEL = 50;
    private static final int JOB_COUNT = Job.values().length;

    /** XP cumulée pour ATTEINDRE le niveau (index = niveau, [1..50]). */
    private static final long[] CUM = new long[MAX_LEVEL + 1];
    static {
        long c = 0;
        for (int n = 1; n < MAX_LEVEL; n++) {
            c += Math.round(80 * Math.pow(n, 1.6) / 5) * 5;
            CUM[n + 1] = c;
        }
    }

    /** XP requise pour passer du niveau n au suivant (0 au niveau max). */
    public static long xpNeed(int level) {
        return level >= MAX_LEVEL ? 0 : CUM[level + 1] - CUM[level];
    }

    public static int levelFromTotal(long total) {
        int lv = 1;
        while (lv < MAX_LEVEL && total >= CUM[lv + 1]) lv++;
        return lv;
    }

    // ── état par joueur : long[5] d'XP totale ─────────────────────────
    private static final Map<UUID, long[]> XP = new ConcurrentHashMap<>();
    private static volatile boolean dirty;
    private static MinecraftServer server;

    /** blocs posés par des joueurs (clé = dim.hash ^ pos.asLong), FIFO borné. */
    private static final int PLACED_CAP = 100_000;
    private static final LinkedHashSet<Long> PLACED = new LinkedHashSet<>();

    /** delta de stat FISH_CAUGHT par joueur (pêche canne, pattern Achievements). */
    private static final Map<UUID, Integer> FISH_STAT = new HashMap<>();

    private Jobs() {}

    // ═════════════════════════ API de lecture (bonus passifs) ═════════════════

    public static int level(UUID id, Job j) { return levelFromTotal(total(id, j)); }
    public static long total(UUID id, Job j) {
        long[] a = XP.get(id);
        return a == null ? 0 : a[j.ordinal()];
    }

    /** Mineur — chance de doubler le butin d'un minerai (0,6 %/niv, 30 % @50). */
    public static float doubleOreChance(UUID id) { return level(id, Job.MINEUR) * 0.006f; }
    /** Bûcheron — chance de sciage (bûche en double, 0,6 %/niv). */
    public static float sawmillChance(UUID id) { return level(id, Job.BUCHERON) * 0.006f; }
    /** Chasseur — chance d'une prime d'Or sur un kill (0,5 %/niv, 25 % @50). */
    public static float bountyChance(UUID id) { return level(id, Job.CHASSEUR) * 0.005f; }
    /** Pêcheur — chance d'une prise bonus (poisson supplémentaire, 0,5 %/niv). */
    public static float bonusCatchChance(UUID id) { return level(id, Job.PECHEUR) * 0.005f; }
    /** Agriculteur — chance de double récolte (0,6 %/niv). */
    public static float doubleCropChance(UUID id) { return level(id, Job.AGRICULTEUR) * 0.006f; }

    // ═════════════════════════ gain d'XP (cœur) ═══════════════════════════════

    /** crédite {@code n} XP ; gère niveaux, paliers, toasts, annonce. */
    public static void addXp(ServerPlayerEntity pl, Job j, int n) {
        if (pl == null || n <= 0 || pl.isSpectator()) return;
        UUID id = pl.getUuid();
        // APPRENTISSAGE (Lab.T_LEARN) : multiplicateur sur TOUS les gains d'XP —
        // point de branchement UNIQUE, tous les hooks passent par ici.
        n = Math.max(1, Math.round(n * Lab.jobsXpMul(id)));
        long[] a = XP.computeIfAbsent(id, k -> new long[JOB_COUNT]);
        int before = levelFromTotal(a[j.ordinal()]);
        a[j.ordinal()] += n;
        int after = levelFromTotal(a[j.ordinal()]);
        dirty = true;

        long in = a[j.ordinal()] - CUM[after];
        ServerPlayNetworking.send(pl, new JobXpPayload(j.ordinal(), n, in, xpNeed(after), after));

        for (int lv = before + 1; lv <= after; lv++) onLevelUp(pl, j, lv);
        // rafraîchit l'écran /metiers s'il est ouvert (open=false : jamais forcé)
        if (after > before) sendData(pl, false);
    }

    private static void onLevelUp(ServerPlayerEntity pl, Job j, int lv) {
        boolean epic = lv == 10 || lv == 25 || lv == 50;
        String unlock = grantReward(pl, j, lv);
        if (unlock == null) unlock = nextInfo(pl.getUuid(), j, lv);
        ServerPlayNetworking.send(pl, new JobLevelUpPayload(j.ordinal(), lv, unlock, epic));

        // lucky block de MÉTIER : 1 bloc du métier par niveau gagné (JobLucky)
        gg.echelon.harbor.HarborJobLucky.giveLevelBlock(pl, j);

        if (epic) {
            // particules autour du joueur + annonce globale (grands paliers seulement)
            pl.getServerWorld().spawnParticles(ParticleTypes.TOTEM_OF_UNDYING,
                    pl.getX(), pl.getY() + 1.2, pl.getZ(), 60, 0.7, 0.9, 0.7, 0.25);
            pl.getServerWorld().spawnParticles(ParticleTypes.FIREWORK,
                    pl.getX(), pl.getY() + 1.0, pl.getZ(), 30, 0.5, 0.7, 0.5, 0.1);
            pl.getServerWorld().playSound(null, pl.getBlockPos(),
                    SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundCategory.PLAYERS, 0.7f, 1.1f);
            if (server != null) {
                Text msg = Text.literal("★ " + pl.getGameProfile().getName()
                                + " est passé " + displayName(j) + " niveau " + lv + " !")
                        .styled(s -> s.withColor(0xF2B33D));
                server.getPlayerManager().broadcast(msg, false);
            }
        }
    }

    public static String displayName(Job j) {
        return switch (j) {
            case MINEUR -> "Mineur"; case BUCHERON -> "Bûcheron"; case CHASSEUR -> "Chasseur";
            case PECHEUR -> "Pêcheur"; case AGRICULTEUR -> "Agriculteur";
        };
    }

    // ═════════════════════════ paliers de récompense ══════════════════════════

    /** Or crédité au palier {@code lv} (multiples de 5 uniquement). */
    public static int goldAt(int lv) {
        return switch (lv) {
            case 5 -> 250; case 10 -> 500; case 15 -> 750; case 20 -> 1000;
            case 25 -> 1500; case 30 -> 2000; case 35 -> 2500; case 40 -> 3000;
            case 45 -> 4000; case 50 -> 6000; default -> 0;
        };
    }

    /** clés de caisse au palier. */
    public static int keysAt(int lv) {
        return switch (lv) { case 10, 20, 25, 35 -> 1; case 40 -> 2; case 50 -> 3; default -> 0; };
    }

    /** échelonium au palier. */
    public static int echeloniumAt(int lv) {
        return switch (lv) { case 25 -> 8; case 50 -> 32; default -> 0; };
    }

    /** verse le palier (automatique, pas de « réclamer ») ; null si niveau sans palier. */
    private static String grantReward(ServerPlayerEntity pl, Job j, int lv) {
        if (lv % 5 != 0) return null;
        int gold = goldAt(lv), keys = keysAt(lv), ech = echeloniumAt(lv);
        Gold.add(pl.getUuid(), gold);
        if (keys > 0) Crates.giveKey(pl, keys);
        if (ech > 0) pl.giveItemStack(new ItemStack(HarborBlocks.ECHELONIUM, ech));
        StringBuilder sb = new StringBuilder("Palier : " + gold + " Or");
        if (keys > 0) sb.append(" + ").append(keys).append(keys > 1 ? " clés" : " clé");
        if (ech > 0) sb.append(" + ").append(ech).append(" échelonium");
        if (lv == 50) sb.append(" + couronne");
        if (lv == 50) Cosmetics.grant(pl, "crown");
        return sb.toString();
    }

    /** ligne « ce que ça débloque » hors palier : bonus passif + prochain palier. */
    private static String nextInfo(UUID id, Job j, int lv) {
        String bonus = switch (j) {
            case MINEUR -> "Double minerai : " + pct(lv * 0.6f);
            case BUCHERON -> "Sciage : " + pct(lv * 0.6f);
            case CHASSEUR -> "Prime de chasse : " + pct(lv * 0.5f);
            case PECHEUR -> "Prise bonus : " + pct(lv * 0.5f);
            case AGRICULTEUR -> "Double récolte : " + pct(lv * 0.6f);
        };
        int next = ((lv / 5) + 1) * 5;
        return next <= MAX_LEVEL ? bonus + " · Niv " + next + " : " + goldAt(next) + " Or" : bonus;
    }

    private static String pct(float p) {
        return (p == (int) p ? String.valueOf((int) p) : String.format("%.1f", p)) + " %";
    }

    // ═════════════════════════ valeurs d'XP par action ════════════════════════

    /** valeur mineur d'un bloc (0 = pas un bloc de mineur). */
    private static int oreXp(BlockState st) {
        Block b = st.getBlock();
        if (st.isOf(HarborBlocks.ECHELONIUM_ORE)) return 60;
        if (b == Blocks.DIAMOND_ORE || b == Blocks.DEEPSLATE_DIAMOND_ORE) return 40;
        if (b == Blocks.EMERALD_ORE || b == Blocks.DEEPSLATE_EMERALD_ORE) return 35;
        if (b == Blocks.ANCIENT_DEBRIS) return 50;
        if (b == Blocks.GOLD_ORE || b == Blocks.DEEPSLATE_GOLD_ORE || b == Blocks.NETHER_GOLD_ORE) return 18;
        if (b == Blocks.IRON_ORE || b == Blocks.DEEPSLATE_IRON_ORE) return 12;
        if (b == Blocks.LAPIS_ORE || b == Blocks.DEEPSLATE_LAPIS_ORE) return 12;
        if (b == Blocks.REDSTONE_ORE || b == Blocks.DEEPSLATE_REDSTONE_ORE) return 10;
        if (b == Blocks.COAL_ORE || b == Blocks.DEEPSLATE_COAL_ORE) return 8;
        if (b == Blocks.COPPER_ORE || b == Blocks.DEEPSLATE_COPPER_ORE) return 6;
        // filons custom du fond marin (FloorOres) : tout id d'ore restant
        String path = net.minecraft.registry.Registries.BLOCK.getId(b).getPath();
        if (path.endsWith("_ore")) return 15;
        if (b == Blocks.STONE || b == Blocks.DEEPSLATE || b == Blocks.COBBLESTONE
                || b == Blocks.COBBLED_DEEPSLATE || b == Blocks.TUFF || b == Blocks.ANDESITE
                || b == Blocks.DIORITE || b == Blocks.GRANITE) return 2;
        return 0;
    }

    /** valeur chasseur d'une victime (0 = pas un mob de chasseur). */
    private static int huntXp(Entity e) {
        if (e instanceof gg.echelon.harbor.entity.KrakenEntity) return 300;
        if (e instanceof gg.echelon.harbor.entity.CaptainEntity) return 400;
        if (e instanceof gg.echelon.harbor.entity.SharkEntity) return 25;
        if (e instanceof gg.echelon.harbor.entity.SeaEndermanEntity) return 25;
        if (e instanceof gg.echelon.harbor.entity.SeaArcherEntity) return 20;
        if (e instanceof gg.echelon.harbor.entity.SeaCreeperEntity) return 15;
        if (e instanceof net.minecraft.entity.mob.WitchEntity) return 20;
        if (e instanceof net.minecraft.entity.mob.EndermanEntity) return 20;
        if (e instanceof net.minecraft.entity.mob.CreeperEntity) return 12;
        if (e instanceof net.minecraft.entity.mob.GuardianEntity) return 15;
        if (e instanceof HostileEntity) return 8;
        return 0;
    }

    /** valeur agriculteur d'un bloc cassé MÛR (0 sinon — jamais d'XP verte). */
    private static int cropXp(BlockState st) {
        Block b = st.getBlock();
        if (b instanceof CropBlock c) return c.isMature(st) ? 4 : 0;
        if (b instanceof NetherWartBlock) return st.get(NetherWartBlock.AGE) >= 3 ? 5 : 0;
        if (b == Blocks.MELON || b == Blocks.PUMPKIN) return 4;
        if (b == Blocks.SUGAR_CANE) return 2;
        if (b == Blocks.KELP || b == Blocks.KELP_PLANT) return 1;
        if (b == Blocks.COCOA) return st.get(net.minecraft.block.CocoaBlock.AGE) >= 2 ? 4 : 0;
        return 0;
    }

    // ═════════════════════════ hooks appelés depuis le gameplay ═══════════════

    /** harpon : poisson harponné (HarpoonItem.use). */
    public static void onHarpoonCatch(ServerPlayerEntity pl) {
        addXp(pl, Job.PECHEUR, 20);
        maybeBonusFish(pl);
    }

    /** filet de pêche : prise produite près de {@code pos} → crédite le plus proche. */
    public static void onNetCatch(net.minecraft.server.world.ServerWorld w, BlockPos pos) {
        ServerPlayerEntity near = (ServerPlayerEntity) w.getClosestPlayer(
                pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, 12, false);
        if (near != null) { addXp(near, Job.PECHEUR, 10); maybeBonusFish(near); }
    }

    /** bananier récolté au clic droit (BananaPalmBlock.onUse). */
    public static void onBananaHarvest(ServerPlayerEntity pl) { addXp(pl, Job.AGRICULTEUR, 6); }

    /** harpon-foëne : poisson embroché à distance (FoeneItem.use). */
    public static void onFoeneCatch(ServerPlayerEntity pl) {
        addXp(pl, Job.PECHEUR, 12);
        maybeBonusFish(pl);
    }

    /** canne des abysses : {@code catches} prises de nuit (25 XP, dégressif). */
    public static void onAbyssCatch(ServerPlayerEntity pl, int catches) {
        if (catches <= 0) return;
        addXp(pl, Job.PECHEUR, 25 + 10 * Math.min(catches - 1, 2));
        maybeBonusFish(pl);
    }

    /** nasse relevée : 5 XP/prise, plafonné à 30 par relevé (pêche passive). */
    public static void onTrapCollect(ServerPlayerEntity pl, int catches) {
        if (catches <= 0) return;
        addXp(pl, Job.PECHEUR, Math.min(30, 5 * catches));
    }

    /** XP pêcheur directe (trophées, filetage) — passe par le canal central. */
    public static void addFisherXp(ServerPlayerEntity pl, int n) { addXp(pl, Job.PECHEUR, n); }

    /** prise bonus du pêcheur (bonus passif + chapeau de pêcheur). */
    private static void maybeBonusFish(ServerPlayerEntity pl) {
        if (pl.getRandom().nextFloat() >= bonusCatchChance(pl.getUuid()) + Fishing.hatBonus(pl)) return;
        ItemStack fish = new ItemStack(switch (pl.getRandom().nextInt(4)) {
            case 0 -> Items.SALMON; case 1 -> Items.PUFFERFISH;
            case 2 -> Items.TROPICAL_FISH; default -> Items.COD;
        });
        pl.giveItemStack(fish);
        pl.sendMessage(Text.literal("🎣 Prise bonus !").styled(s -> s.withColor(0x5AC8E6)), true);
    }

    // ═══════════════ OUTILS DE MÉTIER (foreuse, hache d'abattage, faux…) ══════
    // Ajout localisé : ni la courbe, ni les paliers, ni l'anti-abus ne changent.

    /** niveau requis par défaut pour débloquer l'outil signature d'un métier. */
    public static final int TOOL_LEVEL = 15;

    /** XP maximale accordée par UN coup d'outil de zone (empêche le « ×9 »). */
    private static final int AREA_XP_CAP = 24;

    /** les blocs SUPPLÉMENTAIRES d'un outil de zone ne valent qu'un quart. */
    private static final float AREA_XP_FACTOR = 0.25f;

    /**
     * Bloc cassé par un outil de ZONE (foreuse 3×3, hache d'abattage, faux).
     * Ces blocs passent par {@code World.breakBlock}, qui NE déclenche PAS
     * {@link PlayerBlockBreakEvents} : tout est donc rejoué ici — anti-abus
     * « bloc posé », valeur d'XP et bonus passif du métier.
     *
     * @return l'XP BRUTE du bloc, à sommer puis passer à {@link #addAreaXp}.
     */
    public static int onAreaBlockBroken(ServerPlayerEntity pl,
                                        net.minecraft.server.world.ServerWorld w,
                                        BlockPos pos, BlockState st,
                                        net.minecraft.block.entity.BlockEntity be,
                                        ItemStack tool) {
        if (pl.isCreative()) return 0;
        if (wasPlaced(w, pos)) return 0;                 // bloc posé par un joueur → rien
        int xp;
        if ((xp = oreXp(st)) > 0) {
            if (xp > 2 && pl.getRandom().nextFloat() < doubleOreChance(pl.getUuid()))
                Block.dropStacks(st, w, pos, be, pl, tool);
            return xp;
        }
        if (st.isIn(BlockTags.LOGS)) {
            if (pl.getRandom().nextFloat() < sawmillChance(pl.getUuid()))
                Block.dropStacks(st, w, pos, be, pl, tool);
            return 6;
        }
        if ((xp = cropXp(st)) > 0) {
            if (pl.getRandom().nextFloat() < doubleCropChance(pl.getUuid()))
                Block.dropStacks(st, w, pos, be, pl, tool);
            return xp;
        }
        return 0;
    }

    /** crédite l'XP d'un coup d'outil de zone : minorée (25 %) puis plafonnée. */
    public static void addAreaXp(ServerPlayerEntity pl, Job j, int rawSum) {
        if (rawSum <= 0) return;
        addXp(pl, j, Math.min(AREA_XP_CAP, Math.max(1, Math.round(rawSum * AREA_XP_FACTOR))));
    }

    /**
     * La faux REPLANTE : la pousse doit compter comme « posée par un joueur »,
     * sinon on ouvre une boucle d'XP infinie récolte → replante → récolte.
     */
    public static void markToolPlanted(net.minecraft.world.World w, BlockPos pos) {
        markPlaced(w, pos);
    }

    /**
     * Canne à trois hameçons : {@code catches} prises ramenées d'un seul
     * relevé. XP DÉGRESSIVE (15 puis +6, +6) au lieu de 15 × 3, et une seule
     * roulette de « prise bonus » par relevé — le triple hameçon fait gagner
     * du TEMPS, pas de l'XP.
     */
    public static void onTripleRodCatch(ServerPlayerEntity pl, int catches) {
        if (catches <= 0) return;
        addXp(pl, Job.PECHEUR, 15 + 6 * Math.min(catches - 1, 2));
        maybeBonusFish(pl);
    }

    // ═════════════════════════ init : événements + commande ═══════════════════

    public static void init() {
        PayloadTypeRegistry.playS2C().register(JobsDataPayload.ID, JobsDataPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(JobXpPayload.ID, JobXpPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(JobLevelUpPayload.ID, JobLevelUpPayload.CODEC);

        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> save());
        Perf.tick("jobs", srv -> {
            if (dirty && srv.getTicks() % 1200 == 0) { dirty = false; save(); }
            if (srv.getTicks() % 20 == 0) tickFishing(srv);
        });

        // ── anti-abus : marquage des blocs POSÉS par les joueurs ──
        UseBlockCallback.EVENT.register((player, world, hand, hit) -> {
            if (!world.isClient && player.getStackInHand(hand).getItem() instanceof BlockItem) {
                markPlaced(world, hit.getBlockPos().offset(hit.getSide()));
                markPlaced(world, hit.getBlockPos()); // blocs remplaçables (herbe, eau…)
            }
            return ActionResult.PASS;
        });

        // ── mineur + bûcheron + agriculteur : casse de bloc ──
        PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, be) -> {
            if (!(player instanceof ServerPlayerEntity pl) || pl.isCreative()) return;
            if (wasPlaced(world, pos)) return;                      // bloc posé → rien
            var sw = (net.minecraft.server.world.ServerWorld) world;
            int xp;
            if ((xp = oreXp(state)) > 0) {
                addXp(pl, Job.MINEUR, xp);
                if (xp > 2 && pl.getRandom().nextFloat() < doubleOreChance(pl.getUuid())) {
                    Block.dropStacks(state, sw, pos, be, pl, pl.getMainHandStack());
                    pl.sendMessage(Text.literal("⛏ Minerai doublé !")
                            .styled(s -> s.withColor(0x9AB8D0)), true);
                }
            } else if (state.isIn(BlockTags.LOGS)) {
                addXp(pl, Job.BUCHERON, 6);
                if (pl.getRandom().nextFloat() < sawmillChance(pl.getUuid())) {
                    Block.dropStacks(state, sw, pos, be, pl, pl.getMainHandStack());
                    pl.sendMessage(Text.literal("🪓 Sciage ! Bois doublé")
                            .styled(s -> s.withColor(0x7CB35A)), true);
                }
            } else if ((xp = cropXp(state)) > 0) {
                addXp(pl, Job.AGRICULTEUR, xp);
                if (pl.getRandom().nextFloat() < doubleCropChance(pl.getUuid())) {
                    Block.dropStacks(state, sw, pos, be, pl, pl.getMainHandStack());
                    pl.sendMessage(Text.literal("🌾 Double récolte !")
                            .styled(s -> s.withColor(0xE6C85A)), true);
                }
            }
        });

        // ── chasseur : kill direct (mêlée, arc, harpon…) ──
        ServerEntityCombatEvents.AFTER_KILLED_OTHER_ENTITY.register((world, killer, killed) -> {
            if (!(killer instanceof ServerPlayerEntity pl)) return;
            int xp = huntXp(killed);
            if (xp <= 0) return;
            if (nearSpawner(world, killed.getBlockPos())) return;   // ferme à spawner → rien
            addXp(pl, Job.CHASSEUR, xp);
            if (pl.getRandom().nextFloat() < bountyChance(pl.getUuid())) {
                int prime = 10 + level(pl.getUuid(), Job.CHASSEUR) / 2;
                Gold.add(pl.getUuid(), prime);
                pl.sendMessage(Text.literal("🗡 Prime de chasse : +" + prime + " Or")
                        .styled(s -> s.withColor(0xC96A4A)), true);
            }
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, reg, env) -> {
            com.mojang.brigadier.Command<net.minecraft.server.command.ServerCommandSource> run = ctx -> {
                ServerPlayerEntity pl = ctx.getSource().getPlayer();
                if (pl != null) sendData(pl, true);
                return Command.SINGLE_SUCCESS;
            };
            dispatcher.register(literal("metiers").executes(run));
            dispatcher.register(literal("jobs").executes(run));
        });
    }

    /** pêche à la canne : delta du stat vanilla FISH_CAUGHT, 1×/s (pattern Achievements). */
    private static void tickFishing(MinecraftServer srv) {
        for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
            int now = pl.getStatHandler().getStat(Stats.CUSTOM.getOrCreateStat(Stats.FISH_CAUGHT));
            Integer prev = FISH_STAT.put(pl.getUuid(), now);
            if (prev != null && now > prev) {
                int d = Math.min(now - prev, 4);
                addXp(pl, Job.PECHEUR, 15 * d);
                for (int i = 0; i < d; i++) maybeBonusFish(pl);
                Fishing.onVanillaCatch(pl, d);   // appâts + trophées de la canne vanilla
            }
        }
    }

    // ── set borné des blocs posés ──
    private static long key(net.minecraft.world.World w, BlockPos pos) {
        return pos.asLong() ^ ((long) w.getRegistryKey().getValue().hashCode() << 40);
    }

    private static synchronized void markPlaced(net.minecraft.world.World w, BlockPos pos) {
        Long k = key(w, pos);
        PLACED.remove(k);           // ré-insertion = rafraîchit l'ordre FIFO
        PLACED.add(k);
        if (PLACED.size() > PLACED_CAP) {
            Iterator<Long> it = PLACED.iterator();
            it.next(); it.remove();
        }
    }

    private static synchronized boolean wasPlaced(net.minecraft.world.World w, BlockPos pos) {
        return PLACED.remove(key(w, pos));
    }

    /** spawner dans un rayon de 4 blocs ? (anti « ferme à mobs » simple). */
    private static boolean nearSpawner(net.minecraft.world.World w, BlockPos p) {
        BlockPos.Mutable m = new BlockPos.Mutable();
        for (int dx = -4; dx <= 4; dx++)
            for (int dy = -4; dy <= 4; dy++)
                for (int dz = -4; dz <= 4; dz++)
                    if (w.getBlockState(m.set(p.getX() + dx, p.getY() + dy, p.getZ() + dz))
                            .isOf(Blocks.SPAWNER)) return true;
        return false;
    }

    // ── écran /metiers ──
    public static void sendData(ServerPlayerEntity pl, boolean open) {
        long[] a = XP.getOrDefault(pl.getUuid(), new long[JOB_COUNT]);
        int[] lv = new int[JOB_COUNT];
        long[] in = new long[JOB_COUNT], need = new long[JOB_COUNT], tot = new long[JOB_COUNT];
        for (int i = 0; i < JOB_COUNT; i++) {
            lv[i] = levelFromTotal(a[i]);
            in[i] = a[i] - CUM[lv[i]];
            need[i] = xpNeed(lv[i]);
            tot[i] = a[i];
        }
        ServerPlayNetworking.send(pl, new JobsDataPayload(lv, in, need, tot, open));
    }

    // ── persistance JSON dossier monde (pattern CoinZ) ──
    private static Path file() {
        return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_jobs.json");
    }

    private static void save() {
        if (server == null) return;
        JsonObject root = new JsonObject();
        for (var e : XP.entrySet()) {
            JsonObject o = new JsonObject();
            long[] a = e.getValue();
            for (int i = 0; i < JOB_COUNT; i++)
                if (a[i] > 0) o.addProperty(Job.values()[i].name(), a[i]);
            if (!o.isEmpty()) root.add(e.getKey().toString(), o);
        }
        try {
            SafeIO.writeString(file(), root.toString());
        } catch (Exception e) {
            Harbor.LOGGER.error("Sauvegarde Métiers impossible", e);
        }
    }

    private static void load() {
        XP.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(
                    Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            for (var e : root.entrySet()) {
                long[] a = new long[JOB_COUNT];
                JsonObject o = e.getValue().getAsJsonObject();
                for (Job j : Job.values())
                    if (o.has(j.name())) a[j.ordinal()] = o.get(j.name()).getAsLong();
                XP.put(UUID.fromString(e.getKey()), a);
            }
            Harbor.LOGGER.info("Harbor — Métiers : {} joueur(s) chargé(s).", XP.size());
        } catch (Exception e) {
            Harbor.LOGGER.error("Chargement Métiers impossible", e);
        }
    }
}
