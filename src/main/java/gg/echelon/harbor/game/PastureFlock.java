package gg.echelon.harbor.game;

import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.entity.passive.AnimalEntity;
import net.minecraft.entity.passive.SheepEntity;
import net.minecraft.item.Items;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Identifier;
import net.minecraft.util.TypeFilter;
import net.minecraft.util.math.BlockPos;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/**
 * LE TROUPEAU DES PÂTURAGES FLOTTANTS — deux gardiens à bas coût (1 passe
 * toutes les 30 s), pour les animaux posés par {@link RaftIslands} :
 * <ul>
 *   <li><b>Laine LENTE</b> : sur les mondes-radeau, un mouton tondu ne
 *       redonne pas sa laine avant {@link #REGROW_TICKS} (~30 min réelles).
 *       La tonte vanilla n'est pas touchée : on enregistre l'heure au coup de
 *       cisailles et on RE-tond silencieusement (sans drop) tout mouton qui
 *       aurait regagné sa laine trop tôt en broutant. La laine reste rare :
 *       moutons uniquement sur les pâturages + repousse plafonnée.</li>
 *   <li><b>Filet de sécurité</b> : un animal de pâturage (tag
 *       {@code harbor_pasture} + tag maison {@code hp_x_y_z}) qui tombe à
 *       l'eau est ramené sur sa plateforme — personne ne se noie.</li>
 * </ul>
 */
public final class PastureFlock {

    /** repousse mini de la laine sur les rafts : 36 000 ticks ≈ 30 min. */
    public static final long REGROW_TICKS = 36_000L;

    /** mouton → heure (overworld) de sa dernière tonte. Mémoire session :
     *  une perte au restart signifie juste une repousse plus rapide une fois. */
    private static final Map<UUID, Long> SHEARED = new HashMap<>();

    private PastureFlock() {}

    public static void init() {
        // enregistre l'heure de tonte AVANT que vanilla ne tonde (PASS = la
        // tonte vanilla continue normalement, drops compris)
        UseEntityCallback.EVENT.register((player, world, hand, entity, hit) -> {
            if (!world.isClient && entity instanceof SheepEntity sheep
                    && player.getStackInHand(hand).isOf(Items.SHEARS)
                    && !sheep.isSheared() && !sheep.isBaby()
                    && world instanceof ServerWorld sw && isRaftWorld(sw)) {
                SHEARED.put(sheep.getUuid(), sw.getServer().getOverworld().getTime());
            }
            return ActionResult.PASS;
        });

        Perf.tick("pasture-flock", srv -> {
            if (srv.getTicks() % 600 != 0) return;   // 1 passe / 30 s
            long now = srv.getOverworld().getTime();
            for (ServerWorld w : srv.getWorlds()) {
                if (!isRaftWorld(w) || w.getPlayers().isEmpty()) continue;

                // laine lente : re-tond ce qui a repoussé trop tôt
                for (Iterator<Map.Entry<UUID, Long>> it = SHEARED.entrySet().iterator(); it.hasNext(); ) {
                    var e = it.next();
                    long dt = now - e.getValue();
                    if (dt >= REGROW_TICKS) { it.remove(); continue; }
                    if (w.getEntity(e.getKey()) instanceof SheepEntity s && !s.isSheared()) {
                        s.setSheared(true);   // silencieux, sans drop
                    }
                }

                // filet de sécurité : les bêtes de pâturage ne se noient pas
                for (AnimalEntity a : w.getEntitiesByType(
                        TypeFilter.instanceOf(AnimalEntity.class),
                        an -> an.isAlive() && an.getCommandTags().contains("harbor_pasture"))) {
                    if (!a.isTouchingWater()) continue;
                    BlockPos home = homeOf(a);
                    if (home != null) a.teleport(home.getX() + 0.5, home.getY(), home.getZ() + 0.5, false);
                }
            }
        });
    }

    /** décode le tag maison {@code hp_x_y_z} posé au spawn par RaftIslands. */
    private static BlockPos homeOf(AnimalEntity a) {
        for (String tag : a.getCommandTags()) {
            if (!tag.startsWith("hp_")) continue;
            String[] p = tag.split("_");
            if (p.length != 4) continue;
            try {
                return new BlockPos(Integer.parseInt(p[1]), Integer.parseInt(p[2]), Integer.parseInt(p[3]));
            } catch (NumberFormatException ignored) { }
        }
        return null;
    }

    private static boolean isRaftWorld(ServerWorld w) {
        Identifier id = w.getRegistryKey().getValue();
        return id.getNamespace().equals("harbor") && id.getPath().startsWith("raft/");
    }
}
