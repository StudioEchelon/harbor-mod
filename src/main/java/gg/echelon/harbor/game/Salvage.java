package gg.echelon.harbor.game;

import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.util.SafeIO;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtList;
import net.minecraft.nbt.NbtSizeTracker;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.literal;

/**
 * ÉPAVE PERSONNELLE — en mer, mourir signifiait perdre son stuff au fond de
 * l'eau (despawn, lave, chute dans les abysses). Ici l'inventaire est mis de
 * côté au moment de la mort et devient une ÉPAVE, à récupérer sur place :
 * • /epave → position, distance et contenu résumé ;
 * • revenir à moins de 6 blocs → tout est rendu automatiquement ;
 * • une seule épave à la fois : mourir à nouveau FUSIONNE (rien n'est perdu).
 * Le prix de la mort reste le voyage de retour, pas la perte sèche.
 * Balises de particules toutes les 2 s, uniquement pour le propriétaire proche.
 */
public final class Salvage {

    private static final double CLAIM_RADIUS_SQ = 6 * 6;

    private static final class Wreck {
        double x, y, z;
        final List<ItemStack> items = new ArrayList<>();
    }

    private static final Map<UUID, Wreck> WRECKS = new HashMap<>();
    private static MinecraftServer server;

    private Salvage() {}

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> save());

        // à la mort : on met l'inventaire de côté (rien ne tombe à l'eau)
        ServerLivingEntityEvents.ALLOW_DEATH.register((entity, source, amount) -> {
            if (!(entity instanceof ServerPlayerEntity pl)) return true;
            ServerWorld world = pl.getServerWorld();
            if (world.getGameRules().getBoolean(net.minecraft.world.GameRules.KEEP_INVENTORY)) return true;

            // Le système de TOMBE (Graves, enregistré avant) a déjà vidé
            // l'inventaire dans un baril. On ne collecte que ce qui reste :
            // s'il n'y a rien, aucune épave n'est créée (pas de doublon).
            var inv = pl.getInventory();
            List<ItemStack> grabbed = new ArrayList<>();
            for (int i = 0; i < inv.size(); i++) {
                ItemStack st = inv.getStack(i);
                if (st.isEmpty()) continue;
                // Poigne du kraken : ces objets sont gardés par leur propre système
                if (EmeraldEnchants.level(st, EmeraldEnchants.POIGNE_KRAKEN, world) > 0) continue;
                grabbed.add(st.copy());
                inv.setStack(i, ItemStack.EMPTY);
            }
            if (grabbed.isEmpty()) return true;

            Wreck w = WRECKS.get(pl.getUuid());
            if (w == null) { w = new Wreck(); WRECKS.put(pl.getUuid(), w); }
            w.x = pl.getX(); w.y = pl.getY(); w.z = pl.getZ();
            w.items.addAll(grabbed);
            save();
            return true;
        });

        ServerPlayerEvents.AFTER_RESPAWN.register((oldPl, newPl, alive) -> {
            Wreck w = WRECKS.get(newPl.getUuid());
            if (w == null || w.items.isEmpty()) return;
            newPl.sendMessage(Text.literal("🌊 ").setStyle(Chat.style(0x8FD8FF))
                    .append(Text.literal("Ton barda a coulé en ").setStyle(Chat.style(0xE8F5EC)))
                    .append(Text.literal((int) w.x + ", " + (int) w.y + ", " + (int) w.z)
                            .setStyle(Chat.style(0xF2B33D)))
                    .append(Text.literal(" — reviens sur place pour le repêcher (")
                            .setStyle(Chat.style(0x9AB0C8)))
                    .append(Text.literal("/epave").setStyle(Chat.style(0x5AE68C)))
                    .append(Text.literal(").").setStyle(Chat.style(0x9AB0C8))), false);
        });

        // récupération : boucle sur les seuls joueurs qui ONT une épave (1×/s)
        Perf.tick("salvage", srv -> {
            if (WRECKS.isEmpty() || srv.getTicks() % 20 != 0) return;
            boolean beacon = srv.getTicks() % 40 == 0;
            // PERF : claim() ré-encode TOUT le NBT de toutes les épaves. Plusieurs
            // récupérations dans le même tick faisaient autant d'écritures disque.
            batching = true;
            batchDirty = false;
            for (var e : new ArrayList<>(WRECKS.entrySet())) {
                ServerPlayerEntity pl = srv.getPlayerManager().getPlayer(e.getKey());
                if (pl == null) continue;
                Wreck w = e.getValue();
                double d2 = pl.squaredDistanceTo(w.x, w.y, w.z);
                if (d2 <= CLAIM_RADIUS_SQ) { claim(pl, w); continue; }
                if (beacon && d2 < 48 * 48) {
                    // balise visible seulement par le propriétaire (pas de broadcast)
                    pl.getServerWorld().spawnParticles(pl, ParticleTypes.SOUL_FIRE_FLAME,
                            true, w.x, w.y + 1.2, w.z, 6, 0.25, 0.6, 0.25, 0.01);
                }
            }
            batching = false;
            if (batchDirty) { save(); batchDirty = false; }
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(literal("epave").executes(ctx -> {
                    ServerPlayerEntity pl = ctx.getSource().getPlayer();
                    if (pl == null) return 0;
                    Wreck w = WRECKS.get(pl.getUuid());
                    if (w == null || w.items.isEmpty()) {
                        pl.sendMessage(Text.literal("✔ Aucune épave — tout est à bord.")
                                .setStyle(Chat.style(0x5AE68C)), false);
                        return 0;
                    }
                    int dist = (int) Math.sqrt(pl.squaredDistanceTo(w.x, w.y, w.z));
                    pl.sendMessage(Text.literal("🌊 Épave — ").setStyle(Chat.style(0x8FD8FF))
                            .append(Text.literal(w.items.size() + " objet(s)")
                                    .setStyle(Chat.style(0xE8F5EC)))
                            .append(Text.literal("  ▸ " + (int) w.x + ", " + (int) w.y + ", " + (int) w.z)
                                    .setStyle(Chat.style(0xF2B33D)))
                            .append(Text.literal("  (" + dist + " m)").setStyle(Chat.style(0x9AB0C8))), false);
                    return 1;
                })));
    }

    /** vrai pendant la passe du tick : les save() sont coalescés en un seul. */
    private static boolean batching;
    private static boolean batchDirty;

    private static void claim(ServerPlayerEntity pl, Wreck w) {
        for (ItemStack st : w.items) pl.getInventory().offerOrDrop(st);
        WRECKS.remove(pl.getUuid());
        if (batching) batchDirty = true;
        else save();
        pl.sendMessage(Text.literal("⚓ ").setStyle(Chat.style(0x5AE68C))
                .append(Text.literal("Épave repêchée — tout est revenu à bord.")
                        .setStyle(Chat.style(0xE8F5EC))), false);
        pl.getServerWorld().playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_PLAYER_LEVELUP,
                SoundCategory.PLAYERS, 0.7f, 1.3f);
        pl.getServerWorld().spawnParticles(ParticleTypes.HAPPY_VILLAGER,
                pl.getX(), pl.getY() + 1, pl.getZ(), 24, 0.5, 0.8, 0.5, 0.02);
    }

    // ── persistance NBT (les objets gardent leurs composants) ──────────
    private static Path file() {
        return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_wrecks.nbt");
    }

    private static void save() {
        if (server == null) return;
        RegistryWrapper.WrapperLookup lookup = server.getRegistryManager();
        NbtCompound root = new NbtCompound();
        for (var e : WRECKS.entrySet()) {
            Wreck w = e.getValue();
            NbtCompound o = new NbtCompound();
            o.putDouble("x", w.x);
            o.putDouble("y", w.y);
            o.putDouble("z", w.z);
            NbtList list = new NbtList();
            for (ItemStack st : w.items) {
                if (st.isEmpty()) continue;
                list.add(st.encode(lookup));
            }
            o.put("items", list);
            root.put(e.getKey().toString(), o);
        }
        try {
            SafeIO.write(file(), out -> NbtIo.writeCompressed(root, out));
        } catch (Exception ex) {
            Harbor.LOGGER.error("Sauvegarde épaves impossible", ex);
        }
    }

    private static void load() {
        WRECKS.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            RegistryWrapper.WrapperLookup lookup = server.getRegistryManager();
            NbtCompound root = NbtIo.readCompressed(f, NbtSizeTracker.ofUnlimitedBytes());
            for (String key : root.getKeys()) {
                NbtCompound o = root.getCompound(key);
                Wreck w = new Wreck();
                w.x = o.getDouble("x");
                w.y = o.getDouble("y");
                w.z = o.getDouble("z");
                NbtList list = o.getList("items", NbtCompound.COMPOUND_TYPE);
                for (int i = 0; i < list.size(); i++) {
                    ItemStack.fromNbt(lookup, list.getCompound(i)).ifPresent(w.items::add);
                }
                WRECKS.put(UUID.fromString(key), w);
            }
        } catch (Exception ex) {
            Harbor.LOGGER.error("Chargement épaves impossible", ex);
        }
    }
}
