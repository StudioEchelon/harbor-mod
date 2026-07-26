package gg.echelon.harbor.game;

import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.entity.RaftEntity;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.entity.Entity;
import net.minecraft.entity.projectile.ProjectileEntity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.Heightmap;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.literal;

/**
 * MER PARTAGÉE D'EXPÉDITION — clef de voûte de la PHASE 4. Le radeau-maison de
 * chaque joueur vit dans SON monde privé ({@code harbor:raft/<uuid>}, cf.
 * {@link Rafts}) : inviolable, jamais de PvP. Pour croiser les autres, prendre
 * la mer d'EXPÉDITION : la dimension COMMUNE {@code harbor:ocean} —
 * jusqu'ici un simple « gabarit » sans joueur, dont le worldgen dormant
 * ({@link Islands}/{@link OceanStructures}/{@link Wrecks}, tous branchés sur
 * {@link Rafts#OCEAN}) ne tournait jamais. Y ENVOYER des joueurs allume enfin ce
 * worldgen — avec ses budgets/plafonds déjà en place (≤40 blocs/tick, génération
 * déterministe par cellule, proche-joueur uniquement).
 *
 * <p>On y arrive sur un SKIFF : un {@link RaftEntity} minuscule ({@link #SKIFF}),
 * bien plus petit que le radeau-maison (plafonné à {@link Rafts#MAX_RAFT_BLOCKS})
 * — pas de gros raft traîné dans la dim partagée, donc pas de lag. Le skiff est
 * détruit au retour/déco (aucune litière d'entités).</p>
 *
 * <p>PvP NAVAL — STRICTEMENT OPT-IN et borné à cette dim. Le garde
 * {@link ServerLivingEntityEvents#ALLOW_DAMAGE} ANNULE tout dégât joueur↔joueur
 * SAUF si les deux sont dans la mer d'expédition ET tous deux « pavillon rouge »
 * ({@code /expedition pvp}). Radeau-maison + spawn = zone SÛRE par construction.
 * Coéquipiers ({@link Clans}) = jamais de tir ami. Le canon
 * ({@link gg.echelon.harbor.block.CannonBlock}) et son boulet
 * ({@link gg.echelon.harbor.entity.CannonballEntity}) passent par ce même garde
 * (résolution du propriétaire du projectile).</p>
 */
public final class Expedition {

    /** rayon de dispersion des arrivées autour du port d'expédition (origine). */
    private static final int PORT_RING_MIN = 24, PORT_RING_SPAN = 40;

    /** pavillon rouge (PvP opt-in) par joueur — purgé dès qu'on quitte la mer. */
    private static final Set<UUID> PVP = new HashSet<>();
    /** skiffs vivants : joueur → id d'entité (dans {@code harbor:ocean}). */
    private static final Map<UUID, Integer> SKIFFS = new HashMap<>();
    private static MinecraftServer server;

    private Expedition() {}

    /** vrai si {@code w} est la mer PARTAGÉE d'expédition (pas un radeau privé). */
    public static boolean inExpeditionSea(World w) {
        return w != null && w.getRegistryKey().equals(Rafts.OCEAN);
    }

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> server = s);

        // ── GARDE PvP : autorité serveur, sûr par défaut ──────────────────
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (!(entity instanceof ServerPlayerEntity victim)) return true;   // PvE : intact
            // résout l'agresseur RÉEL (direct ou propriétaire d'un projectile/boulet)
            Entity att = source.getAttacker();
            if (att == null) att = source.getSource();
            if (att instanceof ProjectileEntity proj && proj.getOwner() != null) att = proj.getOwner();
            if (!(att instanceof ServerPlayerEntity attacker) || attacker == victim) return true;

            // coéquipiers : jamais de tir ami (hook clan léger)
            var ca = Clans.of(attacker.getUuid());
            if (ca != null && ca == Clans.of(victim.getUuid())) return false;

            // PvP autorisé UNIQUEMENT si les deux sont en mer d'expédition ET pavillon rouge
            boolean allowed = inExpeditionSea(victim.getServerWorld())
                    && inExpeditionSea(attacker.getServerWorld())
                    && PVP.contains(victim.getUuid()) && PVP.contains(attacker.getUuid());
            if (!allowed) {
                attacker.sendMessage(Text.translatable("harbor.expedition.pvp.blocked")
                        .setStyle(Chat.style(0x9AB0C8)), true);
                return false;
            }
            return true;
        });

        // nettoyage : déco → purge pavillon + détruit le skiff
        ServerPlayConnectionEvents.DISCONNECT.register((handler, srv) -> {
            UUID id = handler.player.getUuid();
            PVP.remove(id);
            discardSkiff(id);
        });

        // garde-fou : un joueur qui a quitté la mer (autre moyen) perd son
        // pavillon et son skiff est ramassé (pas d'entités orphelines).
        ServerTickEvents.END_SERVER_TICK.register(srv -> {
            if (srv.getTicks() % 40 != 0 || (SKIFFS.isEmpty() && PVP.isEmpty())) return;
            SKIFFS.keySet().removeIf(id -> {
                ServerPlayerEntity pl = srv.getPlayerManager().getPlayer(id);
                if (pl != null && inExpeditionSea(pl.getServerWorld())) return false;
                discardSkiffEntity(id);
                return true;
            });
            PVP.removeIf(id -> {
                ServerPlayerEntity pl = srv.getPlayerManager().getPlayer(id);
                return pl == null || !inExpeditionSea(pl.getServerWorld());
            });
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> {
            var node = dispatcher.register(literal("expedition")
                    .executes(ctx -> depart(ctx.getSource().getPlayer()))
                    .then(literal("depart").executes(ctx -> depart(ctx.getSource().getPlayer())))
                    .then(literal("retour").executes(ctx -> home(ctx.getSource().getPlayer())))
                    .then(literal("pvp").executes(ctx -> togglePvp(ctx.getSource().getPlayer()))));
            dispatcher.register(literal("expe").redirect(node));   // alias court
        });
    }

    // ── DÉPART : vers la mer partagée, sur un skiff ────────────────────
    private static int depart(ServerPlayerEntity pl) {
        if (pl == null || server == null) return 0;
        ServerWorld sea = server.getWorld(Rafts.OCEAN);
        if (sea == null) {
            pl.sendMessage(Text.translatable("harbor.expedition.msg.no_sea").setStyle(Chat.style(0xE0645A)), false);
            return 0;
        }
        if (inExpeditionSea(pl.getServerWorld())) {
            pl.sendMessage(Text.translatable("harbor.expedition.msg.already").setStyle(Chat.style(0x9AB0C8)), true);
            return 0;
        }
        if (Cargo.blocksTeleport(pl)) return 0;   // cargo lourd : le retour se fait à la voile

        // arrivée dispersée en anneau autour du port d'expédition (origine)
        int h = Math.abs(pl.getUuid().hashCode());
        double ang = (h % 360) * Math.PI / 180.0;
        double dist = PORT_RING_MIN + (h % PORT_RING_SPAN);
        int x = (int) Math.round(Math.cos(ang) * dist);
        int z = (int) Math.round(Math.sin(ang) * dist);
        sea.getChunk(x >> 4, z >> 4);   // gen plate instantanée
        int surf = sea.getTopY(Heightmap.Type.MOTION_BLOCKING, x, z);
        double waterY = surf - 0.05 + Waves.height(sea, x + 0.5, z + 0.5);

        // vieux skiff éventuel : on le ramasse d'abord
        discardSkiff(pl.getUuid());

        RaftEntity skiff = Harbor.RAFT.create(sea);
        if (skiff == null) return 0;
        List<BlockPos> rel = new ArrayList<>();
        List<BlockState> states = new ArrayList<>();
        buildSkiff(rel, states);
        float yaw = Math.round(pl.getYaw() / 90f) * 90f;
        skiff.refreshPositionAndAngles(x + 0.5, waterY, z + 0.5, yaw, 0);
        skiff.setup(rel, states, Map.of(), yaw);
        // owner VOLONTAIREMENT null : si le skiff s'auto-ancre sur une île, RaftEntity.anchor()
        // NE DOIT PAS appeler Rafts.setHome(owner, …) — cela écraserait la position du
        // radeau-maison privé du joueur (perte de données). Le skiff est jetable.
        skiff.owner = null;
        sea.spawnEntity(skiff);
        SKIFFS.put(pl.getUuid(), skiff.getId());

        pl.teleport(sea, x + 0.5, waterY + 2.0, z + 0.5, yaw, 0);
        pl.startRiding(skiff);
        sea.spawnParticles(net.minecraft.particle.ParticleTypes.SPLASH,
                x + 0.5, waterY + 0.4, z + 0.5, 30, 1.5, 0.3, 1.5, 0.1);
        sea.playSound(null, new BlockPos(x, surf, z), SoundEvents.ITEM_ELYTRA_FLYING,
                SoundCategory.PLAYERS, 0.5f, 1.3f);
        pl.sendMessage(Text.translatable("harbor.expedition.msg.depart").setStyle(Chat.style(0x54C8E6)), false);
        pl.sendMessage(Text.translatable("harbor.expedition.msg.pvp_hint").setStyle(Chat.style(0x9AB0C8)), false);
        return 1;
    }

    // ── RETOUR : au radeau-maison privé (ou au spawn), skiff détruit ───
    private static int home(ServerPlayerEntity pl) {
        if (pl == null || server == null) return 0;
        if (!inExpeditionSea(pl.getServerWorld())) {
            pl.sendMessage(Text.translatable("harbor.expedition.msg.not_at_sea").setStyle(Chat.style(0x9AB0C8)), true);
            return 0;
        }
        UUID id = pl.getUuid();
        PVP.remove(id);
        discardSkiff(id);
        BlockPos home = Rafts.home(id);
        if (home != null) {
            ServerWorld w = Rafts.raftWorld(server, id);
            pl.teleport(w, home.getX() + 0.5, home.getY() + 1, home.getZ() + 0.5, pl.getYaw(), 0);
        } else {
            Spawn.sendToSpawn(pl);
        }
        pl.sendMessage(Text.translatable("harbor.expedition.msg.home").setStyle(Chat.style(0x54E68A)), false);
        return 1;
    }

    // ── PAVILLON ROUGE : PvP opt-in ────────────────────────────────────
    private static int togglePvp(ServerPlayerEntity pl) {
        if (pl == null) return 0;
        if (!inExpeditionSea(pl.getServerWorld())) {
            pl.sendMessage(Text.translatable("harbor.expedition.pvp.only_sea").setStyle(Chat.style(0x9AB0C8)), false);
            return 0;
        }
        UUID id = pl.getUuid();
        boolean on;
        if (PVP.contains(id)) { PVP.remove(id); on = false; }
        else { PVP.add(id); on = true; }
        pl.sendMessage(Text.translatable(on ? "harbor.expedition.pvp.on" : "harbor.expedition.pvp.off")
                .setStyle(Chat.style(on ? 0xD64538 : 0x54E68A)), false);
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                on ? SoundEvents.ENTITY_ELDER_GUARDIAN_CURSE : SoundEvents.BLOCK_LANTERN_PLACE,
                SoundCategory.PLAYERS, 0.7f, on ? 0.8f : 1.2f);
        return 1;
    }

    // ── skiff : petite plateforme (bien sous le plafond du radeau-maison) ─
    private static void buildSkiff(List<BlockPos> rel, List<BlockState> states) {
        BlockState planks = Blocks.SPRUCE_PLANKS.getDefaultState();
        BlockState log = Blocks.SPRUCE_LOG.getDefaultState();
        // pont 5×3 (x −2..2, z −1..1)
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                boolean corner = Math.abs(dx) == 2 && Math.abs(dz) == 1;
                rel.add(new BlockPos(dx, 0, dz));
                states.add(corner ? log : planks);
            }
        }
        // garde-corps arrière + fanal (déco, structure minuscule ~18 blocs)
        rel.add(new BlockPos(-2, 1, 0)); states.add(Blocks.SPRUCE_FENCE.getDefaultState());
        rel.add(new BlockPos(-2, 2, 0)); states.add(Blocks.LANTERN.getDefaultState());
        rel.add(new BlockPos(2, 1, 1));  states.add(Blocks.SPRUCE_FENCE.getDefaultState());
        rel.add(new BlockPos(2, 1, -1)); states.add(Blocks.SPRUCE_FENCE.getDefaultState());
    }

    private static void discardSkiff(UUID id) {
        Integer eid = SKIFFS.remove(id);
        if (eid != null) discardSkiffEntityById(eid);
    }

    private static void discardSkiffEntity(UUID id) {
        Integer eid = SKIFFS.get(id);
        if (eid != null) discardSkiffEntityById(eid);
    }

    private static void discardSkiffEntityById(int eid) {
        ServerWorld sea = server == null ? null : server.getWorld(Rafts.OCEAN);
        if (sea == null) return;
        Entity e = sea.getEntityById(eid);
        if (e instanceof RaftEntity) e.discard();
    }
}
