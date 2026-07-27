package gg.echelon.harbor.entity;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.MovementType;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.data.DataTracker;
import net.minecraft.entity.data.TrackedData;
import net.minecraft.entity.data.TrackedDataHandlerRegistry;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.Heightmap;
import net.minecraft.world.World;

/**
 * Débris flottant (boucle du jeu Raft) : caisse / baril / tas d'algues qui
 * dérive avec le courant marin. Coup ou clic droit = ramassé (loot direct).
 * Le harpon peut le TIRER vers soi de loin.
 */
public class DriftEntity extends Entity {

    public static final TrackedData<Byte> VARIANT =
            DataTracker.registerData(DriftEntity.class, TrackedDataHandlerRegistry.BYTE);

    /** courant marin global : déterministe par l'heure du monde (client = serveur, zéro sync). */
    public static Vec3d current(World world) {
        double a = 0.8 + 0.5 * Math.sin(world.getTime() * 0.00025);
        return new Vec3d(Math.cos(a), 0, Math.sin(a));
    }

    // ── bordure du monde-radeau : les débris doivent rester ATTEIGNABLES ──
    // Rafts.applyBorder donne au monde privé une bordure qui DÉMARRE à 50 blocs
    // (soit ±25 autour du raft) et grandit de 4 blocs/heure de jeu jusqu'à 2000.
    // Les rayons de spawn historiques (30-50 blocs en amont + ±16 latéral côté
    // SeaEvents, 30-60 blocs côté OceanEvents) tombaient donc DEHORS pour tout
    // joueur débutant : le débris naissait hors de portée, dérivait et
    // despawnait sans que le joueur puisse jamais le toucher.
    // Ces deux helpers ramènent la zone de spawn — et la dérive — à l'intérieur
    // de la zone réellement accessible. La logique de bordure elle-même n'est
    // PAS touchée : c'est le spawn qui s'adapte, et il grandit tout seul avec la
    // bordure puisqu'il la relit à chaque tirage.

    /** marge de sécurité pour ne pas coller au mur de la bordure. */
    private static final double BORDER_MARGIN = 3.0;

    /**
     * Demi-étendue réellement atteignable par le joueur dans ce monde, ou -1
     * quand la bordure n'est pas contraignante — océan partagé {@code harbor:ocean}
     * et overworld gardent la bordure vanilla (~6e7), aucun clamp ne s'y applique.
     */
    public static double reachableHalf(World world) {
        var b = world.getWorldBorder();
        double size = Math.min(b.getSize(), b.getSizeLerpTarget());
        if (size > 4096) return -1;                       // > BORDER_MAX (2000) : pas une bordure de raft
        return Math.max(10.0, size / 2.0 - BORDER_MARGIN);
    }

    /**
     * Ramène un point de spawn (x, z) dans la zone atteignable autour du raft,
     * en gardant au moins {@code minDist} blocs entre le débris et le joueur
     * (sinon il surgirait sur le pont). Rend {@code null} si les deux contraintes
     * sont inconciliables — l'appelant abandonne ce tirage.
     */
    public static Vec3d clampToReach(World world, double px, double pz,
                                     double x, double z, double minDist) {
        double half = reachableHalf(world);
        if (half < 0) return new Vec3d(x, 0, z);          // pas de bordure serrée : rien à faire
        var b = world.getWorldBorder();
        double cx = b.getCenterX(), cz = b.getCenterZ();
        double nx = MathHelper.clamp(x, cx - half, cx + half);
        double nz = MathHelper.clamp(z, cz - half, cz + half);
        double dx = nx - px, dz = nz - pz;
        double d = Math.sqrt(dx * dx + dz * dz);
        if (d < minDist) {                                 // trop près : on repousse puis on re-clampe
            if (d < 1.0e-3) { dx = 1; dz = 0; d = 1; }
            nx = MathHelper.clamp(px + dx / d * minDist, cx - half, cx + half);
            nz = MathHelper.clamp(pz + dz / d * minDist, cz - half, cz + half);
            dx = nx - px; dz = nz - pz;
            if (dx * dx + dz * dz < minDist * minDist * 0.36) return null;
        }
        return new Vec3d(nx, 0, nz);
    }

    public DriftEntity(EntityType<?> type, World world) {
        super(type, world);
    }

    @Override
    protected void initDataTracker(DataTracker.Builder builder) {
        builder.add(VARIANT, (byte) 0);
    }

    public int variant() { return dataTracker.get(VARIANT); }
    public void setVariant(int v) { dataTracker.set(VARIANT, (byte) v); }

    @Override
    public void tick() {
        super.tick();
        if (getWorld().isClient) return;

        // flotte à la surface.
        // PERF : getTopY() est un accès heightmap/chunk, ici à 20 Hz sur jusqu'à
        // 9 débris PAR JOUEUR. Un débris dérive à 0,045 b/tick : rafraîchir la
        // surface 1 tick sur 10 est strictement invisible.
        if (this.age % 10 == 0 || cachedSurf == Integer.MIN_VALUE) {
            cachedSurf = getWorld().getTopY(Heightmap.Type.MOTION_BLOCKING,
                    getBlockPos().getX(), getBlockPos().getZ());
        }
        int surf = cachedSurf;
        double targetY = surf - 0.35 + gg.echelon.harbor.game.Waves.height(getWorld(), getX(), getZ()) * 0.6;
        double vy = MathHelper.clamp((targetY - getY()) * 0.12, -0.08, 0.08);

        // tonneau de poudre amorcé par le harpon : mèche courte puis boum à distance
        if (hookFuse > 0 && --hookFuse == 0) { explode(); return; }

        // dérive avec le courant — sauf si le harpon est planté dedans :
        // HookProjectileEntity pilote alors la position (traction le long de la corde).
        if (!harpoonPulled) {
            if (reelTicks > 0) {
                tickReel();                // tiré au crochet : la corde prime sur le courant
                if (isRemoved()) return;
            } else {
                Vec3d cur = current(getWorld()).multiply(0.045);
                setVelocity(cur.x, vy, cur.z);
            }
            move(MovementType.SELF, getVelocity());

            // RECIRCULATION : dans un monde-radeau la zone accessible fait ±25
            // blocs au départ ; sans ça le courant emmène tout débris hors de
            // portée en ~30 s et le joueur le regarde partir derrière le mur.
            // Sorti de la zone → il rentre par le bord AMONT (symétrique par
            // rapport au centre de la bordure) et retraverse. Aucun débris n'est
            // « bloqué » contre la barrière, aucun n'est perdu dehors.
            double half = reachableHalf(getWorld());
            if (half > 0) {
                var b = getWorld().getWorldBorder();
                double cx = b.getCenterX(), cz = b.getCenterZ();
                if (Math.abs(getX() - cx) > half || Math.abs(getZ() - cz) > half) {
                    setPosition(cx - (getX() - cx) * 0.92, getY(), cz - (getZ() - cz) * 0.92);
                    cachedSurf = Integer.MIN_VALUE;   // nouvelle colonne : surface à relire
                }
            }
        }

        // bouée d'echelonium : lueur cyan visible de loin
        if (variant() == 9 && !isGlowing()) setGlowing(true);

        // carcasse de poisson géant : l'odeur attire un requin après 20 s
        if (variant() == 7 && this.age == 400) {
            spawnSharkNear((ServerWorld) getWorld(),
                    "§9🦈 §7L'odeur de la carcasse a attiré quelque chose…");
        }

        // sillage discret
        if (this.age % 30 == 0) {
            ((ServerWorld) getWorld()).spawnParticles(ParticleTypes.BUBBLE_POP,
                    getX(), getY() + 0.1, getZ(), 2, 0.3, 0.05, 0.3, 0.02);
        }

        // despawn : trop vieux ou plus personne dans le coin
        if (this.age > 6000 || (this.age % 200 == 0
                && getWorld().getClosestPlayer(this, 140) == null)) {
            discard();
        }
    }

    // ── récolte ───────────────────────────────────────────────────────
    @Override
    public ActionResult interact(PlayerEntity player, Hand hand) {
        if (!getWorld().isClient) {
            if (variant() == 6) {   // tonneau de poudre : on ne le RAMASSE pas
                if (player.isSneaking()) defuse(player);
                else player.sendMessage(net.minecraft.text.Text.literal(
                        "§c⚠ §7Ce tonneau suinte la poudre… (sneak pour le désamorcer, ou frappe-le de loin)"), true);
                return ActionResult.SUCCESS;
            }
            collect(player);
        }
        return ActionResult.SUCCESS;
    }

    @Override
    public boolean damage(DamageSource source, float amount) {
        if (getWorld().isClient) return false;
        if (variant() == 6) {   // tonneau de poudre : ça pète (sauf désamorçage discret)
            if (source.getAttacker() instanceof PlayerEntity pl && pl.isSneaking()
                    && source.getSource() == pl) {   // coup direct en sneak = désamorcé
                defuse(pl);
            } else {
                explode();
            }
            return true;
        }
        if (source.getAttacker() instanceof PlayerEntity pl) {
            collect(pl);
            return true;
        }
        return false;
    }

    /** tonneau de poudre : BOUM (pas de casse de blocs, juste les dégâts + le souffle). */
    private void explode() {
        getWorld().createExplosion(this, getX(), getY() + 0.3, getZ(), 2.2f,
                World.ExplosionSourceType.NONE);
        discard();
    }

    /** sneak + casser = désamorcé : la poudre sans le boum. */
    private void defuse(PlayerEntity pl) {
        for (ItemStack s : loot(6, getWorld().random)) give(pl, s);
        getWorld().playSound(null, getBlockPos(), SoundEvents.BLOCK_FIRE_EXTINGUISH,
                SoundCategory.PLAYERS, 0.8f, 1.3f);
        ((ServerWorld) getWorld()).spawnParticles(ParticleTypes.SMOKE,
                getX(), getY() + 0.5, getZ(), 8, 0.25, 0.2, 0.25, 0.01);
        discard();
    }

    /** table de loot d'un débris — partagée avec le collecteur passif. */
    public static java.util.List<ItemStack> loot(int variant, net.minecraft.util.math.random.Random rnd) {
        java.util.List<ItemStack> out = new java.util.ArrayList<>();
        switch (variant) {
            case 1 -> {   // baril : poudre + baril de poudre posable + parfois rhum + carte
                out.add(new ItemStack(Items.GUNPOWDER, 4 + rnd.nextInt(4)));
                if (rnd.nextFloat() < 0.45f) out.add(new ItemStack(gg.echelon.harbor.HarborBlocks.EXPLOSIVE_BARREL_ITEM, 1));
                if (rnd.nextFloat() < 0.40f) out.add(new ItemStack(gg.echelon.harbor.HarborBlocks.RUM_BOTTLE, 1 + rnd.nextInt(2)));
                if (rnd.nextFloat() < 0.20f) out.add(new ItemStack(gg.echelon.harbor.HarborBlocks.TREASURE_MAP, 1));
                if (rnd.nextFloat() < 0.10f) out.add(new ItemStack(Items.IRON_INGOT, 1 + rnd.nextInt(2)));
            }
            case 2 -> {   // algues : bouffe + ficelle
                out.add(new ItemStack(Items.KELP, 4 + rnd.nextInt(5)));
                out.add(new ItemStack(Items.STRING, 2 + rnd.nextInt(3)));
                if (rnd.nextFloat() < 0.55f) out.add(new ItemStack(Items.COD, 1 + rnd.nextInt(2)));
            }
            case 3 -> {   // bûche : LE bois de la mer
                out.add(new ItemStack(Items.OAK_LOG, 4 + rnd.nextInt(4)));
                if (rnd.nextFloat() < 0.45f) out.add(new ItemStack(Items.STICK, 3 + rnd.nextInt(4)));
                if (rnd.nextFloat() < 0.20f) out.add(new ItemStack(Items.OAK_SAPLING, 1));
            }
            case 4 -> {   // bouteille à message : le message est envoyé dans collect()
                if (rnd.nextFloat() < 0.70f) out.add(new ItemStack(Items.PAPER, 2 + rnd.nextInt(3)));
                if (rnd.nextFloat() < 0.30f) out.add(new ItemStack(Items.EMERALD, 1 + rnd.nextInt(2)));
                // livre émeraude vierge (rare) : clic droit pour révéler l'enchant
                if (rnd.nextFloat() < 0.10f) out.add(new ItemStack(gg.echelon.harbor.HarborBlocks.EMERALD_BOOK, 1));
            }
            case 5 -> {   // filet abandonné : pêche gratuite
                out.add(new ItemStack(rnd.nextBoolean() ? Items.COD : Items.SALMON, 4 + rnd.nextInt(4)));
                out.add(new ItemStack(Items.STRING, 2 + rnd.nextInt(4)));
                // le livre enchanté rare (15%) est ajouté dans collect() — il faut le registre du monde
            }
            case 6 -> {   // tonneau de poudre désamorcé (sneak) : la poudre
                out.add(new ItemStack(Items.GUNPOWDER, 5 + rnd.nextInt(4)));
            }
            case 7 -> {   // carcasse de poisson géant : viande + os
                out.add(new ItemStack(rnd.nextBoolean() ? Items.COD : Items.SALMON, 6 + rnd.nextInt(4)));
                out.add(new ItemStack(Items.BONE, 3 + rnd.nextInt(3)));
            }
            case 8 -> {   // glacière dérivante : bouffe premium
                switch (rnd.nextInt(2)) {
                    case 0 -> out.add(new ItemStack(Items.GOLDEN_CARROT, 3 + rnd.nextInt(3)));
                    default -> out.add(new ItemStack(Items.COOKED_BEEF, 4 + rnd.nextInt(3)));
                }
                if (rnd.nextFloat() < 0.12f) out.add(new ItemStack(Items.CAKE, 1));
                if (rnd.nextFloat() < 0.08f) out.add(new ItemStack(Items.GOLDEN_APPLE, 1));
            }
            case 9 -> {   // bouée d'echelonium : jackpot… avec dents
                out.add(new ItemStack(gg.echelon.harbor.HarborBlocks.ECHELONIUM, 2 + rnd.nextInt(3)));
            }
            default -> {  // caisse : planches + ferraille
                out.add(new ItemStack(Items.OAK_PLANKS, 6 + rnd.nextInt(6)));
                out.add(new ItemStack(Items.IRON_NUGGET, 3 + rnd.nextInt(4)));
                if (rnd.nextFloat() < 0.25f) out.add(new ItemStack(Items.EMERALD, 1));
            }
        }
        return out;
    }

    /** 8 fragments d'histoires de marins — {X} et {Z} sont remplacés par de vraies coordonnées. */
    private static final String[] BOTTLE_MESSAGES = {
            "§7« Jour 47. Le raft tient, moi moins. Si tu lis ceci, ne suis PAS les mouettes vers l'ouest. — E. »",
            "§7« Il y a quelque chose sous nous. Pas un requin. Les requins ont peur de LUI. Fuyez les eaux profondes. »",
            "§7« Le donjon englouti garde son or derrière une porte que seule la pression ouvre. Descends équipé, ou pas du tout. »",
            "§7« Aux environs de {X}, {Z}… quelque chose est enfoui. J'ai vu la carte brûler avant d'avoir pu la copier. »",
            "§7« Troisième nuit sans étoiles. Le capitaine a jeté l'echelonium par-dessus bord en hurlant que ça CHANTAIT. »",
            "§7« Si tu croises l'épave du Vaillant, ne prends pas la cloche. Nous l'avons prise. Il est venu la reprendre. »",
            "§7« On dit que le Kraken dort là où la mer devient noire. On dit aussi qu'il ne dort que d'un œil. »",
            "§7« J'ai enterré ce qui restait de notre cargaison vers {X}, {Z}. Si je ne reviens pas… elle est à toi, l'ami. »",
    };

    /** requin appelé par un débris (carcasse / bouée) — pattern de SeaEvents.spawnShark. */
    private void spawnSharkNear(ServerWorld world, String warning) {
        double a = world.random.nextDouble() * Math.PI * 2;
        double d = 18 + world.random.nextDouble() * 10;
        double x = getX() + Math.cos(a) * d, z = getZ() + Math.sin(a) * d;
        if (!world.isChunkLoaded(((int) x) >> 4, ((int) z) >> 4)) return;
        int top = world.getTopY(Heightmap.Type.MOTION_BLOCKING, (int) x, (int) z);
        var below = new net.minecraft.util.math.BlockPos((int) x, top - 3, (int) z);
        if (!world.getFluidState(below).isIn(net.minecraft.registry.tag.FluidTags.WATER)) return;
        var shark = gg.echelon.harbor.Harbor.SHARK.create(world);
        if (shark == null) return;
        shark.refreshPositionAndAngles(x, top - 2.2, z, world.random.nextFloat() * 360f, 0);
        world.spawnEntity(shark);
        PlayerEntity near = world.getClosestPlayer(this, 64);
        if (near != null) {
            near.sendMessage(net.minecraft.text.Text.literal(warning), true);
            world.playSound(null, near.getBlockPos(), SoundEvents.AMBIENT_UNDERWATER_LOOP_ADDITIONS_RARE,
                    SoundCategory.AMBIENT, 1f, 0.7f);
        }
    }

    private void collect(PlayerEntity pl) {
        var rnd = getWorld().random;

        // bouteille à message : le vrai loot, c'est l'histoire
        if (variant() == 4) {
            String msg = BOTTLE_MESSAGES[rnd.nextInt(BOTTLE_MESSAGES.length)];
            if (msg.contains("{X}")) {
                double ang = rnd.nextDouble() * Math.PI * 2;
                double dist = 200 + rnd.nextDouble() * 200;
                msg = msg.replace("{X}", String.valueOf((int) (getX() + Math.cos(ang) * dist)))
                         .replace("{Z}", String.valueOf((int) (getZ() + Math.sin(ang) * dist)));
            }
            pl.sendMessage(net.minecraft.text.Text.literal("§b✉ §oUn message dans une bouteille :"), false);
            pl.sendMessage(net.minecraft.text.Text.literal(msg), false);
        }

        // filet abandonné : 15% un livre enchanté niveau bas
        if (variant() == 5 && rnd.nextFloat() < 0.15f) {
            var reg = getWorld().getRegistryManager().get(net.minecraft.registry.RegistryKeys.ENCHANTMENT);
            var key = switch (rnd.nextInt(4)) {
                case 0 -> net.minecraft.enchantment.Enchantments.UNBREAKING;
                case 1 -> net.minecraft.enchantment.Enchantments.LURE;
                case 2 -> net.minecraft.enchantment.Enchantments.LUCK_OF_THE_SEA;
                default -> net.minecraft.enchantment.Enchantments.EFFICIENCY;
            };
            give(pl, net.minecraft.item.EnchantedBookItem.forEnchantment(
                    new net.minecraft.enchantment.EnchantmentLevelEntry(reg.entryOf(key), 1 + rnd.nextInt(2))));
        }

        // bouée d'echelonium : la ramasser réveille les dents
        if (variant() == 9) {
            spawnSharkNear((ServerWorld) getWorld(),
                    "§c🦈 §7La bouée émettait un signal… quelque chose ARRIVE.");
        }

        // LABORATOIRE : « qualité de butin » gonfle les quantités (0..+40 %),
        // « double butin » rejoue TOUT le loot (0..25 %). Récolte à la main et
        // au harpon passent toutes deux ici — un seul point de branchement.
        float labBonus = gg.echelon.harbor.game.Lab.lootBonus(pl.getUuid());
        boolean labDouble = rnd.nextFloat() < gg.echelon.harbor.game.Lab.doubleLootChance(pl.getUuid());
        for (ItemStack s : loot(variant(), rnd)) {
            if (labBonus > 0f) s.setCount(Math.max(1, Math.round(s.getCount() * (1f + labBonus))));
            ItemStack dup = labDouble ? s.copy() : null;
            give(pl, s);
            if (dup != null) give(pl, dup);
        }
        if (labDouble) pl.sendMessage(net.minecraft.text.Text.literal("§6✦ §fButin doublé !"), true);
        gg.echelon.harbor.game.FirstCatch.onCollect(pl);   // onboarding « premier butin »
        gg.echelon.harbor.game.Achievements.onDriftCollected(pl, variant());
        ((ServerWorld) getWorld()).spawnParticles(ParticleTypes.SPLASH,
                getX(), getY() + 0.3, getZ(), 14, 0.4, 0.2, 0.4, 0.1);
        getWorld().playSound(null, getBlockPos(), SoundEvents.ENTITY_ITEM_PICKUP,
                SoundCategory.PLAYERS, 0.9f, 0.9f);
        getWorld().playSound(null, getBlockPos(), SoundEvents.BLOCK_WOOD_BREAK,
                SoundCategory.PLAYERS, 0.8f, 0.85f);
        discard();
    }

    private static void give(PlayerEntity pl, ItemStack stack) {
        if (!pl.giveItemStack(stack)) pl.dropItem(stack, false);
    }

    // ── harpon planté (HookProjectileEntity) ──────────────────────────
    private boolean harpoonPulled;
    private int hookFuse;   // tonneau de poudre : mèche allumée par le crochet

    /** vrai pendant la traction : le crochet pilote la position, la dérive se tait. */
    public void setHarpoonPulled(boolean pulled) { this.harpoonPulled = pulled; }

    /** arrivée de la traction : même récompense que la récolte à la main. */
    public void harpoonCollect(PlayerEntity pl) { collect(pl); }

    /** tonneau de poudre accroché : mèche ~0,5 s puis boum à distance (déminage sportif). */
    public void igniteByHook() {
        if (hookFuse > 0) return;
        hookFuse = 10;
        getWorld().playSound(null, getBlockPos(), SoundEvents.ENTITY_TNT_PRIMED,
                SoundCategory.HOSTILE, 1f, 1.2f);
    }

    /** tiré par le harpon : file vers le joueur. */
    public void reelTo(PlayerEntity pl) {
        Vec3d to = pl.getPos().subtract(getPos()).normalize();
        setVelocity(to.multiply(0.9));
        velocityDirty = true;
    }

    // ── crochet de raft : traction continue + ramassage à l'arrivée ────
    private PlayerEntity reeler;
    private int reelTicks;

    public void hook(PlayerEntity pl) { hook(pl, false); }

    /** {@code fast} : spé « Harpon lourd » du fusil — traction 25 % plus vite. */
    public void hook(PlayerEntity pl, boolean fast) {
        reeler = pl;
        reelTicks = 80;
        reelFast = fast;
    }

    /** spé « Harpon lourd » : la corde tire 25 % plus vite (0,55 → 0,6875). */
    private boolean reelFast;

    /** appelé depuis tick() serveur : la corde tire tant qu'elle est tendue. */
    /** PERF : altitude de surface rafraîchie 1 tick sur 10 (cf. tick()). */
    private int cachedSurf = Integer.MIN_VALUE;

    private void tickReel() {
        // BUG : si le pêcheur meurt ou se déconnecte pendant le halage, on
        // sortait SANS décrémenter reelTicks → le débris restait à jamais dans la
        // branche « reelTicks > 0 », plus aucune vélocité calculée : figé en mer.
        if (reeler == null || !reeler.isAlive() || reeler.isRemoved()) {
            reelTicks = 0;
            reeler = null;
            return;
        }
        if (reelTicks <= 0) return;
        reelTicks--;
        Vec3d to = reeler.getPos().subtract(getPos());
        if (to.length() < 1.6) {
            if (variant() == 6) explode();   // tirer un tonneau de poudre jusqu'à soi : mauvaise idée
            else collect(reeler);
            return;
        }
        setVelocity(to.normalize().multiply(reelFast ? 0.6875 : 0.55).add(0, 0.02, 0));
        velocityDirty = true;
        if (reelTicks % 4 == 0) {
            ((ServerWorld) getWorld()).spawnParticles(ParticleTypes.SPLASH,
                    getX(), getY() + 0.2, getZ(), 4, 0.3, 0.1, 0.3, 0.05);
        }
    }

    @Override public boolean isCollidable() { return false; }
    @Override public boolean canHit() { return true; }

    @Override protected void readCustomDataFromNbt(NbtCompound nbt) { setVariant(nbt.getByte("Variant")); }
    @Override protected void writeCustomDataToNbt(NbtCompound nbt) { nbt.putByte("Variant", (byte) variant()); }
}
