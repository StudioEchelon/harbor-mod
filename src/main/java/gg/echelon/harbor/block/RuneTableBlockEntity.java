package gg.echelon.harbor.block;

import gg.echelon.harbor.HarborRunes;
import gg.echelon.harbor.game.Gold;
import gg.echelon.harbor.game.Runes;
import gg.echelon.harbor.item.RuneItem;
import gg.echelon.harbor.screen.MachineKind;
import net.minecraft.block.BlockState;
import net.minecraft.item.ItemStack;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

/**
 * TABLE DE RUNES — slot 0 = équipement, slot 1 = rune. Dès que les deux sont
 * remplis ET que le premier joueur à portée a assez d'Or, la fusion se fait
 * automatiquement (façon autel) : la rune est consommée, l'Or débité, la rune
 * ajoutée à l'équipement (recalcul attributs via {@link Runes#recompute}).
 * Aucun bouton nécessaire → réutilise tel quel l'écran machine générique.
 *
 * <p>Retrait : clic droit sur la table, main vide, en SNEAK → retire la
 * dernière rune de l'équipement en slot 0 contre {@link Runes#REMOVE_COST}
 * Or (la rune est détruite, pas récupérée — sink économique volontaire).</p>
 */
public class RuneTableBlockEntity extends MachineBlockEntity {

    public RuneTableBlockEntity(BlockPos pos, BlockState state) {
        super(HarborRunes.RUNE_TABLE_BE, pos, state, MachineKind.RUNE_TABLE.slotCount());
    }

    @Override public MachineKind kind() { return MachineKind.RUNE_TABLE; }
    @Override public int progress() { return 0; }
    @Override public int progressMax() { return 1; }

    void tickServer() {
        if (!(getWorld() instanceof ServerWorld world)) return;
        ItemStack gear = input(0);
        ItemStack rune = input(1);
        if (gear.isEmpty() || rune.isEmpty()) return;
        if (!Runes.isRuneable(gear) || !(rune.getItem() instanceof RuneItem ri)) return;
        if (!Runes.canAdd(gear, ri.effect)) return;

        ServerPlayerEntity player = nearestPlayer(world);
        if (player == null) return;
        int cost = ri.effect.applyCost;
        if (Gold.balance(player.getUuid()) < cost) return;

        Gold.add(player.getUuid(), -cost);
        Runes.add(gear, ri.effect);
        rune.decrement(1);
        markDirty();
        world.playSound(null, pos, SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, SoundCategory.BLOCKS, 1f, 1.2f);
        player.sendMessage(Text.literal("§d✦ §f" + ri.effect.label + " §7appliquée §8(§6-" + cost + "⛃§8)"), true);
    }

    /** retrait de la dernière rune de slot 0, contre Or, à l'appel du bloc (onUse sneak). */
    public boolean removeLastRune(ServerPlayerEntity player) {
        ItemStack gear = input(0);
        if (gear.isEmpty() || Runes.getRunes(gear).isEmpty()) return false;
        if (Gold.balance(player.getUuid()) < Runes.REMOVE_COST) {
            player.sendMessage(Text.literal("§cOr insuffisant pour retirer une rune (§6"
                    + Runes.REMOVE_COST + "⛃§c)."), true);
            return false;
        }
        Gold.add(player.getUuid(), -Runes.REMOVE_COST);
        Runes.RuneEffect removed = Runes.removeLast(gear);
        markDirty();
        if (getWorld() instanceof ServerWorld sw) {
            sw.playSound(null, pos, SoundEvents.BLOCK_AMETHYST_BLOCK_BREAK, SoundCategory.BLOCKS, 1f, 0.8f);
        }
        if (removed != null) {
            player.sendMessage(Text.literal("§7Rune §f" + removed.label + " §7retirée §8(détruite, §6-"
                    + Runes.REMOVE_COST + "⛃§8)"), true);
        }
        return true;
    }

    private ServerPlayerEntity nearestPlayer(ServerWorld world) {
        return world.getPlayers().stream()
                .filter(p -> p.squaredDistanceTo(Vec3d.ofCenter(pos)) <= 64.0)
                .min((a, b) -> Double.compare(a.squaredDistanceTo(Vec3d.ofCenter(pos)),
                        b.squaredDistanceTo(Vec3d.ofCenter(pos))))
                .orElse(null);
    }
}
