package gg.echelon.harbor.item;

import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.World;

import java.util.function.Supplier;

/**
 * Armes à poudre pirates : hitscan à plombs. Boum, fumée, recul, et les i-frames
 * sont reset avant chaque plomb (leçon Don Shot : sinon 1 seul plomb compte).
 *
 * Schéma de contrôle : CLIC GAUCHE = viser (maintien, ADS), CLIC DROIT = tirer,
 * R = recharger. La recharge CONSOMME des munitions de l'inventaire
 * ({@link #ammoItem}) — plus de reload infini. Chargeur vide = clic sec.
 *
 * Réglages par archétype via les fluents {@link #withAds} (précision épaulée +
 * zoom FOV) et {@link #withBurst} (rafale de N coups).
 */
public class PirateGunItem extends Item {

    private final int pellets;
    private final float spreadDeg;
    private final double range;
    private final float damage;
    private final int cooldown;
    private final float recoil;
    private final boolean boom;   // tromblon : gros son + gros nuage
    private final int magSize;
    private final int reloadTicks;

    /** facteur de spread en visée (0.45 = cône resserré à 45 %). */
    private float adsSpreadFactor = 0.45f;
    /** réduction de FOV à fond d'ADS (0.30 = zoom à 70 % du FOV). */
    private float adsZoom = 0.30f;
    /** rafale : nombre de coups par pression (1 = tir simple). */
    private int burst = 1;
    /** ticks entre deux coups d'une rafale. */
    private int burstDelay = 2;
    /** type de munition consommé au reload (Supplier : ordre d'enregistrement libre). */
    private Supplier<Item> ammoItem = () -> null;

    public PirateGunItem(Settings settings, int pellets, float spreadDeg, double range,
                         float damage, int cooldown, float recoil, boolean boom,
                         int magSize, int reloadTicks) {
        super(settings);
        this.pellets = pellets;
        this.spreadDeg = spreadDeg;
        this.range = range;
        this.damage = damage;
        this.cooldown = cooldown;
        this.recoil = recoil;
        this.boom = boom;
        this.magSize = magSize;
        this.reloadTicks = reloadTicks;
    }

    /** précision épaulée : facteur de spread en ADS + réduction de FOV (zoom). */
    public PirateGunItem withAds(float spreadFactor, float fovReduction) {
        this.adsSpreadFactor = spreadFactor;
        this.adsZoom = fovReduction;
        return this;
    }

    /** rafale de {@code shots} coups espacés de {@code delayTicks} ticks. */
    public PirateGunItem withBurst(int shots, int delayTicks) {
        this.burst = shots;
        this.burstDelay = delayTicks;
        return this;
    }

    /** munition consommée à la recharge. */
    public PirateGunItem withAmmo(Supplier<Item> ammo) {
        this.ammoItem = ammo;
        return this;
    }

    private static net.minecraft.nbt.NbtCompound nbt(ItemStack stack) {
        var data = stack.get(net.minecraft.component.DataComponentTypes.CUSTOM_DATA);
        return data != null ? data.copyNbt() : new net.minecraft.nbt.NbtCompound();
    }

    private static void saveNbt(ItemStack stack, net.minecraft.nbt.NbtCompound n) {
        stack.set(net.minecraft.component.DataComponentTypes.CUSTOM_DATA,
                net.minecraft.component.type.NbtComponent.of(n));
    }

    private String ammoBar(int ammo) {
        return "§6" + "▮".repeat(ammo) + "§8" + "▯".repeat(Math.max(0, magSize - ammo));
    }

    /** munitions du bon type dispo dans l'inventaire du joueur. */
    private int reserve(PlayerEntity user) {
        Item ammo = ammoItem.get();
        if (ammo == null) return 0;
        int total = 0;
        for (int i = 0; i < user.getInventory().size(); i++) {
            var s = user.getInventory().getStack(i);
            if (s.getItem() == ammo) total += s.getCount();
        }
        return total;
    }

    /** retire {@code count} munitions de l'inventaire. */
    private void consumeAmmo(PlayerEntity user, int count) {
        Item ammo = ammoItem.get();
        for (int i = 0; i < user.getInventory().size() && count > 0; i++) {
            var s = user.getInventory().getStack(i);
            if (s.getItem() == ammo) {
                int take = Math.min(count, s.getCount());
                s.decrement(take);
                count -= take;
            }
        }
    }

    /** recharge (touche R) : consomme des munitions de l'inventaire. */
    public void reload(ServerWorld sw, PlayerEntity user) {
        var stack = user.getMainHandStack();
        var n = nbt(stack);
        long now = sw.getTime();
        int ammo = n.contains("ammo") ? n.getInt("ammo") : 0;
        if (ammo >= magSize || n.getLong("reload_until") > now) return;
        int need = magSize - ammo;
        int have = reserve(user);
        if (have <= 0 && !user.isCreative()) {
            sw.playSound(null, user.getBlockPos(), SoundEvents.BLOCK_DISPENSER_FAIL,
                    SoundCategory.PLAYERS, 0.7f, 1.4f);
            user.sendMessage(net.minecraft.text.Text.literal("§c✕ Aucune munition (fer + poudre au craft)"), true);
            return;
        }
        int loading = user.isCreative() ? need : Math.min(need, have);
        if (!user.isCreative()) consumeAmmo(user, loading);
        n.putLong("reload_until", now + reloadTicks);
        n.putLong("reload_total", reloadTicks);
        n.putInt("reload_amount", loading);
        n.remove("burst_left");
        saveNbt(stack, n);
        sw.playSound(null, user.getBlockPos(), SoundEvents.ITEM_CROSSBOW_LOADING_START.value(),
                SoundCategory.PLAYERS, 0.9f, 0.9f);
        user.sendMessage(net.minecraft.text.Text.literal("§7⟳ Recharge…"), true);
    }

    @Override
    public void inventoryTick(ItemStack stack, World world,
                              net.minecraft.entity.Entity holder, int slot, boolean selected) {
        if (world.isClient) return;
        var n = nbt(stack);
        boolean dirty = false;

        long ru = n.getLong("reload_until");
        if (ru > 0 && world.getTime() >= ru) {
            int ammo = n.contains("ammo") ? n.getInt("ammo") : 0;
            int loaded = n.contains("reload_amount") ? n.getInt("reload_amount") : magSize;
            n.putInt("ammo", Math.min(magSize, ammo + loaded));
            n.remove("reload_until");
            n.remove("reload_total");
            n.remove("reload_amount");
            dirty = true;
            world.playSound(null, holder.getBlockPos(), SoundEvents.ITEM_CROSSBOW_LOADING_END.value(),
                    SoundCategory.PLAYERS, 0.8f, 1.2f);
            if (holder instanceof PlayerEntity pl2) {
                pl2.sendMessage(net.minecraft.text.Text.literal(ammoBar(n.getInt("ammo")) + " §aPrêt !"), true);
            }
        }

        // suite de rafale (l'arme doit rester en main principale)
        int bl = n.getInt("burst_left");
        if (bl > 0 && world.getTime() >= n.getLong("burst_next")
                && world instanceof ServerWorld sw && holder instanceof PlayerEntity pl
                && selected && pl.getMainHandStack() == stack) {
            n.putInt("burst_left", bl - 1);
            n.putLong("burst_next", world.getTime() + burstDelay);
            saveNbt(stack, n);
            shootOnce(sw, pl, stack, n.getBoolean("burst_ads"));
            return;   // shootOnce a déjà sauvé le NBT
        } else if (bl > 0 && (!selected || !(holder instanceof PlayerEntity))) {
            n.remove("burst_left");
            dirty = true;
        }

        if (dirty) saveNbt(stack, n);
    }

    // lecture pour le feel client (tracers/flash — GunFx, HUD, FOV)
    public int pellets() { return pellets; }
    public float spreadDeg() { return spreadDeg; }
    public double range() { return range; }
    public boolean isBoom() { return boom; }
    public int magSize() { return magSize; }
    public float adsZoom() { return adsZoom; }
    public Item ammo() { return ammoItem.get(); }
    public float damage() { return damage; }
    public int cooldownTicks() { return cooldown; }
    public int reloadTicks() { return reloadTicks; }
    public int burstCount() { return burst; }
    public float adsSpreadFactor() { return adsSpreadFactor; }

    /** munitions restantes dans le chargeur (lecture tooltip/HUD). */
    public static int loadedAmmo(ItemStack stack) {
        return nbt(stack).getInt("ammo");
    }

    /** tir serveur (déclenché par FirePayload — clic droit).
     *  ads = visée épaulée (clic gauche maintenu) : cône de spread resserré. */
    public void fire(ServerWorld sw, PlayerEntity user, boolean ads) {
        if (user.getItemCooldownManager().isCoolingDown(this)) return;

        var stack = user.getMainHandStack();
        var n = nbt(stack);
        if (n.getLong("reload_until") > sw.getTime()) return;   // en pleine recharge
        if (n.getInt("burst_left") > 0) return;                 // rafale en cours
        int ammo = n.contains("ammo") ? n.getInt("ammo") : 0;
        if (ammo <= 0) {
            // clic sec — plus de munitions dans le chargeur
            sw.playSound(null, user.getBlockPos(), SoundEvents.BLOCK_DISPENSER_FAIL,
                    SoundCategory.PLAYERS, 0.8f, 1.3f);
            user.sendMessage(net.minecraft.text.Text.literal("§c✕ Vide — R pour recharger"), true);
            user.getItemCooldownManager().set(this, 8);
            return;
        }

        // amorce de rafale : les coups suivants partent depuis inventoryTick
        if (burst > 1) {
            n.putInt("burst_left", burst - 1);
            n.putLong("burst_next", sw.getTime() + burstDelay);
            n.putBoolean("burst_ads", ads);
            saveNbt(stack, n);
        }
        user.getItemCooldownManager().set(this, cooldown);
        shootOnce(sw, user, stack, ads);
    }

    /** un coup : consomme 1 munition du chargeur, plombs, fx, recul. */
    private void shootOnce(ServerWorld sw, PlayerEntity user, ItemStack stack, boolean ads) {
        World world = sw;
        var n = nbt(stack);
        int ammo = n.contains("ammo") ? n.getInt("ammo") : 0;
        if (ammo <= 0) { n.remove("burst_left"); saveNbt(stack, n); return; }
        n.putInt("ammo", ammo - 1);
        saveNbt(stack, n);
        user.sendMessage(net.minecraft.text.Text.literal(ammoBar(ammo - 1)), true);

        Vec3d start = user.getEyePos();
        Vec3d look = user.getRotationVec(1f);

        // gueule du canon : flash + nuage de poudre noire
        Vec3d muzzle = start.add(look.multiply(1.1)).add(0, -0.15, 0);
        sw.spawnParticles(ParticleTypes.FLAME, muzzle.x, muzzle.y, muzzle.z, 4, 0.06, 0.06, 0.06, 0.03);
        sw.spawnParticles(ParticleTypes.LARGE_SMOKE, muzzle.x, muzzle.y, muzzle.z,
                boom ? 14 : 5, 0.15, 0.15, 0.15, 0.02);
        world.playSound(null, user.getBlockPos(),
                boom ? SoundEvents.ENTITY_GENERIC_EXPLODE.value() : SoundEvents.ENTITY_FIREWORK_ROCKET_BLAST,
                SoundCategory.PLAYERS, boom ? 0.8f : 0.9f, boom ? 1.5f : 1.15f);

        float effSpread = ads ? spreadDeg * adsSpreadFactor : spreadDeg;   // ADS = cône resserré
        for (int i = 0; i < pellets; i++) {
            Vec3d dir = look;
            if (effSpread > 0) {
                double s = Math.toRadians(effSpread);
                dir = look.add((world.random.nextDouble() - 0.5) * s * 2,
                        (world.random.nextDouble() - 0.5) * s * 2,
                        (world.random.nextDouble() - 0.5) * s * 2).normalize();
            }
            // portée coupée par les blocs
            double dist = range;
            var bhit = world.raycast(new RaycastContext(start, start.add(dir.multiply(range)),
                    RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, user));
            if (bhit.getType() != HitResult.Type.MISS) dist = start.distanceTo(bhit.getPos());
            Vec3d end = start.add(dir.multiply(dist));

            LivingEntity target = null;
            double best = dist;
            for (Entity e : world.getOtherEntities(user, user.getBoundingBox().stretch(dir.multiply(dist)).expand(1.2),
                    en -> en instanceof LivingEntity le && le.isAlive())) {
                var hit = e.getBoundingBox().expand(0.25).raycast(start, end);
                if (hit.isPresent()) {
                    double d = start.distanceTo(hit.get());
                    if (d < best) { best = d; target = (LivingEntity) e; }
                }
            }
            if (target != null) {
                target.timeUntilRegen = 0;   // chaque plomb compte
                target.damage(world.getDamageSources().playerAttack(user), damage);
                Vec3d kb = dir.multiply(boom ? 0.35 : 0.2);
                target.addVelocity(kb.x, 0.08, kb.z);
                target.velocityModified = true;
                sw.spawnParticles(ParticleTypes.CRIT, target.getX(), target.getBodyY(0.6), target.getZ(),
                        4, 0.2, 0.2, 0.2, 0.05);
            } else if (i == 0) {
                sw.spawnParticles(ParticleTypes.POOF, end.x, end.y, end.z, 3, 0.1, 0.1, 0.1, 0.02);
            }
        }

        // recul
        user.addVelocity(-look.x * recoil, 0.06, -look.z * recoil);
        user.velocityModified = true;
    }
}
