package gg.echelon.harbor;

import gg.echelon.harbor.block.ColoredLightBlock;
import net.fabricmc.fabric.api.itemgroup.v1.FabricItemGroup;
import net.minecraft.block.AbstractBlock;
import net.minecraft.block.Block;
import net.minecraft.block.TorchBlock;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemGroup;
import net.minecraft.item.ItemStack;
import net.minecraft.particle.DustParticleEffect;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.sound.BlockSoundGroup;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import org.joml.Vector3f;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * SYSTÈME DE LUMIÈRE COLORÉE — registre autonome.
 * 6 couleurs × { torche (lum 14), lampe (lum 15), lumière invisible (lum 15) }.
 * Les blocs éclairent en vanille (luminance blanche) ; la COULEUR est vendue
 * par l'aura additive rendue côté client (ColoredLightFx) qui lit COLORS.
 */
public final class HarborLights {

    /** nom → couleur RGB de l'aura. */
    public static final String[] NAMES = {"red", "orange", "green", "cyan", "purple", "pink"};
    public static final int[] RGB = {0xFF4A38, 0xFF9A2E, 0x3EE066, 0x2ED9E8, 0xA45CFF, 0xFF6FBF};

    /** bloc → couleur d'aura (lu par le client). */
    public static final Map<Block, Integer> COLORS = new LinkedHashMap<>();
    /** blocs "torche" (scintillement de flamme côté client). */
    public static final java.util.Set<Block> TORCHES = new java.util.HashSet<>();
    /** blocs "lumière invisible" (marqueur créatif côté client). */
    public static final java.util.Set<Block> INVISIBLE = new java.util.HashSet<>();

    public static final Block[] TORCH = new Block[NAMES.length];
    public static final Block[] LAMP = new Block[NAMES.length];
    public static final Block[] LIGHT = new Block[NAMES.length];
    public static final Item[] TORCH_ITEM = new Item[NAMES.length];
    public static final Item[] LAMP_ITEM = new Item[NAMES.length];
    public static final Item[] LIGHT_ITEM = new Item[NAMES.length];

    private HarborLights() {}

    public static void init() {
        for (int i = 0; i < NAMES.length; i++) {
            String n = NAMES[i];
            int rgb = RGB[i];
            Vector3f dust = new Vector3f(
                    ((rgb >> 16) & 0xFF) / 255f, ((rgb >> 8) & 0xFF) / 255f, (rgb & 0xFF) / 255f);

            // ── torche colorée : TorchBlock vanilla + dust teinté en display tick ──
            DustParticleEffect dustFx = new DustParticleEffect(dust, 0.7f);
            TORCH[i] = Registry.register(Registries.BLOCK,
                    Identifier.of(Harbor.MOD_ID, "torch_" + n),
                    new TorchBlock(net.minecraft.particle.ParticleTypes.SMALL_FLAME,
                            AbstractBlock.Settings.create()
                                    .noCollision().breakInstantly()
                                    .luminance(s -> 14)
                                    .sounds(BlockSoundGroup.WOOD)
                                    .pistonBehavior(net.minecraft.block.piston.PistonBehavior.DESTROY)) {
                        @Override
                        public void randomDisplayTick(net.minecraft.block.BlockState state,
                                                      net.minecraft.world.World world,
                                                      net.minecraft.util.math.BlockPos pos,
                                                      net.minecraft.util.math.random.Random random) {
                            super.randomDisplayTick(state, world, pos, random);
                            // étincelles teintées à la couleur de la torche
                            world.addParticle(dustFx,
                                    pos.getX() + 0.5 + (random.nextDouble() - 0.5) * 0.2,
                                    pos.getY() + 0.75 + random.nextDouble() * 0.15,
                                    pos.getZ() + 0.5 + (random.nextDouble() - 0.5) * 0.2,
                                    0, 0.01, 0);
                        }
                    });
            TORCH_ITEM[i] = Registry.register(Registries.ITEM,
                    Identifier.of(Harbor.MOD_ID, "torch_" + n),
                    new BlockItem(TORCH[i], new Item.Settings()));

            // ── lampe colorée : bloc plein lum 15 (texture sea_lantern) ──────
            LAMP[i] = Registry.register(Registries.BLOCK,
                    Identifier.of(Harbor.MOD_ID, "lamp_" + n),
                    new ColoredLightBlock(AbstractBlock.Settings.create()
                            .strength(0.4f).luminance(s -> 15)
                            .sounds(BlockSoundGroup.GLASS), rgb, false));
            LAMP_ITEM[i] = Registry.register(Registries.ITEM,
                    Identifier.of(Harbor.MOD_ID, "lamp_" + n),
                    new BlockItem(LAMP[i], new Item.Settings()));

            // ── lumière invisible : light block coloré ────────────────────────
            LIGHT[i] = Registry.register(Registries.BLOCK,
                    Identifier.of(Harbor.MOD_ID, "light_" + n),
                    new ColoredLightBlock(AbstractBlock.Settings.create()
                            .noCollision().breakInstantly().luminance(s -> 15)
                            .dropsNothing().noBlockBreakParticles()
                            .replaceable(), rgb, true));
            LIGHT_ITEM[i] = Registry.register(Registries.ITEM,
                    Identifier.of(Harbor.MOD_ID, "light_" + n),
                    new BlockItem(LIGHT[i], new Item.Settings().rarity(net.minecraft.util.Rarity.UNCOMMON)));

            COLORS.put(TORCH[i], rgb);
            COLORS.put(LAMP[i], rgb);
            COLORS.put(LIGHT[i], rgb);
            TORCHES.add(TORCH[i]);
            INVISIBLE.add(LIGHT[i]);
        }

        // onglet créatif dédié : 💡 Lumières Harbor
        RegistryKey<ItemGroup> key = RegistryKey.of(RegistryKeys.ITEM_GROUP,
                Identifier.of(Harbor.MOD_ID, "harbor_lights"));
        Registry.register(Registries.ITEM_GROUP, key, FabricItemGroup.builder()
                .icon(() -> new ItemStack(LAMP_ITEM[3]))
                .displayName(Text.literal("⚓ Harbor — Lumières"))
                .entries((context, entries) -> {
                    for (Item it : TORCH_ITEM) entries.add(it);
                    for (Item it : LAMP_ITEM) entries.add(it);
                    for (Item it : LIGHT_ITEM) entries.add(it);
                })
                .build());
    }
}
