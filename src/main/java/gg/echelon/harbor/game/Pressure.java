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

    /** surface RÉELLE de l'eau des mondes-mer Harbor (= Rafts.OCEAN_SURFACE_Y).
     *  L'ancienne valeur (-2) datait d'un vieux profil de monde : la profondeur
     *  calculée était toujours négative → la pression ne s'appliquait JAMAIS. */
    public static final int SEA_LEVEL = 384;
    /** profondeur max sans protection. 40 → 25 : la colonne d'eau utile ne fait
     *  plus que ~40 blocs (fond plat à 343) — à 40 de marge, la pression était
     *  morte. À 25, les ~15 derniers mètres piquent sans équipement, et la
     *  combinaison / Sang froid / recherche gardent leur utilité. */
    public static final int PLAYER_SAFE = 25;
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

        Perf.tick("pression", srv -> {
            if (srv.getTicks() % 20 != 0) return;   // 1×/s
            // la pression s'applique dans chaque monde-mer Harbor (radeaux privés + Haute Mer)
            for (ServerWorld world : srv.getWorlds()) {
                if (!Rafts.isSeaWorld(world) || world.getPlayers().isEmpty()) continue;
                for (ServerPlayerEntity pl : new java.util.ArrayList<>(world.getPlayers())) {
                    tickPlayer(world, pl);
                }
            }
        });

        // pas de fuite : la dédup meurt avec le joueur
        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.DISCONNECT.register(
                (handler, srv) -> LAST_SENT.remove(handler.player.getUuid()));
    }

    private static void tickPlayer(ServerWorld world, ServerPlayerEntity pl) {
        if (pl.isCreative() || pl.isSpectator()) return;

        SubmarineEntity sub = pl.getVehicle() instanceof SubmarineEntity s ? s : null;
        Entity ref = sub != null ? sub : pl;
        // surface PAR MONDE : océan/rafts = 384, Haute Mer = 63 — une référence
        // unique à 384 mettrait tout nageur de la Haute Mer sous 320 m fictifs.
        int depth = (int) Math.floor(Rafts.seaSurfaceY(world) - ref.getY());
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
        // POUMONS D'ACIER (Lab.T_LUNGS) : +2..14 blocs de profondeur sûre, cumulable
        int lungsLv = Lab.level(pl.getUuid(), Lab.T_LUNGS);
        int safe = PLAYER_SAFE + (wetsuit ? 60 : 0) + EmeraldEnchants.extraSafeDepth(pl)
                + Research.extraSafeDepth(pl.getUuid()) + Lab.LUNGS_DEPTH[lungsLv];
        // niveau 5 : l'air sous l'eau dure ~+30 % — on REND 5 points d'air par
        // seconde pendant que la jauge draine (drain vanilla : 20/s → net 15/s,
        // soit ×1,33 de durée). Simple, serveur, aucune mixin. Ne s'applique que
        // dans les mondes-mer Harbor (seul périmètre où Pressure tourne).
        if (lungsLv >= Lab.MAX_LEVEL && pl.getAir() > 0 && pl.getAir() < pl.getMaxAir()) {
            pl.setAir(Math.min(pl.getMaxAir(), pl.getAir() + 5));
        }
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

    /** dernier (profondeur, danger) envoyé par joueur — dédup réseau. */
    private static final java.util.Map<java.util.UUID, Long> LAST_SENT = new java.util.HashMap<>();

    private static void send(ServerPlayerEntity pl, int depth, int danger) {
        // PERF : un paquet par joueur en mer et par seconde, alors que le couple
        // (profondeur, danger) est stable la plupart du temps. Même patron de
        // déduplication que Cargo / ScoreboardHud.
        long packed = ((long) depth << 8) | (danger & 0xFF);
        Long prev = LAST_SENT.get(pl.getUuid());
        if (prev != null && prev == packed) return;
        LAST_SENT.put(pl.getUuid(), packed);
        ServerPlayNetworking.send(pl, new PressurePayload(depth, danger));
    }
}
