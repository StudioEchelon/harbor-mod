package gg.echelon.harbor.game;

import gg.echelon.harbor.entity.SubmarineEntity;
import gg.echelon.harbor.network.PressurePayload;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.Entity;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;

/**
 * LA PRESSION (dimension océan) : plus on plonge, plus la mer écrase.
 * Sous {@value #PLAYER_SAFE} blocs de profondeur : dégâts progressifs
 * (0,5 cœur/s, +0,5 par tranche de 20 blocs, plafond 4 cœurs/s).
 * Dans un sous-marin : protégé jusqu'à {@value #SUB_SAFE} — au-delà,
 * c'est la COQUE qui encaisse, jusqu'à la rupture.
 */
public final class Pressure {

    /** surface de l'eau de la dimension océan (cf. noise_settings/ocean.json). */
    public static final int SEA_LEVEL = -2;
    /** profondeur max sans protection. */
    public static final int PLAYER_SAFE = 40;
    /** profondeur max protégée par le sous-marin. */
    public static final int SUB_SAFE = 200;

    public static final int DANGER_NONE = 0;
    public static final int DANGER_WARN = 1;      // ça devient profond
    public static final int DANGER_CRUSH = 2;     // dégâts joueur
    public static final int DANGER_SHIELDED = 3;  // dans le sous-marin, protégé
    public static final int DANGER_HULL = 4;      // la coque prend des dégâts

    private Pressure() {}

    public static void init() {
        PayloadTypeRegistry.playS2C().register(PressurePayload.ID, PressurePayload.CODEC);

        ServerTickEvents.END_SERVER_TICK.register(srv -> {
            if (srv.getTicks() % 20 != 0) return;   // 1×/s
            // la pression s'applique dans chaque monde-mer Harbor (radeaux privés + Haute Mer)
            for (ServerWorld world : srv.getWorlds()) {
                if (!Rafts.isSeaWorld(world) || world.getPlayers().isEmpty()) continue;
                for (ServerPlayerEntity pl : new java.util.ArrayList<>(world.getPlayers())) {
                    tickPlayer(world, pl);
                }
            }
        });
    }

    private static void tickPlayer(ServerWorld world, ServerPlayerEntity pl) {
        if (pl.isCreative() || pl.isSpectator()) return;

        SubmarineEntity sub = pl.getVehicle() instanceof SubmarineEntity s ? s : null;
        Entity ref = sub != null ? sub : pl;
        int depth = (int) Math.floor(SEA_LEVEL - ref.getY());
        boolean submerged = sub != null ? sub.isSubmergedInWater() : pl.isSubmergedInWater();

        if (!submerged || depth <= 0) {
            send(pl, Math.max(0, depth), DANGER_NONE);
            return;
        }

        // ── dans le sous-marin : la coque fait bouclier ───────────────
        if (sub != null) {
            if (depth <= SUB_SAFE) {
                send(pl, depth, depth > PLAYER_SAFE ? DANGER_SHIELDED : DANGER_NONE);
                return;
            }
            float hullDmg = Math.min(8f, 2f + (depth - SUB_SAFE) / 20f);   // par seconde
            sub.damageHull(hullDmg);
            send(pl, depth, DANGER_HULL);
            return;
        }

        // ── nage libre ────────────────────────────────────────────────
        // combinaison de plongée complète : +60 blocs de marge et dégâts /4
        boolean wetsuit = gg.echelon.harbor.HarborArmor.hasFullWetsuit(pl);
        // Sang froid (enchant Émeraude) + PLONGÉE ABYSSALE (recherche, Phase 5) :
        // profondeur sûre étendue, cumulable → accès aux ABYSSES → chaîne endgame.
        int safe = PLAYER_SAFE + (wetsuit ? 60 : 0) + EmeraldEnchants.extraSafeDepth(pl)
                + Research.extraSafeDepth(pl.getUuid());
        if (depth <= safe) {
            send(pl, depth, depth > safe - 15 ? DANGER_WARN : DANGER_NONE);
            return;
        }
        float hearts = Math.min(4f, 0.5f + (float) Math.floor((depth - safe) / 20.0) * 0.5f);
        if (wetsuit) hearts *= 0.25f;
        pl.damage(pl.getDamageSources().drown(), hearts * 2f);
        world.spawnParticles(ParticleTypes.BUBBLE,
                pl.getX(), pl.getEyeY(), pl.getZ(), 6, 0.3, 0.3, 0.3, 0.02);
        send(pl, depth, DANGER_CRUSH);
    }

    private static void send(ServerPlayerEntity pl, int depth, int danger) {
        ServerPlayNetworking.send(pl, new PressurePayload(depth, danger));
    }
}
