package gg.echelon.harbor.game;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;

/**
 * /bottlexp [n] — convertit l'XP du joueur en Bouteilles d'expérience.
 * 10 points d'XP par bouteille (la bouteille vanilla rend 3-11, ~7 en moyenne :
 * légère taxe, pas de dupe possible). Sans argument : convertit tout l'XP.
 */
public final class BottleXp {

    /** coût en points d'XP d'une bouteille. */
    private static final int COST = 10;

    private BottleXp() {}

    public static void init() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> dispatcher.register(
                literal("bottlexp")
                        .executes(ctx -> convert(ctx.getSource().getPlayer(), Integer.MAX_VALUE))
                        .then(argument("nombre", IntegerArgumentType.integer(1, 2304))
                                .executes(ctx -> convert(ctx.getSource().getPlayer(),
                                        IntegerArgumentType.getInteger(ctx, "nombre"))))));
    }

    /** total de points d'XP du joueur (niveaux + barre en cours). */
    private static int totalXp(ServerPlayerEntity pl) {
        int lvl = pl.experienceLevel;
        int points;
        if (lvl >= 32) points = (int) (4.5 * lvl * lvl - 162.5 * lvl + 2220);
        else if (lvl >= 17) points = (int) (2.5 * lvl * lvl - 40.5 * lvl + 360);
        else points = lvl * lvl + 6 * lvl;
        return points + Math.round(pl.experienceProgress * pl.getNextLevelExperience());
    }

    private static int convert(ServerPlayerEntity pl, int wanted) {
        if (pl == null) return 0;
        int total = totalXp(pl);
        int max = total / COST;
        if (max <= 0) {
            pl.sendMessage(Text.literal("§c✦ Pas assez d'XP — il faut au moins " + COST + " points."), true);
            return 0;
        }
        int n = Math.min(wanted, max);
        pl.addExperience(-n * COST);

        // donne les bouteilles (drop au sol si inventaire plein)
        int remaining = n;
        while (remaining > 0) {
            int stack = Math.min(64, remaining);
            remaining -= stack;
            ItemStack items = new ItemStack(Items.EXPERIENCE_BOTTLE, stack);
            if (!pl.getInventory().insertStack(items)) {
                pl.dropItem(items, false);
            }
        }

        pl.getWorld().playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_EXPERIENCE_ORB_PICKUP,
                SoundCategory.PLAYERS, 0.8f, 0.6f);
        pl.sendMessage(Text.literal("§a✦ " + n + " bouteille" + (n > 1 ? "s" : "")
                + " d'XP §7(" + (n * COST) + " points convertis)"), true);
        return n;
    }
}
