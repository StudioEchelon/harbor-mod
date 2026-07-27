package gg.echelon.harbor;

import gg.echelon.harbor.game.Perf;
import gg.echelon.harbor.item.CompassHubItem;
import gg.echelon.harbor.network.HubOpenPayload;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Identifier;

/**
 * BOUSSOLE HUB : point d'entrée unique. Un seul appel à {@link #init()} dans
 * {@code Harbor.onInitialize()} câble tout :
 * <ul>
 *   <li>enregistrement de l'item {@code harbor:hub_compass} ;</li>
 *   <li>enregistrement du payload S2C {@link HubOpenPayload} ;</li>
 *   <li>don de la boussole à la connexion et au respawn (slot 8) ;</li>
 *   <li>verrou par tick : la boussole reste dans le slot 8, jamais ailleurs.</li>
 * </ul>
 */
public final class HarborHub {

    /** slot verrouillé = 9e case de la hotbar (index 8). */
    public static final int SLOT = 8;

    public static Item HUB_COMPASS;

    private HarborHub() {}

    public static void init() {
        HUB_COMPASS = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "hub_compass"),
                new CompassHubItem(new Item.Settings().maxCount(1)));

        // signal d'ouverture du hub envoyé au clic droit
        PayloadTypeRegistry.playS2C().register(HubOpenPayload.ID, HubOpenPayload.CODEC);

        // don à la connexion
        ServerPlayConnectionEvents.JOIN.register((handler, sender, srv) -> {
            ServerPlayerEntity pl = handler.player;
            srv.execute(() -> pl.getInventory().setStack(SLOT, new ItemStack(HUB_COMPASS)));
        });

        // don au respawn (mort / changement de dimension)
        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) ->
                newPlayer.getInventory().setStack(SLOT, new ItemStack(HUB_COMPASS)));

        // verrou par tick : la boussole doit toujours occuper le slot 8, et
        // nulle part ailleurs (si elle a été déplacée, on la retire d'abord
        // pour éviter les doublons, puis on la reforce dans le slot 8).
        Perf.tick("hub", HarborHub::tick);
    }

    private static void tick(net.minecraft.server.MinecraftServer server) {
        // PERF : le scan complet de l'inventaire (retrait des doublons) ne coûte
        // que 1×/s — un doublon toléré <1 s est invisible. En revanche, garantir
        // la boussole dans le slot 8 reste fait CHAQUE tick (2 opérations, quasi
        // gratuit) pour qu'elle ne « manque » jamais au clic. Avant : 41 slots ×
        // tous les joueurs × 20 tps ; après : ce scan tourne 20× moins souvent.
        boolean fullScan = server.getTicks() % 20 == 0;
        for (ServerPlayerEntity pl : server.getPlayerManager().getPlayerList()) {
            var inv = pl.getInventory();

            // 1) retire toute boussole hub qui traîne AILLEURS que le slot 8 (1×/s)
            if (fullScan) {
                for (int i = 0; i < inv.size(); i++) {
                    if (i == SLOT) continue;
                    if (inv.getStack(i).isOf(HUB_COMPASS)) {
                        inv.setStack(i, ItemStack.EMPTY);
                    }
                }
            }

            // 2) garantit une boussole dans le slot 8 (chaque tick, coût négligeable)
            if (!inv.getStack(SLOT).isOf(HUB_COMPASS)) {
                inv.setStack(SLOT, new ItemStack(HUB_COMPASS));
            }
        }
    }
}
