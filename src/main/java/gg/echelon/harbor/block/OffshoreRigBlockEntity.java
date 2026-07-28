package gg.echelon.harbor.block;

import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.game.Gold;
import gg.echelon.harbor.network.OffshoreDataPayload;
import gg.echelon.harbor.network.OffshoreHudPayload;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;

/**
 * PLATEFORME OFFSHORE — tycoon passif du large. Pompe du BRUT MARIN (barils)
 * au fil du temps, remplit un réservoir tampon, que le joueur RÉCOLTE pour le
 * convertir en {@link CoinZ}. Améliorable en 5 niveaux (débit + capacité).
 *
 * <p>Perf : production calculée par delta de temps réel (timestamp), pas de
 * boucle par tick — un tick gaté (%40, ~2 s) sert juste à faire couler
 * l'accumulation et à pousser le HUD. Fonctionne joueur absent (le delta au
 * rechargement/récolte inclut le temps hors ligne). Tout persiste en NBT.
 */
public class OffshoreRigBlockEntity extends BlockEntity {

    public static final int MAX_LEVEL = 5;

    /** débit en barils/minute par niveau (index = niveau-1). */
    private static final int[] RATE_PER_MIN = {8, 14, 24, 40, 64};
    /** capacité du réservoir en barils par niveau. */
    private static final int[] CAPACITY = {200, 400, 700, 1100, 1700};
    /** coût d'amélioration en CoinZ pour passer du niveau N au N+1. */
    private static final int[] UPGRADE_COST = {2000, 5000, 12000, 28000};
    /** valeur de conversion : 1 baril = 2 CoinZ à la récolte. */
    public static final int COIN_PER_BARREL = 2;
    /** barils nécessaires pour sortir UN bidon de brut marin physique. */
    public static final int BARRELS_PER_OIL = 25;

    private int level = 1;
    private double stock = 0;             // barils accumulés (fraction interne)
    private long lastTs = 0;              // horodatage réel de la dernière accumulation

    // HUD : dernier entier envoyé aux clients proches (anti-spam réseau)
    private int lastHudBarrels = -1;
    private int lastHudLevel = -1;

    public OffshoreRigBlockEntity(BlockPos pos, BlockState state) {
        super(HarborBlocks.OFFSHORE_RIG_BE, pos, state);
    }

    // ── équilibrage exposé ──────────────────────────────────────────────
    public static int ratePerMin(int level)  { return RATE_PER_MIN[clampLvl(level) - 1]; }
    public static int capacity(int level)     { return CAPACITY[clampLvl(level) - 1]; }
    public static int upgradeCost(int level)  { return level >= MAX_LEVEL ? 0 : UPGRADE_COST[level - 1]; }
    private static int clampLvl(int l)        { return Math.max(1, Math.min(MAX_LEVEL, l)); }

    public int level()  { return level; }
    public int barrels(){ return (int) Math.floor(stock); }

    /** accumule la production depuis {@link #lastTs} (temps réel, hors ligne inclus). */
    private void accrue() {
        long now = System.currentTimeMillis();
        if (lastTs == 0) { lastTs = now; return; }
        if (now <= lastTs) { lastTs = now; return; }
        double perMs = ratePerMin(level) / 60000.0;
        double cap = capacity(level);
        stock = Math.min(cap, stock + (now - lastTs) * perMs);
        lastTs = now;
    }

    /** tick serveur gaté par OffshoreRigBlock (%40). Fait couler + pousse le HUD. */
    void tickServer() {
        ServerWorld world = (ServerWorld) getWorld();
        if (world == null || !world.isChunkLoaded(pos.getX() >> 4, pos.getZ() >> 4)) return;
        accrue();

        int barrels = barrels();
        boolean full = barrels >= capacity(level);

        // particules d'ambiance seulement tant que ça pompe (réservoir pas plein)
        if (!full && world.random.nextFloat() < 0.7f) {
            world.spawnParticles(ParticleTypes.BUBBLE_COLUMN_UP,
                    pos.getX() + 0.5, pos.getY() - 0.4, pos.getZ() + 0.5, 4, 0.3, 0.3, 0.3, 0.03);
            if (world.random.nextFloat() < 0.25f)
                world.spawnParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE,
                        pos.getX() + 0.5, pos.getY() + 1.3, pos.getZ() + 0.5, 1, 0.1, 0.15, 0.1, 0.006);
        }

        // HUD : n'émet vers les joueurs proches QUE si l'affichage change
        if (barrels != lastHudBarrels || level != lastHudLevel) {
            lastHudBarrels = barrels;
            lastHudLevel = level;
            markDirty();
            broadcastHud(world, barrels, full);
        }
    }

    private void broadcastHud(ServerWorld world, int barrels, boolean full) {
        OffshoreHudPayload p = new OffshoreHudPayload(pos, level, barrels,
                capacity(level), ratePerMin(level), full);
        double r2 = 48 * 48;
        for (ServerPlayerEntity pl : world.getPlayers()) {
            if (pl.squaredDistanceTo(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) <= r2)
                ServerPlayNetworking.send(pl, p);
        }
    }

    // ── console ─────────────────────────────────────────────────────────
    public void openFor(ServerPlayerEntity pl) {
        accrue();
        markDirty();
        ServerPlayNetworking.send(pl, snapshot(pl));
    }

    private OffshoreDataPayload snapshot(ServerPlayerEntity pl) {
        return new OffshoreDataPayload(pos, level, barrels(), capacity(level),
                ratePerMin(level), COIN_PER_BARREL, Gold.balance(pl.getUuid()), upgradeCost(level));
    }

    public void collect(ServerPlayerEntity pl) {
        accrue();
        int barrels = barrels();
        if (barrels <= 0) {
            pl.sendMessage(Text.literal("§7Le réservoir est vide — laisse la pompe travailler."), true);
            openFor(pl);
            return;
        }
        long gain = (long) barrels * COIN_PER_BARREL;
        Gold.add(pl.getUuid(), gain);

        // BRUT MARIN physique : la plateforme ne se contente pas de fabriquer de
        // l'argent, elle remonte un carburant qu'on tient en main (1 bidon pour
        // BARRELS_PER_OIL barils). Le reste part en CoinZ comme avant.
        int oil = barrels / BARRELS_PER_OIL;
        if (oil > 0) giveOil(pl, oil);

        stock -= barrels;                 // garde la fraction en cours
        lastHudBarrels = -1;              // force un refresh HUD au prochain tick
        markDirty();
        ServerWorld world = (ServerWorld) getWorld();
        world.playSound(null, pos, SoundEvents.ENTITY_EXPERIENCE_ORB_PICKUP, SoundCategory.BLOCKS, 0.9f, 1.1f);
        world.spawnParticles(ParticleTypes.HAPPY_VILLAGER,
                pos.getX() + 0.5, pos.getY() + 1.2, pos.getZ() + 0.5, 12, 0.5, 0.4, 0.5, 0.02);
        pl.sendMessage(Text.literal("§a⛽ " + barrels + " barils récoltés → ")
                .append(Gold.display(gain))
                .append(Text.literal(oil > 0 ? " §7+ §f" + oil + " brut marin" : "")), true);
        broadcastHud(world, barrels(), false);
        openFor(pl);
    }

    /** donne {@code n} bidons de brut ; ce qui déborde de l'inventaire tombe au sol. */
    private void giveOil(ServerPlayerEntity pl, int n) {
        while (n > 0) {
            int batch = Math.min(64, n);
            n -= batch;
            var stack = new net.minecraft.item.ItemStack(
                    gg.echelon.harbor.HarborNewItems.MARINE_OIL, batch);
            if (!pl.getInventory().insertStack(stack)) pl.dropItem(stack, false);
        }
    }

    public void upgrade(ServerPlayerEntity pl) {
        accrue();
        if (level >= MAX_LEVEL) { openFor(pl); return; }
        int cost = upgradeCost(level);
        if (!Gold.trySpend(pl.getUuid(), cost)) {
            pl.sendMessage(Text.literal("§cPas assez d'Or — il faut " + Gold.format(cost)
                    + " " + Gold.SYMBOL + "."), true);
            openFor(pl);
            return;
        }
        level++;
        lastHudLevel = -1;
        markDirty();
        ServerWorld world = (ServerWorld) getWorld();
        world.spawnParticles(ParticleTypes.HAPPY_VILLAGER,
                pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5, 24, 0.5, 0.6, 0.5, 0.06);
        world.playSound(null, pos, SoundEvents.BLOCK_ANVIL_USE, SoundCategory.BLOCKS, 0.8f, 1.3f);
        pl.sendMessage(Text.literal("§a⛽ Plateforme améliorée — niveau " + level + " ! Débit "
                + ratePerMin(level) + "/min, réservoir " + capacity(level) + "."), true);
        broadcastHud(world, barrels(), barrels() >= capacity(level));
        openFor(pl);
    }

    @Override
    protected void writeNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup registries) {
        super.writeNbt(nbt, registries);
        nbt.putInt("Level", level);
        nbt.putDouble("Stock", stock);
        nbt.putLong("LastTs", lastTs);
    }

    @Override
    protected void readNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup registries) {
        super.readNbt(nbt, registries);
        level = clampLvl(nbt.getInt("Level"));
        stock = nbt.getDouble("Stock");
        lastTs = nbt.getLong("LastTs");   // 0 si absent → réamorcé au 1er accrue()
    }
}
