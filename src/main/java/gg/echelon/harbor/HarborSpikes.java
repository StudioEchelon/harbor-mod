package gg.echelon.harbor;

import gg.echelon.harbor.block.SpikeBlock;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.block.AbstractBlock;
import net.minecraft.block.Block;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.sound.BlockSoundGroup;
import net.minecraft.util.Identifier;

/**
 * SPIKES en minerais custom : un bloc-piège par palier, dégâts CROISSANTS.
 *  · larimar   2   · rhodonite 4   · malachite 6
 *  · amber      8   · sphene   10   · echelonium 14 (le plus fort)
 * Cube/pointe texturé du minerai, cutout côté client (HarborClient).
 * Aucun gating : le piège doit rester accessible.
 */
public final class HarborSpikes {

    /** id de minerai → dégâts par déclenchement. */
    public static final String[] SPIKE_IDS =
            {"larimar", "rhodonite", "malachite", "amber", "sphene", "echelonium"};
    public static final float[] SPIKE_DAMAGE =
            {2f, 4f, 6f, 8f, 10f, 14f};

    public static final Block[] SPIKES = new Block[SPIKE_IDS.length];
    public static final Item[] SPIKE_ITEMS = new Item[SPIKE_IDS.length];

    private HarborSpikes() {}

    public static void init() {
        for (int i = 0; i < SPIKE_IDS.length; i++) {
            String id = SPIKE_IDS[i] + "_spike";
            SPIKES[i] = Registry.register(Registries.BLOCK, Identifier.of(Harbor.MOD_ID, id),
                    new SpikeBlock(AbstractBlock.Settings.create()
                            .strength(2.5f).sounds(BlockSoundGroup.METAL)
                            .nonOpaque().requiresTool(), SPIKE_DAMAGE[i]));
            SPIKE_ITEMS[i] = Registry.register(Registries.ITEM, Identifier.of(Harbor.MOD_ID, id),
                    new BlockItem(SPIKES[i], new Item.Settings()));
        }

        ItemGroupEvents.modifyEntriesEvent(RegistryKey.of(RegistryKeys.ITEM_GROUP,
                        Identifier.of(Harbor.MOD_ID, "harbor")))
                .register(entries -> {
                    for (Item it : SPIKE_ITEMS) entries.add(it);
                });
    }
}
