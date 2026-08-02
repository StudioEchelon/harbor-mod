package gg.echelon.harbor.block;

import gg.echelon.harbor.HarborAgriculture;
import gg.echelon.harbor.entity.CrowEntity;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.util.List;

/**
 * Cœur de l'ÉPOUVANTAIL. Boucle volontairement inversée par rapport à
 * l'intuition : ce n'est PAS le corbeau qui cherche un épouvantail (il faudrait
 * scanner 21³ blocs par corbeau), c'est l'épouvantail qui liste les corbeaux de
 * son rayon — une requête d'entités, quasi gratuite.
 *
 * <ul>
 *   <li>tick gaté <b>1×/s</b> ;</li>
 *   <li>rayon {@value #RADIUS} blocs ;</li>
 *   <li>chaque corbeau effectivement repoussé coûte <b>1 point</b> sur
 *       {@value #MAX_DURABILITY} (un corbeau déjà en fuite ne compte pas) ;</li>
 *   <li>à 0, la paille lâche : le bloc se casse (sans drop) ;</li>
 *   <li>réparable au foin / blé / laine, cf.
 *       {@link ScarecrowBlock#repairValue}.</li>
 * </ul>
 */
public class ScarecrowBlockEntity extends BlockEntity
        implements gg.echelon.harbor.screen.UtilityMachine {

    /** rayon d'effarouchement (blocs). */
    public static final int RADIUS = 10;
    /** durabilité d'un épouvantail neuf (= corbeaux repoussés avant rupture). */
    public static final int MAX_DURABILITY = 12;

    private int durability = MAX_DURABILITY;
    private int scaredTotal;

    public ScarecrowBlockEntity(BlockPos pos, BlockState state) {
        super(HarborAgriculture.SCARECROW_BE, pos, state);
    }

    public int durability() { return durability; }
    public int scaredTotal() { return scaredTotal; }

    /** rend des points, renvoie le nombre réellement rendu. */
    public int repair(int amount) {
        int healed = Math.min(amount, MAX_DURABILITY - durability);
        if (healed > 0) { durability += healed; markDirty(); }
        return healed;
    }

    // ── écran DA métal (clic droit) ──────────────────────────────────────
    @Override
    public gg.echelon.harbor.screen.UtilityKind utilityKind() {
        return gg.echelon.harbor.screen.UtilityKind.SCARECROW;
    }

    /** {durabilité, durabilité max, rayon, corbeaux repoussés}. */
    private final net.minecraft.screen.PropertyDelegate props =
            new net.minecraft.screen.PropertyDelegate() {
        @Override public int get(int index) {
            return switch (index) {
                case 0 -> durability;
                case 1 -> MAX_DURABILITY;
                case 2 -> RADIUS;
                case 3 -> scaredTotal;
                default -> 0;
            };
        }
        @Override public void set(int index, int value) { }
        @Override public int size() { return gg.echelon.harbor.screen.UtilityKind.PROPS; }
    };

    @Override public net.minecraft.screen.PropertyDelegate utilityProps() { return props; }

    void tickServer() {
        ServerWorld world = (ServerWorld) getWorld();
        if (world == null || world.getTime() % 20 != 0) return;   // gate 1×/s
        if (durability <= 0) { collapse(world); return; }

        Box box = new Box(pos).expand(RADIUS);
        List<CrowEntity> crows = world.getEntitiesByClass(CrowEntity.class, box, CrowEntity::isAlive);
        if (crows.isEmpty()) return;

        Vec3d from = Vec3d.ofCenter(pos);
        int pushed = 0;
        for (CrowEntity crow : crows) {
            if (durability <= 0) break;
            if (!crow.scare(from)) continue;   // déjà en fuite : ne coûte rien
            pushed++;
            durability--;
            scaredTotal++;
        }
        if (pushed == 0) return;

        markDirty();
        world.playSound(null, pos, SoundEvents.BLOCK_WOOL_HIT, SoundCategory.BLOCKS, 0.9f, 0.7f);
        world.spawnParticles(ParticleTypes.CRIT,
                pos.getX() + 0.5, pos.getY() + 1.4, pos.getZ() + 0.5, 5, 0.3, 0.3, 0.3, 0.02);

        var near = world.getClosestPlayer(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, 24, false);
        if (near != null) {
            String state = durability <= 3 ? "§c" + durability : "§f" + durability;
            near.sendMessage(Text.literal("§6🎃 §fL'épouvantail a repoussé §e" + pushed
                    + " §fcorbeau(x) §8(" + state + "§8/" + MAX_DURABILITY + ")"), true);
        }
        if (durability <= 0) collapse(world);
    }

    /** la paille lâche : le bloc part en morceaux, rien à ramasser. */
    private void collapse(ServerWorld world) {
        world.playSound(null, pos, SoundEvents.BLOCK_WOOD_BREAK, SoundCategory.BLOCKS, 1.0f, 0.75f);
        world.spawnParticles(ParticleTypes.SMOKE,
                pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5, 18, 0.35, 0.6, 0.35, 0.03);
        var near = world.getClosestPlayer(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, 32, false);
        if (near != null) {
            gg.echelon.harbor.game.Notify.info(near, Text.literal("§c🎃 Ton épouvantail est tombé en morceaux."));
        }
        world.breakBlock(pos, false);
    }

    @Override
    protected void writeNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup registries) {
        super.writeNbt(nbt, registries);
        nbt.putInt("Durability", durability);
        nbt.putInt("Scared", scaredTotal);
    }

    @Override
    protected void readNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup registries) {
        super.readNbt(nbt, registries);
        durability = nbt.contains("Durability")
                ? Math.max(0, Math.min(MAX_DURABILITY, nbt.getInt("Durability")))
                : MAX_DURABILITY;
        scaredTotal = Math.max(0, nbt.getInt("Scared"));
    }
}
