package gg.echelon.harbor.game;

import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.entity.DriftEntity;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.Heightmap;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;

/**
 * PREMIER BUTIN — l'accroche des 30 premières secondes (boucle Raft / Sea of
 * Thieves) : ~18 s après la connexion d'un joueur qui n'a pas encore mis la
 * main sur une caisse, une caisse LUISANTE surgit en amont du courant et
 * dérive vers lui — cloche + toast + consigne d'une ligne. L'attraper (harpon,
 * crochet ou à la main) accomplit l'objectif du journal {@link Logbook#Q_LOOT},
 * récompense, et enchaîne aussitôt sur le cap suivant. Idempotent : une fois
 * l'objectif fait, le système ne se déclenche plus jamais pour ce joueur.
 */
public final class FirstCatch {

    /** essai programmé : tick d'échéance, joueur, tentatives restantes. */
    private record Task(long tick, UUID player, int retries) {}

    private static final List<Task> TASKS = new ArrayList<>();
    private static final int DELAY_TICKS = 360;    // ~18 s après le join
    private static final int RETRY_TICKS = 300;    // hors mer (hub…) : on retente
    private static final int MAX_RETRIES = 8;

    private FirstCatch() {}

    public static void init() {
        ServerPlayConnectionEvents.JOIN.register((handler, sender, srv) -> {
            ServerPlayerEntity pl = handler.player;
            if (Bots.isBot(pl.getUuid())) return;   // pas de caisse pour la figuration
            if (Logbook.isDone(pl, Logbook.Q_LOOT)) return;
            synchronized (TASKS) {
                TASKS.add(new Task(srv.getOverworld().getTime() + DELAY_TICKS, pl.getUuid(), MAX_RETRIES));
            }
        });
        Perf.tick("first-catch", FirstCatch::tick);
    }

    private static void tick(MinecraftServer srv) {
        if (TASKS.isEmpty()) return;
        long now = srv.getOverworld().getTime();
        List<Task> reschedule = new ArrayList<>(0);
        synchronized (TASKS) {
            for (Iterator<Task> it = TASKS.iterator(); it.hasNext(); ) {
                Task t = it.next();
                if (t.tick() > now) continue;
                it.remove();
                ServerPlayerEntity pl = srv.getPlayerManager().getPlayer(t.player());
                if (pl == null || Logbook.isDone(pl, Logbook.Q_LOOT)) continue;
                if (!spawnCrate(pl) && t.retries() > 0) {
                    reschedule.add(new Task(now + RETRY_TICKS, t.player(), t.retries() - 1));
                }
            }
            TASKS.addAll(reschedule);
        }
    }

    /** pose la caisse en amont du courant, à ~12 blocs, pour qu'elle dérive
     *  VERS le joueur. Rend false si le joueur n'est pas en mer (hub, donjon). */
    private static boolean spawnCrate(ServerPlayerEntity pl) {
        ServerWorld w = pl.getServerWorld();
        Vec3d cur = DriftEntity.current(w);
        for (int attempt = 0; attempt < 6; attempt++) {
            // léger éventail latéral pour ne pas toujours surgir pile dans l'axe
            Vec3d lat = new Vec3d(-cur.z, 0, cur.x).multiply((w.random.nextDouble() - 0.5) * 8);
            double x = pl.getX() - cur.x * (10 + w.random.nextInt(5)) + lat.x;
            double z = pl.getZ() - cur.z * (10 + w.random.nextInt(5)) + lat.z;
            if (!w.isChunkLoaded(((int) x) >> 4, ((int) z) >> 4)) continue;
            int top = w.getTopY(Heightmap.Type.MOTION_BLOCKING, (int) x, (int) z);
            if (!w.getFluidState(new BlockPos((int) x, top - 1, (int) z)).isIn(FluidTags.WATER)) continue;

            DriftEntity drift = Harbor.DRIFT.create(w);
            if (drift == null) return false;
            drift.setVariant(1);                 // baril : l'emblème du jeu, lisible de loin
                                                 // (la caisse-cube de planches a été retirée)
            drift.lockVariant();                 // onboarding : PAS de tirage mimic/verrouillé/lucky
            drift.setGlowing(true);              // contour visible dans les vagues, même de nuit
            drift.refreshPositionAndAngles(x, top - 0.3, z, w.random.nextFloat() * 360f, 0);
            w.spawnEntity(drift);

            Notices.toast(pl, "🪝", "toast.harbor.first_catch", Notices.GOLD);
            pl.sendMessage(Text.literal("🪝 ").setStyle(Chat.style(0xFFD060))
                    .append(Text.literal("Une caisse dérive vers ton raft — ")
                            .setStyle(Chat.style(0xE8F5EC)))
                    .append(Text.literal("harponne-la (clic droit) ou attrape-la au passage !")
                            .setStyle(Chat.style(0x5AE68C))), false);
            w.playSound(null, pl.getBlockPos(), SoundEvents.BLOCK_BELL_USE,
                    SoundCategory.AMBIENT, 1f, 0.9f);
            return true;
        }
        return false;
    }

    /** appelé par {@link DriftEntity#collect} — N'IMPORTE quelle caisse compte :
     *  le but est le réflexe « je vois un truc flotter → je le prends ». */
    public static void onCollect(net.minecraft.entity.player.PlayerEntity pl) {
        if (!(pl instanceof ServerPlayerEntity sp)) return;
        if (Logbook.isDone(sp, Logbook.Q_LOOT)) return;
        Logbook.trigger(sp, Logbook.Q_LOOT);
        // le fil ne casse jamais : cap suivant annoncé dans la foulée
        sp.sendMessage(Text.literal("🧭 ").setStyle(Chat.style(0x8FD8FF))
                .append(Text.literal("D'autres trésors dérivent au large. Prochain cap : ")
                        .setStyle(Chat.style(0xE8F5EC)))
                .append(Text.literal("500 m en mer").setStyle(Chat.style(0x5AE68C)))
                .append(Text.literal("  ▸ journal, touche J").setStyle(Chat.style(0x8FD8FF))), false);
    }
}
