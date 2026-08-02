package gg.echelon.harbor.game;

import gg.echelon.harbor.Harbor;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.attribute.EntityAttributeModifier;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * ANNEAUX DE LA HAUTE MER — un SEUL découpage de distance pour tout le jeu.
 *
 * <p>Le radeau est au centre du monde privé ({@code ~0,0}). Plus on s'en
 * éloigne, plus l'anneau monte : la mer devient dangereuse, et c'est ce qui
 * donne une raison d'agrandir sa bordure plutôt que de la subir.</p>
 *
 * <p><b>Point de conception :</b> les barils, les mobs custom et la minimap
 * doivent tous lire {@link #ring(ServerWorld, double, double)} et rien d'autre.
 * Deux systèmes de distance concurrents désynchroniseraient la difficulté et la
 * récompense — l'océan deviendrait incohérent (loin et pauvre, ou proche et
 * mortel). Un seul barème, plusieurs tables branchées dessus.</p>
 */
public final class OceanRings {

    /** nombre d'anneaux, 0 (le radeau) à 9 (la mer noire). */
    public static final int RINGS = 10;

    /** largeur d'un anneau, en blocs. Anneau 0 = le radeau et ses abords. */
    public static final int STEP = 140;

    public static final String[] NAMES = {
            "Abords du radeau", "Eaux calmes", "Grand large", "Courants froids",
            "Mer creuse", "Fosse claire", "Fosse sombre", "Abysses",
            "Gouffre", "Mer noire",
    };

    /** identifiants des modificateurs, pour ne jamais les empiler deux fois. */
    private static final Identifier ID_HP = Identifier.of(Harbor.MOD_ID, "ring_hp");
    private static final Identifier ID_DMG = Identifier.of(Harbor.MOD_ID, "ring_dmg");
    private static final Identifier ID_SPD = Identifier.of(Harbor.MOD_ID, "ring_speed");

    /** dernier anneau annoncé à chaque joueur (évite de spammer à la frontière). */
    private static final Map<UUID, Integer> LAST = new HashMap<>();

    private OceanRings() {}

    // ── lecture ───────────────────────────────────────────────────────────

    /**
     * Anneau d'une position. Rend 0 hors des mondes-radeau : l'échelle n'a de
     * sens que là où le radeau est le centre.
     */
    public static int ring(ServerWorld w, double x, double z) {
        if (Rafts.ownerOf(w) == null) return 0;
        double d = Math.sqrt(x * x + z * z);
        return Math.min(RINGS - 1, (int) (d / STEP));
    }

    public static int ring(Entity e) {
        return e.getWorld() instanceof ServerWorld sw ? ring(sw, e.getX(), e.getZ()) : 0;
    }

    public static String name(int ring) {
        return NAMES[Math.max(0, Math.min(RINGS - 1, ring))];
    }

    /** multiplicateur de danger, 1.0 au radeau → 2.8 à la mer noire. */
    public static float threat(int ring) {
        return 1f + ring * 0.20f;
    }

    // ── cycle de vie ──────────────────────────────────────────────────────

    public static void init() {
        // Un mob est renforcé À SON APPARITION, selon l'anneau où il naît. On
        // ne le réévalue pas ensuite : un mob qui suit le joueur vers le
        // radeau garderait sinon la puissance du large jusqu'au pont.
        ServerEntityEvents.ENTITY_LOAD.register((entity, world) -> {
            if (!(entity instanceof HostileEntity mob)) return;
            int r = ring(world, entity.getX(), entity.getZ());
            if (r <= 0) return;
            apply(mob, r);
        });

        // franchissement d'anneau : annonce discrète, une seule fois
        ServerTickEvents.END_SERVER_TICK.register(srv -> {
            if (srv.getTicks() % 20 != 0) return;
            for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
                if (!(pl.getWorld() instanceof ServerWorld w)) continue;
                if (Rafts.ownerOf(w) == null) { LAST.remove(pl.getUuid()); continue; }
                int r = ring(w, pl.getX(), pl.getZ());
                Integer prev = LAST.put(pl.getUuid(), r);
                if (prev == null || prev == r) continue;
                announce(pl, r, r > prev);
            }
        });
    }

    private static void apply(HostileEntity mob, int ring) {
        float t = threat(ring);
        add(mob, EntityAttributes.GENERIC_MAX_HEALTH, ID_HP, t - 1f);
        add(mob, EntityAttributes.GENERIC_ATTACK_DAMAGE, ID_DMG, (t - 1f) * 0.8);
        // la vitesse monte beaucoup moins vite : un mob deux fois plus rapide
        // est injouable bien avant d'être deux fois plus dangereux.
        add(mob, EntityAttributes.GENERIC_MOVEMENT_SPEED, ID_SPD, (t - 1f) * 0.18);
        mob.setHealth(mob.getMaxHealth());
    }

    private static void add(LivingEntity e,
                            net.minecraft.registry.entry.RegistryEntry<net.minecraft.entity.attribute.EntityAttribute> attr,
                            Identifier id, double amount) {
        var inst = e.getAttributeInstance(attr);
        if (inst == null || inst.getModifier(id) != null) return;
        inst.addPersistentModifier(new EntityAttributeModifier(
                id, amount, EntityAttributeModifier.Operation.ADD_MULTIPLIED_BASE));
    }

    private static void announce(ServerPlayerEntity pl, int ring, boolean outward) {
        String arrow = outward ? "▲" : "▼";
        int color = ring >= 7 ? 0xE0736A : ring >= 4 ? 0xF2B33D : 0x5AE68C;
        Notify.action(pl, Text.literal(arrow + " " + name(ring)
                        + "  ·  danger ×" + String.format(java.util.Locale.ROOT, "%.1f", threat(ring)))
                .styled(s -> s.withColor(color)));
        if (outward && ring >= 4) {
            pl.getWorld().playSound(null, pl.getBlockPos(),
                    SoundEvents.AMBIENT_CAVE.value(), SoundCategory.AMBIENT, 0.5f, 0.6f);
        }
    }
}
