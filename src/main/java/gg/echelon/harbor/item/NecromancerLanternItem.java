package gg.echelon.harbor.item;

import gg.echelon.harbor.entity.AlliedSkeletonEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.tooltip.TooltipType;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.world.World;

import java.util.List;

/**
 * LANTERNE DE NÉCROMANCIEN — clic droit : trois {@link AlliedSkeletonEntity}
 * sortent de l'écume et se battent POUR le joueur pendant ~60 s.
 *
 * <p>Garde-fous (l'item est fait pour être spammé, il ne doit pas l'être) :</p>
 * <ul>
 *   <li>{@link #MAX_ALLIES} alliés vivants MAXIMUM par joueur — le comptage se
 *       fait sur l'{@code ownerId}, donc deux joueurs côte à côte ont chacun
 *       leur quota et personne ne bloque personne ;</li>
 *   <li>cooldown de {@link #COOLDOWN} ticks posé sur l'ITEM (donc partagé par
 *       toutes les lanternes de l'inventaire — pas de contournement en en
 *       portant deux) ;</li>
 *   <li>durée de vie côté entité : même si le serveur redémarre, les alliés
 *       s'éteignent (compteur persisté en NBT).</li>
 * </ul>
 */
public class NecromancerLanternItem extends Item {

    /** alliés simultanés par joueur. */
    public static final int MAX_ALLIES = 3;
    /** ~90 s entre deux invocations. */
    public static final int COOLDOWN = 1800;
    /** rayon de comptage des alliés déjà en vie. */
    private static final double COUNT_RADIUS = 64.0;

    public NecromancerLanternItem(Settings settings) {
        super(settings);
    }

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
        ItemStack stack = user.getStackInHand(hand);
        if (world.isClient) return TypedActionResult.success(stack, true);

        ServerWorld sw = (ServerWorld) world;
        List<AlliedSkeletonEntity> mine = sw.getEntitiesByClass(AlliedSkeletonEntity.class,
                user.getBoundingBox().expand(COUNT_RADIUS),
                a -> a.isAlive() && user.getUuid().equals(a.ownerId()));
        int room = MAX_ALLIES - mine.size();
        if (room <= 0) {
            user.sendMessage(Text.literal("§bLa lanterne §7— vos âmes veillent déjà."), true);
            return TypedActionResult.fail(stack);
        }

        int spawned = 0;
        for (int i = 0; i < room; i++) {
            AlliedSkeletonEntity ally = gg.echelon.harbor.HarborUndead.ALLIED_SKELETON.create(sw);
            if (ally == null) continue;
            double a = world.random.nextDouble() * Math.PI * 2;
            double r = 1.2 + world.random.nextDouble() * 1.6;
            double x = user.getX() + Math.cos(a) * r, z = user.getZ() + Math.sin(a) * r;
            ally.refreshPositionAndAngles(x, user.getY(), z, world.random.nextFloat() * 360f, 0);
            ally.setOwner(user, AlliedSkeletonEntity.DEFAULT_LIFE);
            sw.spawnEntity(ally);
            sw.spawnParticles(ParticleTypes.SOUL, x, user.getY() + 0.4, z, 30, 0.3, 0.8, 0.3, 0.05);
            sw.spawnParticles(ParticleTypes.SOUL_FIRE_FLAME, x, user.getY() + 1.0, z, 12, 0.2, 0.5, 0.2, 0.02);
            spawned++;
        }
        if (spawned == 0) return TypedActionResult.fail(stack);

        sw.playSound(null, user.getBlockPos(), SoundEvents.PARTICLE_SOUL_ESCAPE.value(),
                SoundCategory.PLAYERS, 1.2f, 0.7f);
        sw.playSound(null, user.getBlockPos(), SoundEvents.BLOCK_SOUL_SAND_BREAK,
                SoundCategory.PLAYERS, 1.0f, 0.5f);
        user.sendMessage(Text.literal("§b✦ §f" + spawned + " âme(s) répondent à l'appel."), true);

        // cooldown posé sur l'ITEM : couvre toutes les lanternes de l'inventaire
        user.getItemCooldownManager().set(this, COOLDOWN);
        return TypedActionResult.success(stack, false);
    }

    @Override
    public void appendTooltip(ItemStack stack, TooltipContext context,
                              List<Text> tooltip, TooltipType type) {
        tooltip.add(Text.literal("§7Invoque §b" + MAX_ALLIES + " squelettes alliés§7."));
        tooltip.add(Text.literal("§7Ils combattent vos agresseurs §8(~60 s)§7."));
        tooltip.add(Text.literal("§8Recharge : " + (COOLDOWN / 20) + " s"));
    }
}
