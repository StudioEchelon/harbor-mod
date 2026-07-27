package gg.echelon.harbor.game;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.block.FishingNetBlockEntity;
import gg.echelon.harbor.entity.DriftEntity;
import gg.echelon.harbor.network.OceanEventPayload;
import gg.echelon.harbor.network.SeaEventPayload;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.ClickEvent;
import net.minecraft.text.HoverEvent;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Formatting;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.Heightmap;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;

/**
 * ÉVÉNEMENTS OCÉAN automatiques : toutes les 8-15 min par joueur actif en mer,
 * UN des 4 événements (tirage pondéré), durée 60-90 s, HUD bannière côté client
 * via {@link OceanEventPayload}.
 *  0 — PLUIE DE DÉBRIS : 12-20 caisses/barils ({@link DriftEntity}) autour du
 *      joueur, loot boosté (bonus lâché à chaque débris ramassé pendant l'event).
 *  1 — FRÉNÉSIE : banc de poissons + les filets ({@link FishingNetBlockEntity})
 *      pêchent instantanément en double pendant l'event.
 *  2 — VAGUE SCÉLÉRATE : 10 s d'alerte puis mur d'eau (visuel réutilise
 *      {@link SeaEventPayload} type 0) : poussée, items qui glissent, dégâts
 *      légers si pas accroupi (sneak = accroché).
 *  3 — MARCHAND FANTÔME : silhouette spectrale qui approche, clic droit =
 *      3 offres cliquables dans le chat (/fantome offre n), repart à la fin.
 * Test : /ocean debris|frenesie|vague|marchand (niveau 2).
 */
public final class OceanEvents {

    // ── constantes ────────────────────────────────────────────────────
    public static final int DEBRIS = 0, FRENZY = 1, WAVE = 2, MERCHANT = 3;

    private static final int COOLDOWN_MIN = 20 * 60 * 8;    // 8 min
    private static final int COOLDOWN_SPAN = 20 * 60 * 7;   // + 0-7 min → 8-15

    // ── rythme spécifique aux mondes-radeau (harbor:raft/<uuid>) ──────
    // Un joueur actif sur son radeau voit un événement notable toutes les
    // ~5-8 min (cooldown 4-6,5 min + durée d'event), contre 8-15 min sur
    // l'océan partagé — ET la planification n'exige plus d'être À l'eau :
    // dans un monde-radeau, tout est mer.
    /** événements « instantanés » du métronome raft — pas d'Active, délégués à SeaEvents. */
    private static final int SHARK_VISIT = 4, MAELSTROM = 5;
    /** grâce onboarding : 30 min douces (même pattern que le croquage requin). */
    private static final long GRACE_PLAY_TICKS = 30L * 60 * 20;
    /** au-delà de 2 h de jeu, la mer se réveille vraiment. */
    private static final long VETERAN_PLAY_TICKS = 2L * 60 * 60 * 20;
    private static final int DURATION_MIN = 20 * 60;        // 60 s
    private static final int DURATION_SPAN = 20 * 30;       // + 0-30 s → 60-90
    private static final int WAVE_ALERT = 200;               // 10 s d'alerte
    private static final int WAVE_FRONT_LIFE = 220;          // course d'un front (~11 s)
    private static final double WAVE_SPEED = 0.42;           // blocs/tick (aligné SeaEvents)
    private static final String MERCHANT_TAG = "harbor_ghost_merchant";
    private static final String MERCHANT_NAME = "Marchand Fantôme";

    /** offre du marchand : coût → récompense. */
    private record Offer(Item cost, int costN, Item reward, int rewardN) {}

    private static List<Offer> offerPool() {
        return List.of(
                new Offer(Items.OAK_PLANKS, 12, Items.EMERALD, 1),
                new Offer(Items.KELP, 20, Items.GUNPOWDER, 6),
                new Offer(Items.COD, 10, Items.EMERALD, 2),
                new Offer(Items.EMERALD, 2, HarborBlocks.RUM_BOTTLE, 1),
                new Offer(Items.EMERALD, 4, HarborBlocks.TREASURE_MAP, 1),
                new Offer(Items.EMERALD, 1, Items.OAK_PLANKS, 12),
                new Offer(Items.IRON_NUGGET, 16, Items.IRON_INGOT, 2));
    }

    /** front de vague en course (la vague scélérate en lance 1-2 par event). */
    private static final class Front {
        double x, z, dirX, dirZ;
        int age;
        final Set<UUID> swept = new HashSet<>();
    }

    /** un événement actif, rattaché à UN joueur. */
    private static final class Active {
        UUID player;
        ServerWorld world;
        int eventId;
        int age, duration;
        // débris : entités suivies → bonus de loot quand elles disparaissent (ramassées)
        final Map<UUID, Vec3d> drifts = new HashMap<>();
        // vague
        final List<Front> fronts = new ArrayList<>();
        int lastFrontAt = -100000;
        // marchand
        UUID merchant;
        List<Offer> offers = List.of();
    }

    private static final List<Active> ACTIVE = new ArrayList<>();
    private static final Map<UUID, Integer> NEXT = new HashMap<>();   // ticks avant le prochain event

    private OceanEvents() {}

    // ── init ──────────────────────────────────────────────────────────
    public static void init() {
        ServerTickEvents.END_SERVER_TICK.register(srv -> Perf.time("ocean/events", () -> tick(srv)));

        // clic droit sur le marchand → offres dans le chat
        UseEntityCallback.EVENT.register((player, world, hand, entity, hit) -> {
            if (hand != Hand.MAIN_HAND) return ActionResult.PASS;
            if (!(entity instanceof ArmorStandEntity)) return ActionResult.PASS;
            boolean isMerchant = entity.getCommandTags().contains(MERCHANT_TAG)
                    || (entity.hasCustomName()
                        && entity.getCustomName().getString().contains(MERCHANT_NAME));
            if (!isMerchant) return ActionResult.PASS;
            if (!world.isClient() && player instanceof ServerPlayerEntity spl) {
                Active a = byMerchant(entity.getUuid());
                if (a != null) sendOffers(spl, a);
            }
            return ActionResult.SUCCESS;   // pas d'échange d'équipement armor stand
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> {
            // test admin : /ocean <event>
            dispatcher.register(literal("ocean")
                    .requires(gg.echelon.harbor.game.perms.Perms.req(gg.echelon.harbor.game.perms.PermNodes.OCEANEVENT))
                    .then(literal("debris").executes(ctx -> force(ctx.getSource().getPlayer(), DEBRIS)))
                    .then(literal("frenesie").executes(ctx -> force(ctx.getSource().getPlayer(), FRENZY)))
                    .then(literal("vague").executes(ctx -> force(ctx.getSource().getPlayer(), WAVE)))
                    .then(literal("marchand").executes(ctx -> force(ctx.getSource().getPlayer(), MERCHANT))));
            // clic sur une offre du marchand
            dispatcher.register(literal("fantome")
                    .then(literal("offre")
                            .then(argument("n", IntegerArgumentType.integer(1, 3))
                                    .executes(ctx -> trade(ctx.getSource().getPlayer(),
                                            IntegerArgumentType.getInteger(ctx, "n"))))));
        });
    }

    private static int force(ServerPlayerEntity pl, int eventId) {
        if (pl == null) return 0;
        Active cur = byPlayer(pl.getUuid());
        if (cur != null) end(cur, pl.getServer());
        start(pl, eventId);
        return 1;
    }

    // ── boucle ────────────────────────────────────────────────────────
    private static void tick(MinecraftServer srv) {
        ServerWorld clock = srv.getOverworld();

        // planification par joueur (toutes les secondes)
        if (clock.getTime() % 20 == 0) {
            for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
                if (pl.isSpectator() || !pl.isAlive()) continue;
                if (byPlayer(pl.getUuid()) != null) continue;
                boolean raft = inRaftWorld(pl);
                if (!raft && !onOcean(pl)) continue;   // monde-radeau : tout est mer
                // les nuits noires/d'encre rapprochent les événements en mer
                int step = Math.round(20 * Nights.dangerMul(pl.getServerWorld()));
                int left = NEXT.computeIfAbsent(pl.getUuid(),
                        u -> nextCooldown(pl, clock)) - step;
                if (left <= 0) {
                    NEXT.put(pl.getUuid(), nextCooldown(pl, clock));
                    int id = raft ? pickRaft(pl, clock) : pickWeighted(clock);
                    if (id == SHARK_VISIT) SeaEvents.sharkVisit(pl);
                    else if (id == MAELSTROM) SeaEvents.raftMaelstrom(pl);
                    else start(pl, id);
                } else {
                    NEXT.put(pl.getUuid(), left);
                }
            }
            // ménage des déconnectés (toutes les 5 min)
            if (clock.getTime() % 6000 == 0) {
                NEXT.keySet().removeIf(u -> srv.getPlayerManager().getPlayer(u) == null);
            }
        }

        for (Iterator<Active> it = ACTIVE.iterator(); it.hasNext(); ) {
            Active a = it.next();
            ServerPlayerEntity pl = srv.getPlayerManager().getPlayer(a.player);
            if (pl == null || !pl.isAlive() || pl.getServerWorld() != a.world) {
                cleanup(a);                             // parti / mort / changé de monde
                it.remove();
                continue;
            }
            a.age++;
            switch (a.eventId) {
                case DEBRIS -> tickDebris(a);
                case FRENZY -> tickFrenzy(a, pl);
                case WAVE -> tickWave(srv, a, pl);
                case MERCHANT -> tickMerchant(a, pl);
                default -> { }
            }
            if (a.age % 20 == 0) sendHud(pl, a, phaseOf(a));
            if (a.age >= a.duration) {
                end(a, srv);
                it.remove();
            }
        }
    }

    /** en mer = surface d'eau sous le joueur (même critère que la boucle débris). */
    private static boolean onOcean(ServerPlayerEntity pl) {
        ServerWorld w = pl.getServerWorld();
        BlockPos p = pl.getBlockPos();
        int top = w.getTopY(Heightmap.Type.MOTION_BLOCKING, p.getX(), p.getZ());
        return w.getFluidState(new BlockPos(p.getX(), top - 1, p.getZ())).isIn(FluidTags.WATER);
    }

    private static int pickWeighted(ServerWorld w) {
        int r = w.random.nextInt(100);
        if (r < 30) return DEBRIS;       // 30 %
        if (r < 60) return FRENZY;       // 30 %
        if (r < 85) return WAVE;         // 25 %
        return MERCHANT;                 // 15 %
    }

    // ── métronome raft ────────────────────────────────────────────────
    /** monde-radeau privé {@code harbor:raft/<uuid>} : rythme accéléré, tout est mer. */
    private static boolean inRaftWorld(ServerPlayerEntity pl) {
        var id = pl.getServerWorld().getRegistryKey().getValue();
        return id.getNamespace().equals("harbor") && id.getPath().startsWith("raft/");
    }

    private static long playTicks(ServerPlayerEntity pl) {
        return pl.getStatHandler().getStat(net.minecraft.stat.Stats.CUSTOM
                .getOrCreateStat(net.minecraft.stat.Stats.PLAY_TIME));
    }

    /**
     * Cooldown avant le prochain événement. Océan partagé : 8-15 min (inchangé).
     * Monde-radeau : 4-6,5 min avec jitter — 6-10 min pendant la grâce (30 min),
     * 4,5-7,5 min ensuite, 4-6,5 min après 2 h de jeu. Les nuits dangereuses
     * accélèrent encore via {@link Nights#dangerMul} (le pas de décompte).
     */
    private static int nextCooldown(ServerPlayerEntity pl, ServerWorld clock) {
        if (!inRaftWorld(pl)) return COOLDOWN_MIN + clock.random.nextInt(COOLDOWN_SPAN + 1);
        long play = playTicks(pl);
        if (play < GRACE_PLAY_TICKS)   return 20 * 360 + clock.random.nextInt(20 * 240 + 1); // 6-10 min
        if (play < VETERAN_PLAY_TICKS) return 20 * 270 + clock.random.nextInt(20 * 180 + 1); // 4,5-7,5 min
        return 20 * 240 + clock.random.nextInt(20 * 150 + 1);                                // 4-6,5 min
    }

    /**
     * Tirage raft : les événements généreux (débris, frénésie) dominent, les
     * dangereux (vague, maelström) restent rares mais mémorables, et le danger
     * monte avec l'ancienneté. La grâce (30 min) ne sert QUE du généreux.
     */
    private static int pickRaft(ServerPlayerEntity pl, ServerWorld w) {
        long play = playTicks(pl);
        int r = w.random.nextInt(100);
        if (play < GRACE_PLAY_TICKS) {          // douceur : rien de dangereux
            if (r < 45) return DEBRIS;          // 45 %
            if (r < 90) return FRENZY;          // 45 %
            return MERCHANT;                    // 10 %
        }
        if (play < VETERAN_PLAY_TICKS) {        // pool complet, danger contenu
            if (r < 30) return DEBRIS;          // 30 %
            if (r < 58) return FRENZY;          // 28 %
            if (r < 76) return SHARK_VISIT;     // 18 %
            if (r < 88) return MERCHANT;        // 12 %
            if (r < 98) return WAVE;            // 10 %
            return MAELSTROM;                   //  2 %
        }
        if (r < 26) return DEBRIS;              // vétéran : la mer se réveille
        if (r < 50) return FRENZY;              // 24 %
        if (r < 70) return SHARK_VISIT;         // 20 %
        if (r < 80) return MERCHANT;            // 10 %
        if (r < 94) return WAVE;                // 14 %
        return MAELSTROM;                       //  6 %
    }

    private static Active byPlayer(UUID player) {
        for (Active a : ACTIVE) if (a.player.equals(player)) return a;
        return null;
    }

    private static Active byMerchant(UUID stand) {
        for (Active a : ACTIVE) if (a.eventId == MERCHANT && stand.equals(a.merchant)) return a;
        return null;
    }

    private static byte phaseOf(Active a) {
        return (byte) (a.eventId == WAVE && a.age < WAVE_ALERT ? 0 : 1);
    }

    private static void sendHud(ServerPlayerEntity pl, Active a, byte phase) {
        int secondsLeft = phase == 2 ? 0 : Math.max(0, (a.duration - a.age) / 20);
        ServerPlayNetworking.send(pl, new OceanEventPayload(
                (byte) a.eventId, phase, secondsLeft, a.duration / 20));
    }

    // ── démarrage ─────────────────────────────────────────────────────
    private static void start(ServerPlayerEntity pl, int eventId) {
        ServerWorld world = pl.getServerWorld();
        Active a = new Active();
        a.player = pl.getUuid();
        a.world = world;
        a.eventId = eventId;
        a.duration = DURATION_MIN + world.random.nextInt(DURATION_SPAN + 1);
        ACTIVE.add(a);

        switch (eventId) {
            case DEBRIS -> {
                startDebris(a, pl);
                pl.sendMessage(Text.literal("§6🌊 PLUIE DE DÉBRIS §f— des caisses dérivent tout autour !"), false);
                world.playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_FISHING_BOBBER_SPLASH,
                        SoundCategory.AMBIENT, 1.2f, 0.8f);
            }
            case FRENZY -> {
                startFrenzy(a, pl);
                pl.sendMessage(Text.literal("§b🐟 FRÉNÉSIE §f— les poissons mordent à pleines dents !"), false);
                world.playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_EXPERIENCE_ORB_PICKUP,
                        SoundCategory.AMBIENT, 1f, 1.4f);
            }
            case WAVE -> {
                pl.sendMessage(Text.literal("§c🌊 VAGUE SCÉLÉRATE §f— accroupis-toi pour t'accrocher !"), false);
                world.playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_ELDER_GUARDIAN_CURSE,
                        SoundCategory.AMBIENT, 1f, 1.4f);
            }
            case MERCHANT -> {
                startMerchant(a, pl);
                pl.sendMessage(Text.literal("§d👻 MARCHAND FANTÔME §f— un vaisseau spectral approche…"), false);
                world.playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_VEX_AMBIENT,
                        SoundCategory.AMBIENT, 1f, 0.6f);
            }
            default -> { }
        }
        sendHud(pl, a, phaseOf(a));
    }

    private static void end(Active a, MinecraftServer srv) {
        cleanup(a);
        ServerPlayerEntity pl = srv.getPlayerManager().getPlayer(a.player);
        if (pl != null) {
            sendHud(pl, a, (byte) 2);
            String msg = switch (a.eventId) {
                case DEBRIS -> "§6🌊 §7La mer se calme, les débris s'éloignent.";
                case FRENZY -> "§b🐟 §7Le banc de poissons replonge dans les abysses.";
                case WAVE -> "§c🌊 §7La houle retombe enfin.";
                case MERCHANT -> "§d👻 §7Le marchand fantôme se dissout dans la brume…";
                default -> null;
            };
            if (msg != null) pl.sendMessage(Text.literal(msg), false);
        }
    }

    /** retire ce que l'événement a posé dans le monde (le marchand, surtout). */
    private static void cleanup(Active a) {
        if (a.eventId == MERCHANT && a.merchant != null) {
            Entity stand = a.world.getEntity(a.merchant);
            if (stand != null) {
                a.world.spawnParticles(ParticleTypes.SOUL, stand.getX(), stand.getY() + 1.2, stand.getZ(),
                        24, 0.4, 0.8, 0.4, 0.02);
                a.world.playSound(null, stand.getBlockPos(), SoundEvents.ENTITY_VEX_CHARGE,
                        SoundCategory.AMBIENT, 0.9f, 0.5f);
                stand.discard();
            }
        }
        a.drifts.clear();
        a.fronts.clear();
    }

    // ── 0 · PLUIE DE DÉBRIS ───────────────────────────────────────────
    private static void startDebris(Active a, ServerPlayerEntity pl) {
        ServerWorld w = a.world;
        int want = 12 + w.random.nextInt(9);   // 12-20
        for (int tries = 0; tries < want * 4 && a.drifts.size() < want; tries++) {
            double ang = w.random.nextDouble() * Math.PI * 2;
            double dist = 30 + w.random.nextDouble() * 30;   // 30-60 blocs
            double x = pl.getX() + Math.cos(ang) * dist;
            double z = pl.getZ() + Math.sin(ang) * dist;
            // BORDURE : 30-60 blocs dépasse la zone accessible d'un monde-radeau
            // (±25 au départ, cf. Rafts.applyBorder) — on rabat à l'intérieur.
            // No-op sur l'océan partagé, qui n'a pas de bordure serrée.
            Vec3d in = DriftEntity.clampToReach(w, pl.getX(), pl.getZ(), x, z, 10);
            if (in == null) continue;
            x = in.x; z = in.z;
            if (!w.isChunkLoaded(((int) x) >> 4, ((int) z) >> 4)) continue;
            int top = w.getTopY(Heightmap.Type.MOTION_BLOCKING, (int) x, (int) z);
            if (!w.getFluidState(new BlockPos((int) x, top - 1, (int) z)).isIn(FluidTags.WATER)) continue;
            DriftEntity drift = gg.echelon.harbor.Harbor.DRIFT.create(w);
            if (drift == null) continue;
            float roll = w.random.nextFloat();
            // pluie généreuse : SURTOUT DES BARILS. La variante 0 (caisse =
            // cube de planches) est retirée du tirage — son index reste valide,
            // aucune renumérotation. 1 baril 62 | 3 bûche 22 | 2 algues 10 | 8 glacière 6
            drift.setVariant(roll < 0.62f ? 1 : roll < 0.84f ? 3 : roll < 0.94f ? 2 : 8);
            drift.refreshPositionAndAngles(x, top - 0.3, z, w.random.nextFloat() * 360f, 0);
            w.spawnEntity(drift);
            w.spawnParticles(ParticleTypes.SPLASH, x, top + 0.4, z, 12, 0.5, 0.3, 0.5, 0.1);
            a.drifts.put(drift.getUuid(), drift.getPos());
        }
    }

    private static void tickDebris(Active a) {
        if (a.age % 10 != 0) return;
        for (Iterator<Map.Entry<UUID, Vec3d>> it = a.drifts.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, Vec3d> en = it.next();
            Entity e = a.world.getEntity(en.getKey());
            if (e != null && e.isAlive()) {
                en.setValue(e.getPos());
                continue;
            }
            // disparu pendant l'event = ramassé → LOOT BOOSTÉ : bonus lâché sur place
            Vec3d p = en.getValue();
            it.remove();
            if (!a.world.isChunkLoaded(((int) p.x) >> 4, ((int) p.z) >> 4)) continue;
            float r = a.world.random.nextFloat();
            ItemStack bonus = r < 0.20f ? new ItemStack(Items.EMERALD, 1 + a.world.random.nextInt(2))
                    : r < 0.50f ? new ItemStack(Items.IRON_INGOT, 2 + a.world.random.nextInt(3))
                    : r < 0.80f ? new ItemStack(Items.OAK_PLANKS, 5 + a.world.random.nextInt(5))
                    : new ItemStack(Items.GUNPOWDER, 3 + a.world.random.nextInt(3));
            a.world.spawnEntity(new ItemEntity(a.world, p.x, p.y + 0.4, p.z, bonus));
            a.world.spawnParticles(ParticleTypes.HAPPY_VILLAGER, p.x, p.y + 0.6, p.z, 6, 0.3, 0.3, 0.3, 0.02);
        }
    }

    // ── 1 · FRÉNÉSIE ──────────────────────────────────────────────────
    private static void startFrenzy(Active a, ServerPlayerEntity pl) {
        ServerWorld w = a.world;
        // banc visible : 15 poissons autour du joueur
        for (int i = 0; i < 15; i++) {
            double ang = w.random.nextDouble() * Math.PI * 2;
            double dist = 6 + w.random.nextDouble() * 12;
            double x = pl.getX() + Math.cos(ang) * dist;
            double z = pl.getZ() + Math.sin(ang) * dist;
            if (!w.isChunkLoaded(((int) x) >> 4, ((int) z) >> 4)) continue;
            int top = w.getTopY(Heightmap.Type.MOTION_BLOCKING, (int) x, (int) z);
            if (!w.getFluidState(new BlockPos((int) x, top - 2, (int) z)).isIn(FluidTags.WATER)) continue;
            var fish = (w.random.nextBoolean() ? EntityType.COD : EntityType.SALMON).create(w);
            if (fish == null) continue;
            fish.refreshPositionAndAngles(x, top - 1.5 - w.random.nextDouble() * 2,
                    z, w.random.nextFloat() * 360f, 0);
            w.spawnEntity(fish);
        }
    }

    private static void tickFrenzy(Active a, ServerPlayerEntity pl) {
        // pêche « instantanée » : les filets proches remontent une double prise
        // toutes les 2 s pendant l'event (au lieu d'1 simple / 60-90 s)
        if (a.age % 40 != 0) return;
        ServerWorld w = a.world;
        BlockPos c = pl.getBlockPos();
        for (BlockPos p : BlockPos.iterate(c.add(-16, -4, -16), c.add(16, 4, 16))) {
            if (!w.getBlockState(p).isOf(HarborBlocks.FISHING_NET)) continue;
            if (!(w.getBlockEntity(p) instanceof FishingNetBlockEntity net)
                    || net.catchCount() >= 4) continue;
            float r = w.random.nextFloat();
            ItemStack take = r < 0.40f ? new ItemStack(Items.COD, 2)          // doublé
                    : r < 0.70f ? new ItemStack(Items.SALMON, 2)
                    : r < 0.86f ? new ItemStack(Items.TROPICAL_FISH, 2)
                    : r < 0.96f ? new ItemStack(Items.PUFFERFISH, 2)
                    : new ItemStack(Items.EMERALD, 1);
            net.addCatch(take);
            net.sync();
            w.spawnParticles(ParticleTypes.SPLASH,
                    p.getX() + 0.5, p.getY() + 0.2, p.getZ() + 0.5, 12, 0.35, 0.1, 0.35, 0.1);
            w.playSound(null, p, SoundEvents.ENTITY_FISHING_BOBBER_SPLASH,
                    SoundCategory.BLOCKS, 0.7f, 1.3f);
        }
        // le banc frétille en surface
        w.spawnParticles(ParticleTypes.SPLASH, pl.getX(), Rafts.seaSurfaceY(w) - 0.6, pl.getZ(),
                10, 8, 0.3, 8, 0.05);
    }

    // ── 2 · VAGUE SCÉLÉRATE ───────────────────────────────────────────
    private static void tickWave(MinecraftServer srv, Active a, ServerPlayerEntity pl) {
        ServerWorld w = a.world;

        // phase d'alerte : 10 s pour s'accrocher
        if (a.age < WAVE_ALERT) {
            if (a.age % 40 == 0) {
                pl.sendMessage(Text.literal("§c🌊 VAGUE SCÉLÉRATE IMMINENTE — accroupis-toi !"), true);
                w.playSound(null, pl.getBlockPos(), SoundEvents.BLOCK_BELL_USE,
                        SoundCategory.AMBIENT, 1f, 0.6f);
            }
            return;
        }

        // lance un front à la fin de l'alerte, puis un autre toutes les 25 s si l'event dure
        if ((a.age == WAVE_ALERT || a.age - a.lastFrontAt >= 500)
                && a.age + WAVE_FRONT_LIFE <= a.duration) {
            a.lastFrontAt = a.age;
            Front f = new Front();
            double ang = w.random.nextDouble() * Math.PI * 2;
            f.dirX = Math.cos(ang); f.dirZ = Math.sin(ang);
            f.x = pl.getX() - f.dirX * 42;
            f.z = pl.getZ() - f.dirZ * 42;
            a.fronts.add(f);
            // visuel client : réutilise le mur d'eau du shader océan (SeaEventPayload type 0)
            SeaEventPayload fx = new SeaEventPayload((byte) 0, f.x, f.z,
                    (float) f.dirX, (float) f.dirZ, WAVE_FRONT_LIFE);
            for (ServerPlayerEntity other : srv.getPlayerManager().getPlayerList()) {
                if (other.getServerWorld() == w) ServerPlayNetworking.send(other, fx);
            }
            w.playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_ELDER_GUARDIAN_CURSE,
                    SoundCategory.AMBIENT, 1.2f, 1.0f);
        }

        for (Iterator<Front> it = a.fronts.iterator(); it.hasNext(); ) {
            Front f = it.next();
            f.age++;
            if (f.age >= WAVE_FRONT_LIFE) { it.remove(); continue; }
            double fx = f.x + f.dirX * f.age * WAVE_SPEED;
            double fz = f.z + f.dirZ * f.age * WAVE_SPEED;

            if (f.age % 3 == 0) {   // embruns le long de la crête
                for (int i = -3; i <= 3; i++) {
                    double px = fx - f.dirZ * i * 4, pz = fz + f.dirX * i * 4;
                    if (!w.isChunkLoaded(((int) px) >> 4, ((int) pz) >> 4)) continue;
                    int y = w.getTopY(Heightmap.Type.MOTION_BLOCKING, (int) px, (int) pz);
                    w.spawnParticles(ParticleTypes.SPLASH, px, y + 0.6, pz, 6, 1.6, 0.7, 1.6, 0.1);
                }
            }

            // joueurs sur l'eau : balayés — sauf accroupis (accrochés)
            for (ServerPlayerEntity other : srv.getPlayerManager().getPlayerList()) {
                if (other.getServerWorld() != w || f.swept.contains(other.getUuid())) continue;
                if (other.squaredDistanceTo(fx, other.getY(), fz) > 96 * 96) continue;
                boolean onWater = other.isTouchingWater()
                        || (other.hasVehicle() && other.getVehicle().isTouchingWater())
                        || onOcean(other);   // debout sur son raft
                if (!onWater) continue;
                double d = (other.getX() - fx) * f.dirX + (other.getZ() - fz) * f.dirZ;
                if (Math.abs(d) >= 2.6) continue;
                f.swept.add(other.getUuid());
                Entity ride = other.hasVehicle() ? other.getVehicle() : other;
                if (other.isSneaking()) {
                    ride.addVelocity(f.dirX * 0.45, 0.25, f.dirZ * 0.45);
                    ride.velocityModified = true;
                    other.sendMessage(Text.literal("§b🌊 Accroché ! La vague passe sur toi."), true);
                } else {
                    ride.addVelocity(f.dirX * 1.7, 0.95, f.dirZ * 1.7);
                    ride.velocityModified = true;
                    other.damage(other.getDamageSources().generic(), 2f);
                    other.sendMessage(Text.literal("§c🌊 Balayé par la vague !"), true);
                }
                w.playSound(null, other.getBlockPos(), SoundEvents.ENTITY_PLAYER_SPLASH,
                        SoundCategory.AMBIENT, 1f, 0.8f);
            }

            // items non fixés : ils glissent avec la crête
            Box zone = new Box(fx - 40, Rafts.seaSurfaceY(w) - 5, fz - 40,
                    fx + 40, Rafts.seaSurfaceY(w) + 7, fz + 40);
            for (ItemEntity ie : w.getEntitiesByClass(ItemEntity.class, zone, e2 -> true)) {
                double d = (ie.getX() - fx) * f.dirX + (ie.getZ() - fz) * f.dirZ;
                if (Math.abs(d) < 2.8) {
                    ie.addVelocity(f.dirX * 0.9, 0.35, f.dirZ * 0.9);
                    ie.velocityModified = true;
                }
            }
        }
    }

    // ── 3 · MARCHAND FANTÔME ──────────────────────────────────────────
    private static void startMerchant(Active a, ServerPlayerEntity pl) {
        ServerWorld w = a.world;
        double ang = w.random.nextDouble() * Math.PI * 2;
        double x = pl.getX() + Math.cos(ang) * 40;
        double z = pl.getZ() + Math.sin(ang) * 40;
        // BORDURE : 40 blocs dépasse la zone accessible d'un monde-radeau
        // (±25 au départ) — on rabat dedans, no-op sur l'océan partagé.
        Vec3d in = DriftEntity.clampToReach(w, pl.getX(), pl.getZ(), x, z, 12);
        if (in == null) return;
        x = in.x; z = in.z;
        if (!w.isChunkLoaded(((int) x) >> 4, ((int) z) >> 4)) return;
        int top = w.getTopY(Heightmap.Type.MOTION_BLOCKING, (int) x, (int) z);
        ArmorStandEntity stand = EntityType.ARMOR_STAND.create(w);
        if (stand == null) return;
        stand.refreshPositionAndAngles(x, top - 0.9, z, 0, 0);
        stand.setCustomName(Text.literal("§d👻 " + MERCHANT_NAME));
        stand.setCustomNameVisible(true);
        stand.setInvulnerable(true);
        stand.setNoGravity(true);
        stand.setGlowing(true);
        stand.addCommandTag(MERCHANT_TAG);
        w.spawnEntity(stand);
        a.merchant = stand.getUuid();

        // 3 offres tirées du pool
        List<Offer> pool = new ArrayList<>(offerPool());
        List<Offer> picked = new ArrayList<>(3);
        for (int i = 0; i < 3 && !pool.isEmpty(); i++) {
            picked.add(pool.remove(w.random.nextInt(pool.size())));
        }
        a.offers = List.copyOf(picked);
    }

    private static void tickMerchant(Active a, ServerPlayerEntity pl) {
        if (a.merchant == null) return;
        Entity e = a.world.getEntity(a.merchant);
        if (!(e instanceof ArmorStandEntity stand)) return;
        ServerWorld w = a.world;

        boolean leaving = a.age >= a.duration - 200;   // 10 dernières secondes : il repart
        double dx = pl.getX() - stand.getX(), dz = pl.getZ() - stand.getZ();
        double dist = Math.hypot(dx, dz);
        double mx = 0, mz = 0;
        if (leaving) {
            if (dist > 0.5) { mx = -dx / dist * 0.30; mz = -dz / dist * 0.30; }
        } else if (dist > 8) {
            mx = dx / dist * 0.18; mz = dz / dist * 0.18;
        }
        double nx = stand.getX() + mx, nz = stand.getZ() + mz;
        if (!w.isChunkLoaded(((int) nx) >> 4, ((int) nz) >> 4)) {
            // chunk cible non chargé : on ne bouge pas ce tick ; s'il fuit, il se dissout
            if (leaving) stand.discard();
            return;
        }
        int top = w.getTopY(Heightmap.Type.MOTION_BLOCKING, (int) nx, (int) nz);
        float yaw = (float) (MathHelper.atan2(dz, dx) * 180 / Math.PI) - 90f;
        stand.refreshPositionAndAngles(nx, top - 0.9, nz, yaw, 0);

        if (a.age % 20 == 0) {
            w.spawnParticles(ParticleTypes.SOUL, stand.getX(), stand.getY() + 1.4, stand.getZ(),
                    3, 0.3, 0.5, 0.3, 0.01);
            w.spawnParticles(ParticleTypes.END_ROD, stand.getX(), stand.getY() + 0.4, stand.getZ(),
                    2, 0.5, 0.2, 0.5, 0.01);
        }
        // premier contact : petit rappel du clic droit quand il est arrivé
        if (a.age == 460 && !leaving) {
            pl.sendMessage(Text.literal("§d👻 §7Le marchand t'attend — §fclic droit§7 pour voir ses offres."), false);
        }
    }

    private static void sendOffers(ServerPlayerEntity pl, Active a) {
        pl.sendMessage(Text.literal("§d👻 Marchand Fantôme §7— il murmure ses offres :"), false);
        for (int i = 0; i < a.offers.size(); i++) {
            Offer o = a.offers.get(i);
            String cmd = "/fantome offre " + (i + 1);
            MutableText line = Text.literal("  §8• §f" + o.costN() + "× ")
                    .append(o.cost().getName().copy().formatted(Formatting.WHITE))
                    .append(Text.literal(" §7→ §a" + o.rewardN() + "× "))
                    .append(o.reward().getName().copy().formatted(Formatting.GREEN))
                    .append(Text.literal("  "))
                    .append(Text.literal("[ÉCHANGER]").styled(st -> st
                            .withColor(Formatting.LIGHT_PURPLE).withBold(true)
                            .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, cmd))
                            .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                                    Text.literal("Conclure cet échange")))));
            pl.sendMessage(line, false);
        }
    }

    private static int trade(ServerPlayerEntity pl, int n) {
        if (pl == null) return 0;
        // un marchand actif à portée ?
        Active a = null;
        for (Active cand : ACTIVE) {
            if (cand.eventId != MERCHANT || cand.merchant == null) continue;
            Entity stand = cand.world.getEntity(cand.merchant);
            if (stand != null && stand.getWorld() == pl.getServerWorld()
                    && stand.squaredDistanceTo(pl) < 14 * 14) { a = cand; break; }
        }
        if (a == null || n < 1 || n > a.offers.size()) {
            pl.sendMessage(Text.literal("§7Le marchand n'est plus là…"), false);
            return 0;
        }
        Offer o = a.offers.get(n - 1);
        if (count(pl, o.cost()) < o.costN()) {
            pl.sendMessage(Text.literal("§c👻 Il te manque §f" + o.costN() + "× ")
                    .append(o.cost().getName().copy().formatted(Formatting.WHITE))
                    .append(Text.literal("§c.")), false);
            return 0;
        }
        remove(pl, o.cost(), o.costN());
        ItemStack reward = new ItemStack(o.reward(), o.rewardN());
        if (!pl.giveItemStack(reward)) pl.dropItem(reward, false);
        pl.getServerWorld().playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_EXPERIENCE_ORB_PICKUP,
                SoundCategory.PLAYERS, 0.9f, 0.7f);
        pl.sendMessage(Text.literal("§d👻 Échange conclu : §a" + o.rewardN() + "× ")
                .append(o.reward().getName().copy().formatted(Formatting.GREEN)), false);
        return 1;
    }

    // ── inventaire ────────────────────────────────────────────────────
    private static int count(ServerPlayerEntity pl, Item item) {
        int n = 0;
        for (int i = 0; i < pl.getInventory().size(); i++) {
            ItemStack st = pl.getInventory().getStack(i);
            if (st.isOf(item)) n += st.getCount();
        }
        return n;
    }

    private static void remove(ServerPlayerEntity pl, Item item, int count) {
        for (int i = 0; i < pl.getInventory().size() && count > 0; i++) {
            ItemStack st = pl.getInventory().getStack(i);
            if (!st.isOf(item)) continue;
            int take = Math.min(count, st.getCount());
            st.decrement(take);
            count -= take;
        }
        pl.getInventory().markDirty();
    }
}
