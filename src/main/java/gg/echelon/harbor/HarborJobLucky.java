package gg.echelon.harbor;

import gg.echelon.harbor.block.JobLuckyBlock;
import gg.echelon.harbor.game.JobLucky;
import gg.echelon.harbor.game.Jobs;
import gg.echelon.harbor.game.Notify;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.block.AbstractBlock;
import net.minecraft.block.Block;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemGroup;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.BlockSoundGroup;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Rarity;

/**
 * ENREGISTREMENT DES 5 LUCKY BLOCKS DE MÉTIER — un bloc par {@link Jobs.Job}.
 *
 * <ul>
 *   <li>{@code harbor:miner_lucky_block} … {@code harbor:farmer_lucky_block} —
 *       cassables, {@code dropsNothing()} (la récompense EST l'événement),
 *       table d'issues thématisée dans {@link JobLucky} ;</li>
 *   <li><b>aucune recette, aucune vente</b> : la SEULE source est la montée de
 *       niveau de métier ({@code Jobs.onLevelUp} → {@link #giveLevelBlock}) —
 *       c'est une récompense de progression, rien de pay2win ;</li>
 *   <li>l'attribution passe par {@link Notify} (fil d'infos), jamais le chat.</li>
 * </ul>
 */
public final class HarborJobLucky {

    /** blocs / items, indexés par {@code Jobs.Job.ordinal()}. */
    public static final Block[] BLOCKS = new Block[Jobs.Job.values().length];
    public static final Item[] ITEMS = new Item[Jobs.Job.values().length];

    /** ids anglais, cohérents avec {@code lucky_block} / {@code nitro_lucky_block}. */
    private static final String[] IDS = {
            "miner_lucky_block", "lumberjack_lucky_block", "hunter_lucky_block",
            "fisher_lucky_block", "farmer_lucky_block",
    };

    private HarborJobLucky() {}

    public static void init() {
        // planificateur des issues en attente (machine à sous partagée avec le
        // lucky block doré) — les TYPES de paquets, eux, sont enregistrés par
        // LuckyDrift.init() : on réutilise les siens, on n'en crée pas d'autres.
        JobLucky.init();

        for (Jobs.Job j : Jobs.Job.values()) {
            int i = j.ordinal();
            Identifier id = Identifier.of(Harbor.MOD_ID, IDS[i]);
            BLOCKS[i] = Registry.register(Registries.BLOCK, id,
                    new JobLuckyBlock(j, AbstractBlock.Settings.create()
                            .strength(0.45f)                 // main nue, ~0.7 s (comme le doré)
                            .sounds(BlockSoundGroup.WOOD)
                            .dropsNothing()));               // la récompense EST l'événement
            ITEMS[i] = Registry.register(Registries.ITEM, id,
                    new BlockItem(BLOCKS[i], new Item.Settings().rarity(Rarity.UNCOMMON)));
        }

        RegistryKey<ItemGroup> group = RegistryKey.of(RegistryKeys.ITEM_GROUP,
                Identifier.of(Harbor.MOD_ID, "harbor"));
        ItemGroupEvents.modifyEntriesEvent(group).register(e -> {
            for (Item it : ITEMS) e.add(it);
        });
    }

    public static Item item(Jobs.Job j) { return ITEMS[j.ordinal()]; }

    /**
     * ATTRIBUTION — appelé par {@code Jobs.onLevelUp}, le point unique où un
     * niveau de métier est acté côté serveur : 1 bloc DU métier par niveau.
     */
    public static void giveLevelBlock(ServerPlayerEntity pl, Jobs.Job j) {
        ItemStack st = new ItemStack(item(j));
        if (!pl.giveItemStack(st)) pl.dropItem(st, false);
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.ENTITY_ITEM_PICKUP, SoundCategory.PLAYERS, 0.6f, 1.3f);
        Notify.info(pl, Text.literal("§6❖ §eLucky Block " + JobLucky.du(j)
                + " §7reçu — pose-le et §6casse-le§7."), Notify.GOLD);
    }
}
