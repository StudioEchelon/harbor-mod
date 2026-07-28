package gg.echelon.harbor.game;

import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.entity.ZirconBoltEntity;
import gg.echelon.harbor.network.ZirconBeamPayload;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.*;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.TypedActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.World;

/**
 * OUTILS / HACHE / ARC / BÂTON EN ZIRCON — suite additive à {@link ZirconWeapons}
 * et {@link ZirconElement} (bascule de thème feu/glace/magie). Même matériau
 * ({@link ZirconWeapons#material()}, 860 durabilité, réparé au lingot de
 * zircon). Ne touche pas {@code HarborBlocks.java} ni {@code Zircon.java}.
 *
 * <ul>
 *   <li><b>Pioche / Hache / Pelle</b> — stats vanilla-zircon standard. Sur un
 *       coup (mêlée), thème feu → enflamme 3 s, glace → Lenteur I 3 s.</li>
 *   <li><b>Hache</b> — capacité active : clic-droit SIMPLE (sans sneak, le sneak
 *       étant déjà pris par la bascule de thème) = coup tournoyant (3 blocs
 *       devant, dégâts de base de la hache), cooldown 60 ticks (3 s).</li>
 *   <li><b>Arc</b> ({@code zircon_bow}) — un seul item, comportement selon le
 *       thème NBT du bow lui-même. <b>Simplification</b> : pas de charge vanilla
 *       (pas de {@code BowItem}/flèche vanilla) — clic-droit = tir instantané
 *       sous cooldown, projectile {@link ZirconBoltEntity}.</li>
 *   <li><b>Bâton</b> ({@code zircon_staff}) — nécessite du zircon en inventaire.
 *       Clic simple = incantation (selon thème du bâton) ; SNEAK+clic = bascule
 *       de thème (intercepté par {@link ZirconElement} AVANT ce {@code use()}).
 *       Trois incantations DISTINCTES : feu = boule de feu, glace = éclat de
 *       glace (deux projectiles {@link ZirconBoltEntity}), magie = <b>RAYON</b>
 *       — un hitscan instantané, perçant par construction (il ne s'arrête qu'au
 *       premier bloc plein) et réellement DESSINÉ chez les clients proches via
 *       {@link ZirconBeamPayload} ; un hitscan n'a aucune entité à rendre, donc
 *       sans ce paquet il n'y aurait rien à voir.</li>
 * </ul>
 */
public final class ZirconGear {

    private ZirconGear() {}

    public static Item ZIRCON_PICKAXE, ZIRCON_AXE, ZIRCON_SHOVEL, ZIRCON_BOW, ZIRCON_STAFF;

    private static final int AXE_SPIN_COOLDOWN = 60;   // 3 s
    private static final float AXE_SPIN_RANGE = 3.0f;

    private static final int BOW_COOLDOWN = 20;        // 1 s
    private static final int STAFF_COOLDOWN_FIRE_ICE = 40;  // 2 s
    private static final int STAFF_COOLDOWN_MAGIC = 100;    // 5 s

    public static void init() {
        PayloadTypeRegistry.playS2C().register(ZirconBeamPayload.ID, ZirconBeamPayload.CODEC);

        ToolMaterial mat = ZirconWeapons.material();

        ZIRCON_PICKAXE = register("zircon_pickaxe", new PickaxeItem(mat,
                new Item.Settings().attributeModifiers(
                        PickaxeItem.createAttributeModifiers(mat, 1.0f, -2.8f))));
        ZIRCON_SHOVEL = register("zircon_shovel", new ShovelItem(mat,
                new Item.Settings().attributeModifiers(
                        ShovelItem.createAttributeModifiers(mat, 1.5f, -3.0f))));
        ZIRCON_AXE = register("zircon_axe", new ZirconAxeItem(mat,
                new Item.Settings().attributeModifiers(
                        AxeItem.createAttributeModifiers(mat, 7.0f, -3.1f))));
        ZIRCON_BOW = register("zircon_bow", new ZirconBowItem(new Item.Settings().maxCount(1)));
        ZIRCON_STAFF = register("zircon_staff", new ZirconStaffItem(new Item.Settings().maxCount(1)));

        ItemGroupEvents.modifyEntriesEvent(RegistryKey.of(RegistryKeys.ITEM_GROUP,
                Identifier.of(Harbor.MOD_ID, "harbor"))).register(entries -> {
            entries.add(ZIRCON_PICKAXE);
            entries.add(ZIRCON_AXE);
            entries.add(ZIRCON_SHOVEL);
            entries.add(ZIRCON_BOW);
            entries.add(ZIRCON_STAFF);
        });

        ZirconElement.registerThemed(ZIRCON_PICKAXE);
        ZirconElement.registerThemed(ZIRCON_AXE);
        ZirconElement.registerThemed(ZIRCON_SHOVEL);
        ZirconElement.registerThemed(ZIRCON_BOW);
        ZirconElement.registerThemed(ZIRCON_STAFF);

        // ── feu/glace au corps-à-corps pour pioche/hache/pelle (comme les armes) ──
        ServerLivingEntityEvents.AFTER_DAMAGE.register((victim, source, base, taken, blocked) -> {
            if (blocked || taken <= 0f) return;
            if (!(source.getAttacker() instanceof ServerPlayerEntity attacker)
                    || source.getSource() != attacker) return;
            ItemStack heldStack = attacker.getMainHandStack();
            Item held = heldStack.getItem();
            if (held != ZIRCON_PICKAXE && held != ZIRCON_AXE && held != ZIRCON_SHOVEL) return;
            switch (ZirconElement.get(heldStack)) {
                case FIRE -> victim.setOnFireFor(3);
                case ICE -> victim.addStatusEffect(new StatusEffectInstance(StatusEffects.SLOWNESS, 60, 0));
                case MAGIC -> { /* rien au corps-à-corps */ }
            }
        });
    }

    private static Item register(String id, Item item) {
        return Registry.register(Registries.ITEM, Identifier.of(Harbor.MOD_ID, id), item);
    }

    // ── HACHE : capacité active « coup tournoyant » ─────────────────────
    private static final class ZirconAxeItem extends AxeItem {
        ZirconAxeItem(ToolMaterial mat, Item.Settings settings) { super(mat, settings); }

        @Override
        public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
            ItemStack stack = user.getStackInHand(hand);
            // sneak+clic est déjà pris par ZirconElement (bascule de thème) : la capacité
            // active de la hache se déclenche donc au clic-droit SIMPLE, sans sneak.
            if (user.isSneaking()) return TypedActionResult.pass(stack);
            if (world.isClient) return TypedActionResult.success(stack);
            if (user.getItemCooldownManager().isCoolingDown(this)) return TypedActionResult.fail(stack);

            ServerWorld sw = (ServerWorld) world;
            Vec3d look = user.getRotationVec(1.0f);
            Box box = user.getBoundingBox().expand(AXE_SPIN_RANGE);
            float dmg = ZirconWeapons.material().getAttackDamage() + 3.0f; // dégâts de base hache
            int hits = 0;
            for (LivingEntity target : sw.getEntitiesByClass(LivingEntity.class, box,
                    e -> e != user && e.isAlive())) {
                Vec3d toTarget = target.getPos().subtract(user.getPos()).normalize();
                if (look.dotProduct(toTarget) < 0.15) continue; // à peu près devant
                target.damage(sw.getDamageSources().playerAttack((ServerPlayerEntity) user), dmg);
                hits++;
            }
            user.getItemCooldownManager().set(this, AXE_SPIN_COOLDOWN);
            sw.playSound(null, user.getBlockPos(), SoundEvents.ITEM_TRIDENT_RETURN,
                    SoundCategory.PLAYERS, 1.0f, 0.7f);
            user.sendMessage(Text.literal("§6Coup tournoyant§7 — " + hits + " cible(s)"), true);
            return TypedActionResult.success(stack);
        }
    }

    // ── ARC : tir instantané thémé (simplifié, pas de charge vanilla) ──
    private static final class ZirconBowItem extends Item {
        ZirconBowItem(Item.Settings settings) { super(settings); }

        @Override
        public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
            ItemStack stack = user.getStackInHand(hand);
            if (user.isSneaking()) return TypedActionResult.pass(stack); // laisse ZirconElement basculer le thème
            if (world.isClient) return TypedActionResult.success(stack);
            if (user.getItemCooldownManager().isCoolingDown(this)) return TypedActionResult.fail(stack);

            ZirconElement.El el = ZirconElement.get(stack);
            float dmg; int pierce;
            switch (el) {
                case FIRE -> { dmg = 5.0f; pierce = 0; }
                case ICE -> { dmg = 4.0f; pierce = 0; }
                default -> { dmg = 6.0f; pierce = 2; } // magie : perce
            }
            shoot(world, user, el, dmg, pierce, 1.8f);
            user.getItemCooldownManager().set(this, BOW_COOLDOWN);
            return TypedActionResult.success(stack);
        }
    }

    // ── BÂTON : incantation thémée, nécessite du zircon en inventaire ──
    private static final class ZirconStaffItem extends Item {
        ZirconStaffItem(Item.Settings settings) { super(settings); }

        @Override
        public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
            ItemStack stack = user.getStackInHand(hand);
            if (user.isSneaking()) return TypedActionResult.pass(stack); // bascule de thème (ZirconElement)
            if (world.isClient) return TypedActionResult.success(stack);

            if (user.getInventory().count(HarborBlocks.ZIRCON_INGOT) <= 0) {
                user.sendMessage(Text.literal("§7Le bâton a besoin de zircon en inventaire."), true);
                return TypedActionResult.fail(stack);
            }
            if (user.getItemCooldownManager().isCoolingDown(this)) return TypedActionResult.fail(stack);

            ZirconElement.El el = ZirconElement.get(stack);
            switch (el) {
                // FEU : boule de feu ── GLACE : éclat de glace (projectiles)
                case FIRE -> {
                    shoot(world, user, el, 6.0f, 0, 1.4f);
                    user.getItemCooldownManager().set(this, STAFF_COOLDOWN_FIRE_ICE);
                }
                case ICE -> {
                    shoot(world, user, el, 5.0f, 0, 1.4f);
                    user.getItemCooldownManager().set(this, STAFF_COOLDOWN_FIRE_ICE);
                }
                // MAGIE : le RAYON — pas un projectile, un trait instantané qui
                // traverse tout ce qu'il rencontre jusqu'au premier bloc plein.
                default -> {
                    castBeam((ServerWorld) world, user, el);
                    user.getItemCooldownManager().set(this, STAFF_COOLDOWN_MAGIC);
                }
            }
            return TypedActionResult.success(stack);
        }
    }

    // ── LE RAYON (thème magie du bâton) ─────────────────────────────────

    /** portée du rayon, en blocs. */
    private static final double BEAM_RANGE = 26.0;
    /** rayon du cylindre de touche autour du trait. */
    private static final double BEAM_WIDTH = 0.85;
    /** dégâts infligés à CHAQUE cible traversée. */
    private static final float BEAM_DAMAGE = 8.0f;

    /**
     * RAYON — hitscan : on lance un raycast de bloc pour trouver où le trait
     * s'arrête, puis on frappe TOUTES les entités vivantes dont le centre est à
     * moins de {@link #BEAM_WIDTH} du segment (donc perçant par construction :
     * la première cible n'arrête pas le trait). Le visuel est poussé aux clients
     * qui suivent le tireur — un hitscan n'a aucune entité à rendre.
     */
    private static void castBeam(ServerWorld sw, PlayerEntity user, ZirconElement.El el) {
        Vec3d from = user.getEyePos();
        Vec3d look = user.getRotationVec(1.0f);
        Vec3d far = from.add(look.multiply(BEAM_RANGE));

        BlockHitResult hit = sw.raycast(new RaycastContext(from, far,
                RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, user));
        Vec3d to = hit.getType() == HitResult.Type.MISS ? far : hit.getPos();

        double len = to.subtract(from).length();
        int hits = 0;
        if (len > 0.1) {
            Box sweep = new Box(from, to).expand(BEAM_WIDTH + 0.5);
            for (LivingEntity target : sw.getEntitiesByClass(LivingEntity.class, sweep,
                    e -> e != user && e.isAlive())) {
                if (distanceToSegment(target.getBoundingBox().getCenter(), from, to)
                        > BEAM_WIDTH + target.getWidth() * 0.5) continue;
                target.timeUntilRegen = 0;   // le rayon ne se fait pas manger par l'i-frame
                if (user instanceof ServerPlayerEntity sp) {
                    target.damage(sw.getDamageSources().playerAttack(sp), BEAM_DAMAGE);
                } else {
                    target.damage(sw.getDamageSources().magic(), BEAM_DAMAGE);
                }
                hits++;
            }
        }

        // traînée de particules le long du trait (visible même hors portée du paquet)
        for (double d = 0.5; d < len; d += 0.7) {
            Vec3d p = from.add(look.multiply(d));
            sw.spawnParticles(ParticleTypes.END_ROD, p.x, p.y, p.z, 1, 0.02, 0.02, 0.02, 0.0);
        }

        ZirconBeamPayload payload = new ZirconBeamPayload(from.x, from.y, from.z,
                to.x, to.y, to.z, el.ordinal());
        for (ServerPlayerEntity pl : PlayerLookup.tracking(user)) {
            ServerPlayNetworking.send(pl, payload);
        }
        if (user instanceof ServerPlayerEntity sp) {
            ServerPlayNetworking.send(sp, payload);      // le tireur ne se « suit » pas lui-même
            sp.sendMessage(Text.literal("§d✦ Rayon§7 — " + hits + " cible(s) transpercée(s)"), true);
        }
        sw.playSound(null, user.getBlockPos(), SoundEvents.ENTITY_ILLUSIONER_CAST_SPELL,
                SoundCategory.PLAYERS, 0.9f, 1.4f);
    }

    /** distance d'un point au SEGMENT [a,b] (pas à la droite). */
    private static double distanceToSegment(Vec3d p, Vec3d a, Vec3d b) {
        Vec3d ab = b.subtract(a);
        double l2 = ab.lengthSquared();
        if (l2 < 1e-6) return p.distanceTo(a);
        double t = Math.max(0, Math.min(1, p.subtract(a).dotProduct(ab) / l2));
        return p.distanceTo(a.add(ab.multiply(t)));
    }

    /** émet un {@link ZirconBoltEntity} depuis le regard du joueur. */
    private static void shoot(World world, PlayerEntity user, ZirconElement.El el,
                              float dmg, int pierce, float speed) {
        ServerWorld sw = (ServerWorld) world;
        ZirconBoltEntity bolt = new ZirconBoltEntity(world, user, el, dmg, pierce);
        Vec3d look = user.getRotationVec(1.0f);
        bolt.setPosition(user.getX(), user.getEyeY() - 0.1, user.getZ());
        bolt.setVelocity(look.x, look.y, look.z, speed, 0.0f);
        sw.spawnEntity(bolt);
        sw.playSound(null, user.getBlockPos(), SoundEvents.ENTITY_ARROW_SHOOT,
                SoundCategory.PLAYERS, 0.7f, el == ZirconElement.El.MAGIC ? 1.6f : 1.0f);
    }
}
