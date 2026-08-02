package gg.echelon.harbor.game;

import gg.echelon.harbor.block.MachineBlockEntity;
import gg.echelon.harbor.network.WailaDataPayload;
import gg.echelon.harbor.network.WailaRequestPayload;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.ItemStack;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Côté serveur du HUD WAILA : répond aux demandes ponctuelles du client sur le
 * bloc visé (progression d'une machine, remplissage d'un conteneur).
 *
 * <p>POURQUOI un aller-retour réseau : un {@link MachineBlockEntity} n'implémente
 * pas {@code toUpdatePacket()} — son inventaire et son avancement n'existent QUE
 * côté serveur tant que le joueur n'a pas ouvert l'écran. Plutôt que de
 * synchroniser en permanence tous les BlockEntity de la zone (coûteux, et une
 * fuite d'information : on verrait le contenu des coffres à travers les murs),
 * on interroge à la demande, seulement pour LE bloc visé, avec un débit limité
 * des deux côtés.</p>
 *
 * <p>Garde-fous serveur : portée 8 blocs (au-delà, aucune réponse — pas de scan
 * de coffres à distance) et 1 requête / 80 ms / joueur.</p>
 */
public final class Waila {

    /** distance max entre le joueur et le bloc interrogé (blocs). */
    private static final double RANGE = 8.0;
    /** portée élargie quand le joueur porte la LUNETTE D'INSPECTION. */
    private static final double RANGE_INSPECT = 14.0;
    /** débit max par joueur (ms). */
    private static final long MIN_INTERVAL_MS = 80;

    private static final Map<UUID, Long> LAST = new ConcurrentHashMap<>();

    private Waila() {}

    public static void init() {
        PayloadTypeRegistry.playC2S().register(WailaRequestPayload.ID, WailaRequestPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(WailaDataPayload.ID, WailaDataPayload.CODEC);

        ServerPlayNetworking.registerGlobalReceiver(WailaRequestPayload.ID, (payload, context) -> {
            ServerPlayerEntity player = context.player();
            long now = System.currentTimeMillis();
            Long last = LAST.get(player.getUuid());
            if (last != null && now - last < MIN_INTERVAL_MS) return;
            LAST.put(player.getUuid(), now);

            context.server().execute(() -> answer(player, payload.pos()));
        });

        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.DISCONNECT.register(
                (handler, server) -> LAST.remove(handler.getPlayer().getUuid()));
    }

    private static void answer(ServerPlayerEntity player, BlockPos pos) {
        if (player.isRemoved()) return;
        var world = player.getServerWorld();
        // LUNETTE D'INSPECTION : portée un peu plus généreuse, et on répond même
        // pour les blocs « sans rien à dire » — c'est le client qui complètera
        // avec la description. Sans l'accessoire, comportement d'origine strict.
        boolean inspect = Accessories.has(player.getUuid(), Accessories.Effect.LUNETTE_INSPECTION);
        double range = inspect ? RANGE_INSPECT : RANGE;
        if (player.squaredDistanceTo(Vec3d.ofCenter(pos)) > range * range) return;
        if (!world.isChunkLoaded(pos.getX() >> 4, pos.getZ() >> 4)) return;

        BlockEntity be = world.getBlockEntity(pos);
        if (be == null && !inspect) return;

        int progress = -1, max = -1, used = -1, total = -1;
        ItemStack current = ItemStack.EMPTY;

        if (be instanceof MachineBlockEntity machine) {
            progress = machine.progress();
            max = machine.progressMax();
            current = machine.wailaCurrent();
        }
        if (be instanceof Inventory inv) {
            total = inv.size();
            int n = 0;
            for (int i = 0; i < total; i++) if (!inv.getStack(i).isEmpty()) n++;
            used = n;
        }
        if (progress < 0 && total < 0 && !inspect) return;   // rien d'intéressant à dire

        ServerPlayNetworking.send(player,
                new WailaDataPayload(pos, progress, max, used, total, current));
    }
}
