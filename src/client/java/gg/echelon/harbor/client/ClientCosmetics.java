package gg.echelon.harbor.client;

import gg.echelon.harbor.game.Cosmetics;
import gg.echelon.harbor.network.CosmeticEquipPayload;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Miroir CLIENT des cosmétiques équipés de chaque joueur (poussé par
 * {@link CosmeticEquipPayload}). Lu par le rendu : {@code HatFeature} pour les
 * chapeaux/capes, et le renderer du radeau pour les effets (particule/drapeau/
 * teinte) via le propriétaire du radeau. Gabarit : la map UUID des emotes.
 */
public final class ClientCosmetics {

    /** UUID joueur → ids équipés par slot (indexé sur Cosmetics.Slot.ordinal). */
    private static final Map<UUID, String[]> EQUIPPED = new HashMap<>();

    private ClientCosmetics() {}

    public static void update(CosmeticEquipPayload p) {
        EQUIPPED.put(p.player(), p.equipped());
    }

    /** id équipé d'un joueur pour un slot donné, ou null. */
    public static String slot(UUID player, Cosmetics.Slot slot) {
        if (player == null) return null;
        String[] eq = EQUIPPED.get(player);
        if (eq == null || slot.ordinal() >= eq.length) return null;
        return eq[slot.ordinal()];
    }

    /** cosmétique équipé (résolu depuis le catalogue) ou null. */
    public static Cosmetics.Cosmetic equipped(UUID player, Cosmetics.Slot slot) {
        return Cosmetics.byId(slot(player, slot));
    }

    /**
     * SILLAGE COLORÉ : émet quelques poussières teintées derrière le radeau si
     * son propriétaire a équipé un effet de particules. Appelé depuis le
     * renderer du radeau (throttle léger pour ne pas noyer la scène).
     */
    public static void raftParticles(gg.echelon.harbor.entity.RaftEntity e, UUID owner) {
        Cosmetics.Cosmetic fx = equipped(owner, Cosmetics.Slot.RAFT_PARTICLE);
        if (fx == null) return;
        var world = e.getWorld();
        if (world == null) return;
        var rnd = world.random;
        if (rnd.nextInt(3) != 0) return;                 // ~1 frame sur 3
        int col = fx.color();
        org.joml.Vector3f rgb = new org.joml.Vector3f(
                ((col >> 16) & 0xFF) / 255f, ((col >> 8) & 0xFF) / 255f, (col & 0xFF) / 255f);
        var dust = new net.minecraft.particle.DustParticleEffect(rgb, 1.1f);
        for (int i = 0; i < 2; i++) {
            double ox = (rnd.nextDouble() - 0.5) * 2.4;
            double oz = (rnd.nextDouble() - 0.5) * 2.4;
            world.addParticle(dust, e.getX() + ox, e.getY() + 0.15 + rnd.nextDouble() * 0.2,
                    e.getZ() + oz, 0, 0.01, 0);
        }
    }
}
