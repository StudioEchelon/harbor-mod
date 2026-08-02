package gg.echelon.harbor.item;

import gg.echelon.harbor.game.Lab;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.world.World;

/**
 * JETON DE LABORATOIRE — item ÉPIQUE brillant. Clic droit : consomme le jeton
 * et crédite un « débloquage gratuit » au joueur (compteur persisté dans
 * {@link Lab}, clé JSON optionnelle {@code tk}, pattern des clés arm/sh/sg).
 *
 * <p>Au labo, avec ≥ 1 jeton crédité : le bouton RECHERCHER devient
 * « GRATUIT (jeton) », la recherche est INSTANTANÉE (pas de timer) et les rangs
 * d'ARMEMENT se paient au jeton au lieu de l'Or. Tout est validé serveur.</p>
 *
 * <p>Drop : caisses (rare ~3 %, {@link gg.echelon.harbor.game.Crates}) et
 * donjons (hook {@code bonusTokenDrop} quand il sera posé).</p>
 */
public class LabTokenItem extends Item {

    public LabTokenItem(Settings settings) { super(settings); }

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
        ItemStack stack = user.getStackInHand(hand);
        if (world instanceof ServerWorld sw && user instanceof ServerPlayerEntity sp) {
            stack.decrement(1);
            int total = Lab.creditTokens(sp, 1);
            // Un joueur peut très bien tomber sur ce jeton AVANT d'avoir vu un
            // laboratoire : le message doit donc dire ce qu'est le labo et
            // comment y accéder, pas seulement « crédité ».
            gg.echelon.harbor.game.Notify.info(sp, Text.literal("§d⚗ §fJETON DE LABORATOIRE §7crédité. "
                    + "§8(solde : " + total + ")"));
            gg.echelon.harbor.game.Notify.info(sp, Text.literal(
                    "§7Le §dlaboratoire§7 est le bloc de recherche de ton radeau : il achète des "
                    + "§faméliorations permanentes§7 (rendement, vitesse, armement). "
                    + "Craft le §fLaboratoire§7, pose-le §fsur ton propre radeau§7, puis clic droit "
                    + "— ou tape §d/labo§7."));
            gg.echelon.harbor.game.Notify.info(sp, Text.literal(
                    "§7Avec un jeton, la prochaine amélioration est §dGRATUITE et instantanée§7 "
                    + "(pas de timer, pas d'Or)."));
            sw.playSound(null, sp.getBlockPos(), SoundEvents.BLOCK_BREWING_STAND_BREW,
                    SoundCategory.PLAYERS, 0.9f, 1.4f);
            sw.playSound(null, sp.getBlockPos(), SoundEvents.ENTITY_PLAYER_LEVELUP,
                    SoundCategory.PLAYERS, 0.5f, 1.6f);
            sw.spawnParticles(ParticleTypes.WITCH, sp.getX(), sp.getY() + 1.2, sp.getZ(),
                    18, 0.4, 0.5, 0.4, 0.02);
        }
        return TypedActionResult.success(stack, world.isClient);
    }
}
