package gg.echelon.harbor.block;

import gg.echelon.harbor.HarborFisher;
import gg.echelon.harbor.game.Fishing;
import gg.echelon.harbor.game.Jobs;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtList;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

import java.util.ArrayList;
import java.util.List;

/**
 * LE TRAVAIL DE LA NASSE — cf. {@link FishTrapBlock}. Zéro joueur requis :
 * elle pêche tant qu'elle touche l'eau (au moins une face). Cale bornée à
 * {@link #STORE_CAP} : pleine, elle s'arrête (pas d'usine à items).
 */
public class FishTrapBlockEntity extends BlockEntity {

    public static final int BAIT_CAP = 16;
    public static final int STORE_CAP = 8;

    /** ~1 prise / 50 s appâtée, / 120 s à vide (tirage 1×/s). */
    private static final float CHANCE_BAITED = 1f / 50f;
    private static final float CHANCE_EMPTY = 1f / 120f;

    private final List<ItemStack> store = new ArrayList<>(STORE_CAP);
    private String baitId = "";
    private int baitCount;

    public FishTrapBlockEntity(BlockPos pos, BlockState state) {
        super(HarborFisher.FISH_TRAP_BE, pos, state);
    }

    public int stored() { return store.size(); }
    public int baitLoaded() { return baitCount; }
    public Fishing.Bait bait() { return baitCount > 0 ? Fishing.Bait.byId(baitId) : null; }

    /** charge des appâts (même type : complète ; autre type : remplace). */
    public int loadBait(Fishing.Bait b, int offered) {
        int have = b.id.equals(baitId) ? baitCount : 0;
        int take = Math.min(offered, BAIT_CAP - have);
        if (take <= 0) return 0;
        baitId = b.id;
        baitCount = have + take;
        markDirty();
        return take;
    }

    /** vide la cale dans l'inventaire de {@code pl} + XP pêcheur (5/prise). */
    public void collect(ServerPlayerEntity pl) {
        int n = store.size();
        for (ItemStack s : store) if (!pl.giveItemStack(s)) pl.dropItem(s, false);
        store.clear();
        markDirty();
        Jobs.onTrapCollect(pl, n);
        pl.sendMessage(Text.literal("🪤 " + n + " prise(s) relevée(s)")
                .styled(st -> st.withColor(0x5AC8E6)), true);
        if (world != null) {
            world.playSound(null, pos, SoundEvents.ENTITY_FISHING_BOBBER_RETRIEVE,
                    SoundCategory.BLOCKS, 0.8f, 1.1f);
        }
    }

    private boolean touchesWater() {
        if (world == null) return false;
        if (world.getFluidState(pos).isIn(FluidTags.WATER)) return true;
        for (Direction d : Direction.values()) {
            if (world.getFluidState(pos.offset(d)).isIn(FluidTags.WATER)) return true;
        }
        return false;
    }

    public void tickServer() {
        if (world == null || world.getTime() % 20 != 0) return;
        if (store.size() >= STORE_CAP) return;
        if (!touchesWater()) return;
        ServerWorld sw = (ServerWorld) world;

        Fishing.Bait b = bait();
        float chance = b != null ? CHANCE_BAITED : CHANCE_EMPTY;
        if (world.random.nextFloat() >= chance) return;

        ItemStack loot;
        if (b != null) {
            // la nasse n'a pas de « joueur » au moment de la prise : table biaisée
            // par l'appât, mais SANS roulette trophée (le trophée reste à la ligne)
            loot = switch (world.random.nextInt(b.deepBias ? 5 : 4)) {
                case 0 -> new ItemStack(Items.COD);
                case 1 -> new ItemStack(Items.SALMON);
                case 2 -> new ItemStack(b == Fishing.Bait.SHRIMP
                        ? gg.echelon.harbor.HarborFoods.RAW_LANTERNFISH : Items.TROPICAL_FISH);
                case 3 -> new ItemStack(b.treasureAdd > 0 && world.random.nextFloat() < b.treasureAdd
                        ? Items.EMERALD : Items.COD);
                default -> new ItemStack(gg.echelon.harbor.HarborFoods.RAW_ANGLERFISH);
            };
            if (b.doubleCatch > 0 && world.random.nextFloat() < b.doubleCatch) loot.setCount(2);
            if (--baitCount <= 0) baitId = "";
        } else {
            loot = new ItemStack(switch (world.random.nextInt(3)) {
                case 0 -> Items.COD; case 1 -> Items.SALMON; default -> Items.KELP;
            });
        }
        store.add(loot);
        markDirty();
        sw.spawnParticles(ParticleTypes.SPLASH, pos.getX() + 0.5, pos.getY() + 0.6, pos.getZ() + 0.5,
                6, 0.3, 0.1, 0.3, 0.04);
        sw.playSound(null, pos, SoundEvents.ENTITY_FISH_SWIM, SoundCategory.BLOCKS, 0.4f, 1.1f);
    }

    // ── persistance ──
    @Override
    protected void writeNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup lookup) {
        super.writeNbt(nbt, lookup);
        nbt.putString("bait", baitId);
        nbt.putInt("bait_n", baitCount);
        NbtList list = new NbtList();
        for (ItemStack s : store) list.add(s.encode(lookup));
        nbt.put("store", list);
    }

    @Override
    protected void readNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup lookup) {
        super.readNbt(nbt, lookup);
        baitId = nbt.getString("bait");
        baitCount = nbt.getInt("bait_n");
        store.clear();
        for (NbtElement e : nbt.getList("store", NbtElement.COMPOUND_TYPE)) {
            ItemStack.fromNbt(lookup, (NbtCompound) e).ifPresent(store::add);
        }
    }
}
