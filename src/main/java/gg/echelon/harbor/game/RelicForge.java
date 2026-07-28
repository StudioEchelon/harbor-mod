package gg.echelon.harbor.game;

import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.HarborFisher;
import gg.echelon.harbor.HarborOres;
import gg.echelon.harbor.block.RelicForgeBlock;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.block.AbstractBlock;
import net.minecraft.block.Block;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.BlockSoundGroup;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;
import net.minecraft.util.Rarity;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.List;

/**
 * LA FORGE DES RELIQUES — la station où le joueur ACHÈTE le palier suivant de
 * sa relique de métier ({@link JobRelics}).
 *
 * <h2>Pourquoi une station dédiée, et pas l'enclume émeraude</h2>
 * <p>L'{@link EmeraldAnvil} a une économie fermée (elle mange des ÉMERAUDES,
 * c'est son thème) et un domaine fermé (les enchantements Émeraude), avec un
 * écran client déjà bâti autour de ses cinq opérations. Y greffer une sixième
 * opération à monnaie différente (Or + matériaux de métier) aurait brouillé les
 * deux systèmes et forcé une refonte de son écran. La Table de Runes de son
 * côté est un socle à runes, avec inventaire et fusion automatique : encore
 * une autre grammaire. La montée de palier d'une relique est une action
 * UNIQUE, sur UN objet, avec UNE confirmation — elle n'a pas besoin d'un écran,
 * elle a besoin d'un geste. D'où : bloc dédié, relique en main, clic droit.</p>
 *
 * <h2>Le geste</h2>
 * <ul>
 *   <li><b>Clic droit, relique en main</b> — tente la montée : vérifie le
 *       niveau de métier (prérequis), débite l'Or et les matériaux, grave le
 *       palier sur l'objet, et déclenche le feedback (titre, sons, particules,
 *       modèle qui change).</li>
 *   <li><b>Sneak + clic droit</b> — devis : le coût exact du palier suivant et
 *       ce qui manque, sans rien dépenser.</li>
 * </ul>
 *
 * <p><b>Autorité 100 % serveur</b> : tout est décidé ici, le client n'a rien à
 * envoyer (aucun paquet, donc aucune surface à tricher).</p>
 */
public final class RelicForge {

    private RelicForge() {}

    public static Block RELIC_FORGE;
    public static Item RELIC_FORGE_ITEM;

    // ══════════════════════ barème (paliers 2 → 5) ═══════════════════════════

    /** Or exigé pour atteindre le palier {@code t} (2..5). */
    public static long goldCost(int t) {
        return switch (t) { case 2 -> 1_500L; case 3 -> 4_000L; case 4 -> 9_000L;
                            case 5 -> 20_000L; default -> 0L; };
    }

    /** quantité de matériau de MÉTIER exigée au palier {@code t}. */
    public static int matCost(int t) {
        return switch (t) { case 2 -> 8; case 3 -> 20; case 4 -> 40; case 5 -> 64; default -> 0; };
    }

    /** quantité d'échelonium (le métal des reliques) exigée au palier {@code t}. */
    public static int echCost(int t) {
        return switch (t) { case 2 -> 0; case 3 -> 2; case 4 -> 6; case 5 -> 16; default -> 0; };
    }

    /**
     * Matériau thématique du métier — chaque relique se nourrit de ce que son
     * métier récolte : le mineur paie en diamants, le bûcheron en ambre (la
     * résine fossile des arbres), le chasseur en rhodonite (rouge sang), le
     * pêcheur en nacre, l'agriculteur en malachite.
     */
    public static Item jobMaterial(Jobs.Job job) {
        return switch (job) {
            case MINEUR -> Items.DIAMOND;
            case BUCHERON -> HarborOres.AMBER.gem();
            case CHASSEUR -> HarborOres.RHODONITE.gem();
            case PECHEUR -> HarborFisher.NACRE;
            case AGRICULTEUR -> HarborOres.MALACHITE.gem();
        };
    }

    // ══════════════════════════ enregistrement ═══════════════════════════════

    public static void init() {
        RELIC_FORGE = Registry.register(Registries.BLOCK,
                Identifier.of(Harbor.MOD_ID, "relic_forge"),
                new RelicForgeBlock(AbstractBlock.Settings.create()
                        .strength(4.5f).sounds(BlockSoundGroup.ANVIL).requiresTool()));
        RELIC_FORGE_ITEM = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "relic_forge"),
                new BlockItem(RELIC_FORGE, new Item.Settings().rarity(Rarity.RARE)));

        ItemGroupEvents.modifyEntriesEvent(RegistryKey.of(RegistryKeys.ITEM_GROUP,
                Identifier.of(Harbor.MOD_ID, "harbor"))).register(e -> e.add(RELIC_FORGE_ITEM));
    }

    // ═══════════════════════════ le geste ════════════════════════════════════

    /** sneak + clic droit : devis, sans rien débiter. */
    public static void quote(ServerPlayerEntity pl, BlockPos pos) {
        ItemStack stack = pl.getMainHandStack();
        JobRelics.Relic relic = JobRelics.relicOf(stack);
        if (relic == null) { help(pl); return; }

        int cur = JobRelics.tierOf(stack);
        pl.sendMessage(Text.literal("✦ " + relic.relicName() + " — palier " + cur + "/"
                + JobRelics.MAX_TIER).formatted(Formatting.AQUA), false);
        if (cur >= JobRelics.MAX_TIER) {
            pl.sendMessage(Text.literal("★ Relique accomplie : plus rien à forger.")
                    .formatted(Formatting.GOLD), false);
            return;
        }
        int next = cur + 1;
        pl.sendMessage(Text.literal("▸ Palier " + next + " « " + relic.stageNames()[next - 1]
                + " » — " + relic.tierLines()[next - 1]).formatted(Formatting.WHITE), false);
        for (Text line : billLines(pl, relic, next)) pl.sendMessage(line, false);
    }

    /** clic droit : tente la montée d'un palier. */
    public static void upgrade(ServerPlayerEntity pl, BlockPos pos) {
        ItemStack stack = pl.getMainHandStack();
        JobRelics.Relic relic = JobRelics.relicOf(stack);
        if (relic == null) { help(pl); return; }

        int cur = JobRelics.tierOf(stack);
        if (cur >= JobRelics.MAX_TIER) {
            deny(pl, pos, "★ " + relic.relicName() + " est déjà accomplie (palier "
                    + JobRelics.MAX_TIER + "/" + JobRelics.MAX_TIER + ").");
            return;
        }
        int next = cur + 1;

        // ── PRÉREQUIS : le niveau de métier ouvre le palier, il ne le donne pas ──
        int need = JobRelics.TIER_LEVEL[next - 1];
        int have = Jobs.level(pl.getUuid(), relic.job());
        if (!pl.isCreative() && have < need) {
            deny(pl, pos, "🔒 " + Jobs.displayName(relic.job()) + " niveau " + need
                    + " requis pour le palier " + next + " (tu es niveau " + have + ").");
            return;
        }

        // ── PAIEMENT : rien n'est débité tant que TOUT n'est pas réuni ──
        Item mat = jobMaterial(relic.job());
        int matN = matCost(next), echN = echCost(next);
        long goldN = goldCost(next);
        if (!pl.isCreative()) {
            boolean okGold = Gold.balance(pl.getUuid()) >= goldN;
            boolean okMat = count(pl, mat) >= matN;
            boolean okEch = count(pl, HarborBlocks.ECHELONIUM) >= echN;
            if (!okGold || !okMat || !okEch) {
                deny(pl, pos, "⚒ Il manque de quoi forger le palier " + next + " :");
                for (Text line : billLines(pl, relic, next)) pl.sendMessage(line, false);
                return;
            }
            // débit atomique : l'Or d'abord (seul point réellement concurrent)
            if (!Gold.trySpend(pl.getUuid(), goldN)) {
                deny(pl, pos, "⚒ Solde insuffisant.");
                return;
            }
            Gold.flushNow();
            take(pl, mat, matN);
            take(pl, HarborBlocks.ECHELONIUM, echN);
        }

        JobRelics.setTier(stack, next);
        forgeFx(pl, pos);
        JobRelics.announce(pl, relic, next);
    }

    // ══════════════════════════ facture / stocks ═════════════════════════════

    /** les 3 lignes de coût, cochées ✔/✘ selon ce que le joueur a en poche. */
    private static List<Text> billLines(ServerPlayerEntity pl, JobRelics.Relic relic, int next) {
        List<Text> out = new ArrayList<>();
        Item mat = jobMaterial(relic.job());
        int lvNeed = JobRelics.TIER_LEVEL[next - 1];
        out.add(mark(Jobs.level(pl.getUuid(), relic.job()) >= lvNeed,
                Jobs.displayName(relic.job()) + " niveau " + lvNeed));
        out.add(mark(Gold.balance(pl.getUuid()) >= goldCost(next),
                Gold.format(goldCost(next)) + " Or  (" + Gold.format(Gold.balance(pl.getUuid())) + " en poche)"));
        int matN = matCost(next);
        out.add(mark(count(pl, mat) >= matN,
                matN + " × " + name(mat) + "  (" + count(pl, mat) + ")"));
        int echN = echCost(next);
        if (echN > 0) {
            out.add(mark(count(pl, HarborBlocks.ECHELONIUM) >= echN,
                    echN + " × " + name(HarborBlocks.ECHELONIUM)
                            + "  (" + count(pl, HarborBlocks.ECHELONIUM) + ")"));
        }
        return out;
    }

    private static Text mark(boolean ok, String label) {
        return Text.literal((ok ? "  ✔ " : "  ✘ ") + label)
                .formatted(ok ? Formatting.GREEN : Formatting.RED);
    }

    private static String name(Item item) {
        return item.getName().getString();
    }

    private static int count(ServerPlayerEntity pl, Item item) {
        PlayerInventory inv = pl.getInventory();
        int n = 0;
        for (int i = 0; i < inv.size(); i++) {
            ItemStack st = inv.getStack(i);
            if (st.isOf(item)) n += st.getCount();
        }
        return n;
    }

    /** retire {@code n} exemplaires (le stock a déjà été vérifié). */
    private static void take(ServerPlayerEntity pl, Item item, int n) {
        PlayerInventory inv = pl.getInventory();
        int left = n;
        for (int i = 0; i < inv.size() && left > 0; i++) {
            ItemStack st = inv.getStack(i);
            if (!st.isOf(item)) continue;
            int d = Math.min(left, st.getCount());
            st.decrement(d);
            left -= d;
        }
    }

    // ═════════════════════════════ feedback ══════════════════════════════════

    /** la forge elle-même : martèlement + gerbe au-dessus du bloc. */
    private static void forgeFx(ServerPlayerEntity pl, BlockPos pos) {
        var sw = pl.getServerWorld();
        sw.playSound(null, pos, SoundEvents.BLOCK_ANVIL_USE, SoundCategory.BLOCKS, 1.0f, 0.8f);
        sw.playSound(null, pos, SoundEvents.BLOCK_FIRE_EXTINGUISH, SoundCategory.BLOCKS, 0.7f, 1.4f);
        sw.spawnParticles(ParticleTypes.FLAME, pos.getX() + 0.5, pos.getY() + 1.05, pos.getZ() + 0.5,
                40, 0.35, 0.15, 0.35, 0.04);
        sw.spawnParticles(ParticleTypes.END_ROD, pos.getX() + 0.5, pos.getY() + 1.4, pos.getZ() + 0.5,
                60, 0.3, 0.5, 0.3, 0.12);
        sw.spawnParticles(ParticleTypes.ENCHANT, pos.getX() + 0.5, pos.getY() + 1.8, pos.getZ() + 0.5,
                80, 0.5, 0.6, 0.5, 1.0);
    }

    private static void help(ServerPlayerEntity pl) {
        pl.sendMessage(Text.literal("⚒ Forge des Reliques — tiens ta relique de métier en main "
                        + "et clique droit pour forger le palier suivant (sneak = devis).")
                .formatted(Formatting.GOLD), false);
    }

    private static void deny(ServerPlayerEntity pl, BlockPos pos, String msg) {
        pl.sendMessage(Text.literal(msg).formatted(Formatting.RED), false);
        pl.getServerWorld().playSound(null, pos, SoundEvents.BLOCK_ANVIL_LAND,
                SoundCategory.BLOCKS, 0.35f, 1.5f);
    }
}
