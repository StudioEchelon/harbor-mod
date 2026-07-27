package gg.echelon.harbor.item;

import gg.echelon.harbor.game.NetTrap;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.particle.DustParticleEffect;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import org.joml.Vector3f;

/**
 * FUSIL À POMPE À FILET — deux bouches, un seul chien.
 *
 * <ul>
 *   <li><b>Tir principal</b> (clic droit) : profil pompe hérité de
 *       {@link PirateGunItem}, un cran au-dessus de l'espingole (10 plombs,
 *       un poil plus loin et plus fort, chargeur plus court).</li>
 *   <li><b>Filet</b> (SNEAK + clic droit — même geste que le tir, choisi car le
 *       schéma PirateGunItem réserve déjà clic gauche = viser / R = recharger) :
 *       tire un FILET hitscan qui immobilise la première cible touchée ~3 s
 *       ({@link NetTrap} : vélocité clouée + Slowness VI + pas de saut, fils
 *       blancs). Munition : 4 ficelles par filet, cooldown 12 s (NBT, séparé du
 *       cooldown de tir).</li>
 * </ul>
 */
public class NetShotgunItem extends PirateGunItem {

    /** cooldown du filet : 12 s. */
    public static final int NET_COOLDOWN_TICKS = 240;
    /** durée d'immobilisation : ~3 s. */
    public static final int NET_TRAP_TICKS = 60;
    /** munition du filet : 4 ficelles. */
    public static final int NET_STRING_COST = 4;
    /** portée du filet (blocs). */
    public static final double NET_RANGE = 18;

    private static final DustParticleEffect THREAD =
            new DustParticleEffect(new Vector3f(0.95f, 0.93f, 0.88f), 1.0f);

    public NetShotgunItem(Settings settings, int pellets, float spreadDeg, double range,
                          float damage, int cooldown, float recoil, boolean boom,
                          int magSize, int reloadTicks) {
        super(settings, pellets, spreadDeg, range, damage, cooldown, recoil, boom,
                magSize, reloadTicks);
    }

    // NBT du filet — les helpers du parent sont privés, mêmes clés CUSTOM_DATA.
    private static NbtCompound nbt(ItemStack stack) {
        var data = stack.get(DataComponentTypes.CUSTOM_DATA);
        return data != null ? data.copyNbt() : new NbtCompound();
    }

    private static void saveNbt(ItemStack stack, NbtCompound n) {
        stack.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(n));
    }

    /** ficelles disponibles dans l'inventaire. */
    private static int stringCount(PlayerEntity user) {
        int total = 0;
        for (int i = 0; i < user.getInventory().size(); i++) {
            var s = user.getInventory().getStack(i);
            if (s.isOf(Items.STRING)) total += s.getCount();
        }
        return total;
    }

    private static void consumeString(PlayerEntity user, int count) {
        for (int i = 0; i < user.getInventory().size() && count > 0; i++) {
            var s = user.getInventory().getStack(i);
            if (s.isOf(Items.STRING)) {
                int take = Math.min(count, s.getCount());
                s.decrement(take);
                count -= take;
            }
        }
    }

    /** SNEAK + clic droit = filet ; sinon le profil pompe du parent. */
    @Override
    public void fire(ServerWorld sw, PlayerEntity user, boolean ads) {
        if (user.isSneaking()) {
            fireNet(sw, user);
            return;
        }
        super.fire(sw, user, ads);
    }

    /** tir de FILET : hitscan simple, immobilise la première cible vivante. */
    private void fireNet(ServerWorld sw, PlayerEntity user) {
        if (user.getItemCooldownManager().isCoolingDown(this)) return;
        var stack = user.getMainHandStack();
        var n = nbt(stack);
        long now = sw.getTime();
        if (n.getLong("reload_until") > now) return;   // en pleine recharge

        long netUntil = n.getLong("net_until");
        if (netUntil > now) {
            user.sendMessage(Text.literal("§7🕸 Filet dans §f"
                    + ((netUntil - now) / 20 + 1) + " s"), true);
            user.getItemCooldownManager().set(this, 10);   // anti-spam du message
            return;
        }
        if (!user.isCreative() && stringCount(user) < NET_STRING_COST) {
            sw.playSound(null, user.getBlockPos(), SoundEvents.BLOCK_DISPENSER_FAIL,
                    SoundCategory.PLAYERS, 0.8f, 1.3f);
            user.sendMessage(Text.literal("§c✕ Filet : il faut §f" + NET_STRING_COST
                    + " ficelles"), true);
            user.getItemCooldownManager().set(this, 10);
            return;
        }
        if (!user.isCreative()) consumeString(user, NET_STRING_COST);
        n.putLong("net_until", now + NET_COOLDOWN_TICKS);
        saveNbt(stack, n);
        user.getItemCooldownManager().set(this, 20);   // temps de pompe (le HUD respire)

        // départ : gros son de toile + souffle
        sw.playSound(null, user.getBlockPos(), SoundEvents.ENTITY_FISHING_BOBBER_THROW,
                SoundCategory.PLAYERS, 1.0f, 0.7f);
        sw.playSound(null, user.getBlockPos(), SoundEvents.ENTITY_FIREWORK_ROCKET_BLAST,
                SoundCategory.PLAYERS, 0.7f, 0.8f);

        Vec3d start = user.getEyePos();
        Vec3d dir = user.getRotationVec(1f);

        // portée coupée par les blocs
        double dist = NET_RANGE;
        var bhit = sw.raycast(new RaycastContext(start, start.add(dir.multiply(NET_RANGE)),
                RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, user));
        if (bhit.getType() != HitResult.Type.MISS) dist = start.distanceTo(bhit.getPos());
        Vec3d end = start.add(dir.multiply(dist));

        // première entité vivante sur le rayon (boîte un peu large : c'est un filet)
        LivingEntity target = null;
        double best = dist;
        for (Entity e : sw.getOtherEntities(user,
                user.getBoundingBox().stretch(dir.multiply(dist)).expand(1.4),
                en -> en instanceof LivingEntity le && le.isAlive())) {
            var hit = e.getBoundingBox().expand(0.45).raycast(start, end);
            if (hit.isPresent()) {
                double d = start.distanceTo(hit.get());
                if (d < best) { best = d; target = (LivingEntity) e; }
            }
        }

        // traînée de fils blancs le long du vol
        Vec3d to = target != null ? target.getPos().add(0, target.getHeight() * 0.5, 0) : end;
        double flight = start.distanceTo(to);
        for (double d = 1.0; d < flight; d += 0.8) {
            Vec3d p = start.add(dir.multiply(d));
            sw.spawnParticles(THREAD, p.x, p.y, p.z, 2, 0.08, 0.08, 0.08, 0.0);
        }

        if (target != null) {
            NetTrap.trap(sw, target, NET_TRAP_TICKS);
        } else {
            sw.spawnParticles(THREAD, end.x, end.y, end.z, 12, 0.4, 0.4, 0.4, 0.02);
            sw.playSound(null, net.minecraft.util.math.BlockPos.ofFloored(end),
                    SoundEvents.BLOCK_WOOL_HIT, SoundCategory.PLAYERS, 0.8f, 0.9f);
        }

        // léger recul (moins qu'un coup de pompe)
        user.addVelocity(-dir.x * 0.15, 0.04, -dir.z * 0.15);
        user.velocityModified = true;
    }
}
