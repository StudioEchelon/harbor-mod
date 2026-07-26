package gg.echelon.harbor.game;

import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.network.WorldEventPayload;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.Heightmap;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.literal;

/**
 * ÉVÉNEMENTS DE MONDE — PHASE 4. Sur la MER PARTAGÉE d'expédition (la dimension
 * {@code harbor:ocean}, cf. {@link Expedition}), un événement « à l'horizon »
 * se déclenche périodiquement quand des joueurs y naviguent :
 *
 * <ul>
 *   <li><b>FORT HANTÉ</b> — un capitaine maudit et son équipage de noyés
 *       défendent un butin (faction NAUFRAGEURS) ;</li>
 *   <li><b>NAVIRE FANTÔME</b> — vaisseau spectral et sa cargaison (CARTOGRAPHES) ;</li>
 *   <li><b>KRAKEN</b> — le boss des mers ({@link gg.echelon.harbor.entity.KrakenEntity})
 *       remonte (CHASSEURS DE PRIMES).</li>
 * </ul>
 *
 * <p>Tout est SIGNALÉ par un faisceau à l'horizon (particules serveur) + un HUD
 * boussole ({@link WorldEventPayload} → {@code WorldEventHud}) poussé à tous les
 * joueurs de la dim. Objectif : abattre les gardiens/boss avant la fin du
 * chrono ; la RÉCOMPENSE (le « vault » contesté) éclate alors en loot et
 * crédite CoinZ + réputation + clé de crate + XP battlepass à tous les
 * participants proches ({@link CoinZ}/{@link Reputation}/{@link Crates}/
 * {@link BattlePass}), avec un bonus de clan léger ({@link Clans}).</p>
 *
 * <p>SÉCURITÉ / PERF (règles dures Phase 4) :</p>
 * <ul>
 *   <li>UN SEUL événement actif à la fois (plafond dur) ;</li>
 *   <li>entités RÉUTILISÉES (aucun type ajouté), plafonnées ({@link #MAX_GUARDS}),
 *       {@code setPersistent}, tag de commande pour un nettoyage fiable ;</li>
 *   <li>AUCUN bloc posé (zéro litière dans le monde partagé) — 100 % entités +
 *       particules ;</li>
 *   <li>uniquement dans {@code harbor:ocean} et seulement s'il y a des joueurs ;</li>
 *   <li>si plus personne en mer → l'événement se nettoie et s'arrête.</li>
 * </ul>
 */
public final class WorldEvents {

    public static final int FORT = 0, GHOST = 1, KRAKEN = 2;

    // ── équilibrage / plafonds ─────────────────────────────────────────
    private static final int MAX_GUARDS = 10;               // plafond dur d'entités par event
    private static final long INTERVAL_MIN_MS = 12 * 60_000L;   // 12 min
    private static final long INTERVAL_SPAN_MS = 8 * 60_000L;   // + 0-8 → 12-20 min
    private static final int DURATION_TICKS = 20 * 60 * 5;  // 5 min pour boucler
    private static final int GRACE_TICKS = 20 * 5;          // avant de tester la complétion
    private static final int SPAWN_MIN_DIST = 55, SPAWN_MAX_DIST = 100;   // « à l'horizon »
    private static final double PARTICIPATE_RADIUS = 100.0; // rayon de participation/récompense

    private static final class Event {
        int type;
        double x, z;
        int surfaceY;
        int age;
        boolean armed;                         // gardiens posés (grâce écoulée)
        UUID vault;                            // marqueur armor stand (le « coffre » contesté)
        final Set<UUID> guards = new HashSet<>();
        final Set<UUID> participants = new HashSet<>();
    }

    private static Event active;
    private static long nextAtMs;
    private static MinecraftServer server;

    private WorldEvents() {}

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> {
            server = s;
            nextAtMs = System.currentTimeMillis() + INTERVAL_MIN_MS;   // pas d'event au boot
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> { if (active != null) cleanup(sea()); });

        ServerTickEvents.END_SERVER_TICK.register(srv -> Perf.time("world-events", () -> tick(srv)));

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(literal("worldevent")
                        .requires(gg.echelon.harbor.game.perms.Perms.req(
                                gg.echelon.harbor.game.perms.PermNodes.WORLDEVENT))
                        .then(literal("fort").executes(ctx -> force(ctx.getSource().getPlayer(), FORT)))
                        .then(literal("navire").executes(ctx -> force(ctx.getSource().getPlayer(), GHOST)))
                        .then(literal("kraken").executes(ctx -> force(ctx.getSource().getPlayer(), KRAKEN)))
                        .then(literal("stop").executes(ctx -> {
                            if (active != null) { end(sea(), false); }
                            return 1;
                        }))));
    }

    private static ServerWorld sea() {
        return server == null ? null : server.getWorld(Rafts.OCEAN);
    }

    private static int force(ServerPlayerEntity pl, int type) {
        if (pl == null) return 0;
        if (!Expedition.inExpeditionSea(pl.getServerWorld())) {
            pl.sendMessage(Text.translatable("harbor.worldevent.msg.not_sea").setStyle(Chat.style(0xE0645A)), false);
            return 0;
        }
        if (active != null) end(sea(), false);
        start(pl.getServerWorld(), type, pl.getX(), pl.getZ());
        return 1;
    }

    // ── boucle ──────────────────────────────────────────────────────────
    private static void tick(MinecraftServer srv) {
        ServerWorld world = sea();
        if (world == null) return;

        if (active == null) {
            if (System.currentTimeMillis() < nextAtMs) return;
            // un joueur en mer pour ancrer l'event (chunks chargés) ?
            List<ServerPlayerEntity> here = world.getPlayers();
            if (here.isEmpty()) { nextAtMs = System.currentTimeMillis() + 60_000L; return; }
            ServerPlayerEntity anchor = here.get(world.random.nextInt(here.size()));
            double ang = world.random.nextDouble() * Math.PI * 2;
            double dist = SPAWN_MIN_DIST + world.random.nextDouble() * (SPAWN_MAX_DIST - SPAWN_MIN_DIST);
            double x = anchor.getX() + Math.cos(ang) * dist;
            double z = anchor.getZ() + Math.sin(ang) * dist;
            start(world, pickType(world), x, z);
            nextAtMs = System.currentTimeMillis() + INTERVAL_MIN_MS
                    + (long) (world.random.nextDouble() * INTERVAL_SPAN_MS);
            return;
        }

        Event e = active;
        e.age++;

        // plus personne en mer → on arrête proprement (pas d'entités orphelines)
        if (world.getPlayers().isEmpty()) { end(world, false); return; }

        // recense les participants dans le rayon
        for (ServerPlayerEntity pl : world.getPlayers()) {
            if (pl.getPos().squaredDistanceTo(e.x, pl.getY(), e.z) <= PARTICIPATE_RADIUS * PARTICIPATE_RADIUS) {
                e.participants.add(pl.getUuid());
            }
        }

        boolean loaded = world.isChunkLoaded(((int) e.x) >> 4, ((int) e.z) >> 4);

        // faisceau à l'horizon (particules) + son périodique
        if (loaded && e.age % 8 == 0) beacon(world, e);
        if (e.age % 100 == 0) {
            world.playSound(null, BlockPos.ofFloored(e.x, e.surfaceY, e.z),
                    SoundEvents.BLOCK_BELL_RESONATE, SoundCategory.AMBIENT, 1.6f, 0.6f);
        }

        // HUD à tous les joueurs de la dim (1×/s)
        if (e.age % 20 == 0) broadcastHud(world, (byte) 1, e);

        // complétion : tous les gardiens abattus (après la grâce)
        if (e.armed && e.age > GRACE_TICKS) {
            e.guards.removeIf(id -> {
                Entity ent = world.getEntity(id);
                return ent == null || !ent.isAlive();
            });
            if (e.guards.isEmpty()) { complete(world, e); return; }
        }

        // chrono écoulé → échec (nettoyage, pas de récompense)
        if (e.age >= DURATION_TICKS) { end(world, false); }
    }

    private static int pickType(ServerWorld w) {
        int r = w.random.nextInt(100);
        if (r < 45) return FORT;      // 45 %
        if (r < 80) return GHOST;     // 35 %
        return KRAKEN;                // 20 %
    }

    // ── démarrage ─────────────────────────────────────────────────────
    private static void start(ServerWorld world, int type, double x, double z) {
        // force la génération plate du site + voisins (instantané, borné à 3×3)
        int cx = ((int) x) >> 4, cz = ((int) z) >> 4;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) world.getChunk(cx + dx, cz + dz);
        }
        int surf = world.getTopY(Heightmap.Type.MOTION_BLOCKING, (int) x, (int) z);

        Event e = new Event();
        e.type = type;
        e.x = x; e.z = z; e.surfaceY = surf;
        active = e;

        // le « vault » contesté : un marqueur spectral flottant (pas un bloc)
        ArmorStandEntity vault = EntityType.ARMOR_STAND.create(world);
        if (vault != null) {
            vault.refreshPositionAndAngles(x, surf - 0.4, z, 0, 0);
            vault.setCustomName(Text.translatable(nameKey(type)));
            vault.setCustomNameVisible(true);
            vault.setInvulnerable(true);
            vault.setNoGravity(true);
            vault.setGlowing(true);
            vault.addCommandTag("harbor_world_event");
            world.spawnEntity(vault);
            e.vault = vault.getUuid();
        }

        // gardiens (entités RÉUTILISÉES, plafonnées)
        switch (type) {
            case KRAKEN -> {
                var k = Harbor.KRAKEN.create(world);
                if (k != null) {
                    k.refreshPositionAndAngles(x, surf - 22, z, 0, 0);
                    k.addCommandTag("harbor_world_event");
                    world.spawnEntity(k);
                    e.guards.add(k.getUuid());
                }
            }
            case GHOST -> {
                spawnBoss(world, e, x, z, surf);
                spawnCrew(world, e, x, z, surf, 5);
            }
            default -> {   // FORT
                spawnBoss(world, e, x, z, surf);
                spawnCrew(world, e, x, z, surf, 6);
            }
        }
        e.armed = !e.guards.isEmpty();

        broadcastHud(world, (byte) 0, e);
        world.playSound(null, BlockPos.ofFloored(x, surf, z), SoundEvents.ENTITY_ELDER_GUARDIAN_CURSE,
                SoundCategory.AMBIENT, 2f, 0.5f);
        for (ServerPlayerEntity pl : world.getPlayers()) {
            pl.sendMessage(Text.translatable(headlineKey(type)).setStyle(Chat.style(accent(type))), false);
        }
        Harbor.LOGGER.info("Harbor — événement de monde {} à {},{} ({} gardiens).",
                type, (int) x, (int) z, e.guards.size());
    }

    private static void spawnBoss(ServerWorld world, Event e, double x, double z, int surf) {
        var cap = Harbor.CAPTAIN.create(world);
        if (cap == null) return;
        cap.refreshPositionAndAngles(x, surf - 0.5, z, 0, 0);
        cap.setPersistent();
        cap.setGlowing(true);
        cap.addCommandTag("harbor_world_event");
        world.spawnEntity(cap);
        e.guards.add(cap.getUuid());
    }

    /** noyés spectraux autour du site (aquatiques : à l'aise dans l'eau, pas de noyade). */
    private static void spawnCrew(ServerWorld world, Event e, double x, double z, int surf, int want) {
        int budget = Math.min(want, MAX_GUARDS - e.guards.size());
        for (int i = 0; i < budget; i++) {
            double a = world.random.nextDouble() * Math.PI * 2;
            double d = 2 + world.random.nextDouble() * 6;
            double gx = x + Math.cos(a) * d, gz = z + Math.sin(a) * d;
            if (!world.isChunkLoaded(((int) gx) >> 4, ((int) gz) >> 4)) continue;
            var drowned = EntityType.DROWNED.create(world);
            if (drowned == null) continue;
            drowned.refreshPositionAndAngles(gx, surf - 1.2, gz, world.random.nextFloat() * 360f, 0);
            drowned.setPersistent();
            drowned.setGlowing(true);
            drowned.addCommandTag("harbor_world_event");
            drowned.equipStack(net.minecraft.entity.EquipmentSlot.MAINHAND, new ItemStack(Items.TRIDENT));
            world.spawnEntity(drowned);
            e.guards.add(drowned.getUuid());
        }
    }

    private static void beacon(ServerWorld world, Event e) {
        double top = e.surfaceY + 1;
        // colonne lumineuse : visible de loin (le « à l'horizon »)
        for (int i = 0; i < 6; i++) {
            world.spawnParticles(ParticleTypes.END_ROD, e.x, top + i * 3.0, e.z,
                    2, 0.15, 1.2, 0.15, 0.0);
        }
        world.spawnParticles(ParticleTypes.SOUL_FIRE_FLAME, e.x, top + 0.5, e.z, 6, 0.6, 0.4, 0.6, 0.01);
    }

    // ── complétion / fin ────────────────────────────────────────────────
    private static void complete(ServerWorld world, Event e) {
        Reputation.Faction fac = faction(e.type);
        long coin = switch (e.type) { case KRAKEN -> 600L; case GHOST -> 350L; default -> 400L; };
        int xp = switch (e.type) { case KRAKEN -> 500; case GHOST -> 300; default -> 300; };
        int rep = e.type == KRAKEN ? 60 : 40;

        int rewarded = 0;
        for (UUID id : e.participants) {
            ServerPlayerEntity pl = world.getServer().getPlayerManager().getPlayer(id);
            if (pl == null || !Expedition.inExpeditionSea(pl.getServerWorld())) continue;
            CoinZ.add(id, coin);
            BattlePass.addXp(pl, xp, "world_event");
            Crates.giveKey(pl, 1);
            Reputation.add(pl, fac, rep);
            // PHASE 5 : les world-events nourrissent la recherche + accélèrent le rang
            Research.award(pl, Research.Source.WORLD_EVENT, 1);
            Ranks.addAchievement(pl, Ranks.ACH_WORLD_EVENT);
            ItemStack plan = new ItemStack(gg.echelon.harbor.HarborBlocks.PLAN);
            if (!pl.giveItemStack(plan)) pl.dropItem(plan, false);
            // hook clan léger : crédite l'équipage du participant
            var clan = Clans.of(id);
            if (clan != null) {
                Clans.addPoints(clan, 5);
                Clans.addContribution(id, 5);
            }
            pl.sendMessage(Text.translatable("harbor.worldevent.msg.reward")
                    .setStyle(Chat.style(0x5AE68C))
                    .append(Text.literal("  +").setStyle(Chat.style(0xFFD060)))
                    .append(CoinZ.display(coin)), false);
            rewarded++;
        }
        // le « vault » éclate : gerbe de loot contesté au site (course au butin)
        burstVault(world, e);

        world.playSound(null, BlockPos.ofFloored(e.x, e.surfaceY, e.z),
                SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundCategory.AMBIENT, 2f, 1f);
        for (ServerPlayerEntity pl : world.getPlayers()) {
            pl.sendMessage(Text.translatable("harbor.worldevent.msg.cleared", Text.translatable(nameKey(e.type)))
                    .setStyle(Chat.style(accent(e.type))), false);
        }
        Harbor.LOGGER.info("Harbor — événement de monde {} bouclé ({} récompensé(s)).", e.type, rewarded);
        end(world, true);
    }

    /** gerbe de loot au site (le coffre contesté s'ouvre : tout le monde se rue). */
    private static void burstVault(ServerWorld world, Event e) {
        if (!world.isChunkLoaded(((int) e.x) >> 4, ((int) e.z) >> 4)) return;
        List<ItemStack> loot = new ArrayList<>();
        loot.add(new ItemStack(Items.EMERALD, 12 + world.random.nextInt(12)));
        loot.add(new ItemStack(Items.DIAMOND, 3 + world.random.nextInt(4)));
        loot.add(new ItemStack(Items.GOLD_INGOT, 6 + world.random.nextInt(8)));
        loot.add(new ItemStack(HarborBlocks.RUM_BOTTLE, 2 + world.random.nextInt(3)));
        loot.add(new ItemStack(HarborBlocks.TREASURE_MAP, 1));
        if (e.type == KRAKEN) loot.add(new ItemStack(Items.HEART_OF_THE_SEA, 1));
        for (ItemStack st : loot) {
            var ie = new net.minecraft.entity.ItemEntity(world, e.x, e.surfaceY + 1.2, e.z, st);
            ie.setVelocity((world.random.nextDouble() - 0.5) * 0.4, 0.35 + world.random.nextDouble() * 0.2,
                    (world.random.nextDouble() - 0.5) * 0.4);
            world.spawnEntity(ie);
        }
        world.spawnParticles(ParticleTypes.TOTEM_OF_UNDYING, e.x, e.surfaceY + 1, e.z, 60, 1.2, 1, 1.2, 0.25);
    }

    /** fin d'événement : nettoie les entités, informe le HUD, replanifie. */
    private static void end(ServerWorld world, boolean completed) {
        Event e = active;
        active = null;
        if (e == null) return;
        if (world != null) {
            broadcastHud(world, (byte) 2, e);
            cleanupEntities(world, e);
        }
        nextAtMs = Math.max(nextAtMs, System.currentTimeMillis() + INTERVAL_MIN_MS);
    }

    private static void cleanup(ServerWorld world) {
        Event e = active;
        active = null;
        if (e != null && world != null) cleanupEntities(world, e);
    }

    private static void cleanupEntities(ServerWorld world, Event e) {
        if (e.vault != null) {
            Entity v = world.getEntity(e.vault);
            if (v != null) v.discard();
        }
        for (UUID id : e.guards) {
            Entity g = world.getEntity(id);
            // on ne supprime PAS le Kraken s'il est encore vivant (boss légitime) —
            // seulement les gardiens de horde. Le Kraken se nettoie via sa propre mort.
            if (g != null && g.isAlive() && g.getType() == Harbor.KRAKEN) continue;
            if (g != null) g.discard();
        }
    }

    private static void broadcastHud(ServerWorld world, byte state, Event e) {
        int secs = Math.max(0, (DURATION_TICKS - e.age) / 20);
        WorldEventPayload payload = new WorldEventPayload(state, (byte) e.type, e.x, e.z, secs);
        for (ServerPlayerEntity pl : world.getPlayers()) {
            ServerPlayNetworking.send(pl, payload);
        }
    }

    // ── libellés / accents ──────────────────────────────────────────────
    private static Reputation.Faction faction(int type) {
        return switch (type) {
            case KRAKEN -> Reputation.Faction.BOUNTY;
            case GHOST -> Reputation.Faction.CARTOGRAPHERS;
            default -> Reputation.Faction.WRECKERS;
        };
    }

    private static String nameKey(int type) {
        return switch (type) {
            case KRAKEN -> "worldevent.harbor.kraken";
            case GHOST -> "worldevent.harbor.ghost";
            default -> "worldevent.harbor.fort";
        };
    }

    private static String headlineKey(int type) {
        return switch (type) {
            case KRAKEN -> "harbor.worldevent.headline.kraken";
            case GHOST -> "harbor.worldevent.headline.ghost";
            default -> "harbor.worldevent.headline.fort";
        };
    }

    private static int accent(int type) {
        return switch (type) {
            case KRAKEN -> 0xD64538;   // rouge
            case GHOST -> 0xB2A2E8;    // lilas
            default -> 0xF25C2A;       // orange
        };
    }
}
