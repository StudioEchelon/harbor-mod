package gg.echelon.harbor.item;

import gg.echelon.harbor.game.DungeonBuilder;
import gg.echelon.harbor.game.DungeonTypes;
import gg.echelon.harbor.game.Dungeons;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.network.packet.s2c.play.SubtitleS2CPacket;
import net.minecraft.network.packet.s2c.play.TitleFadeS2CPacket;
import net.minecraft.network.packet.s2c.play.TitleS2CPacket;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * CARTE DE DONJON — le sésame JOUEUR des donjons (les portails restent gated
 * staff). Clic droit : creuse une arène pirate à usage unique loin sous les
 * pieds du joueur (réutilise {@link DungeonBuilder}), l'y téléporte et lance la
 * run ({@link Dungeons#start}). Retour au point d'usage à la victoire.
 *
 * <p>La carte est CONSOMMÉE à l'ouverture (ticket unique). Type de donjon et
 * difficulté tirés au sort pour la rejouabilité.</p>
 */
public class DungeonMapItem extends Item {

    public DungeonMapItem(Settings settings) { super(settings); }

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
        ItemStack stack = user.getStackInHand(hand);
        if (world.isClient) return TypedActionResult.success(stack);
        ServerPlayerEntity pl = (ServerPlayerEntity) user;
        ServerWorld sw = (ServerWorld) world;

        // déjà en donjon : la carte ne fait rien (pas de gaspillage).
        if (Dungeons.active(pl)) {
            pl.sendMessage(Text.literal("§c⚓ Tu es déjà dans un donjon."), true);
            return TypedActionResult.fail(stack);
        }

        // tirage : l'un des 10 donjons pirates + difficulté 1-3.
        int type = sw.random.nextInt(DungeonTypes.ALL.length);
        int difficulty = 1 + sw.random.nextInt(3);
        var dt = DungeonTypes.ALL[type];

        // point de retour = ici (le joueur revient où il a lu la carte).
        BlockPos returnPos = pl.getBlockPos();

        // arène creusée loin sous les pieds, dans le monde courant (océan compris) —
        // même logique que la création de portail.
        int arenaY = Math.max(sw.getBottomY() + 12, returnPos.getY() - 45);
        BlockPos arenaCenter = new BlockPos(returnPos.getX(), arenaY, returnPos.getZ());
        BlockPos dest = DungeonBuilder.buildPirate(sw, arenaCenter, type);

        // téléportation dans l'arène + mise en scène.
        sw.spawnParticles(ParticleTypes.REVERSE_PORTAL,
                pl.getX(), pl.getY() + 1.2, pl.getZ(), 60, 0.5, 1.0, 0.5, 0.12);
        pl.teleport(sw, dest.getX() + 0.5, dest.getY(), dest.getZ() + 0.5, pl.getYaw(), pl.getPitch());
        sw.spawnParticles(ParticleTypes.REVERSE_PORTAL,
                dest.getX() + 0.5, dest.getY() + 1.2, dest.getZ() + 0.5, 60, 0.5, 1.0, 0.5, 0.12);
        sw.playSound(null, dest, SoundEvents.BLOCK_END_PORTAL_SPAWN, SoundCategory.BLOCKS, 0.7f, 1.25f);
        sw.playSound(null, dest, SoundEvents.ENTITY_PLAYER_LEVELUP, SoundCategory.PLAYERS, 0.7f, 0.9f);

        pl.networkHandler.sendPacket(new TitleFadeS2CPacket(8, 45, 12));
        pl.networkHandler.sendPacket(new TitleS2CPacket(Text.literal("§b⚔ DONJON ⚔")));
        pl.networkHandler.sendPacket(new SubtitleS2CPacket(
                Text.literal("§f" + dt.name() + "  §6" + "✦".repeat(Math.max(1, difficulty)))));
        pl.sendMessage(Text.literal("§6☠ " + dt.name() + " §7— " + dt.slogan()), false);

        // lance la run : salves + boss, retour au point d'usage à la fin.
        Dungeons.start(pl, dt.name(), difficulty, arenaCenter.up(), returnPos, type);

        stack.decrement(1);   // ticket consommé
        return TypedActionResult.success(stack);
    }
}
