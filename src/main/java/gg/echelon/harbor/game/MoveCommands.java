package gg.echelon.harbor.game;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;

/**
 * VITESSE de marche / de vol, façon Essentials. /speed &lt;0-10&gt; règle les deux,
 * /speed walk|fly &lt;0-10&gt; cible l'une des deux. Bornes raisonnables (1 = vanilla).
 * Réservé aux op (niveau 2). Le /fly existe déjà dans {@link Essentials}.
 */
public final class MoveCommands {

    private static final float DEFAULT_WALK = 0.1f, DEFAULT_FLY = 0.05f;

    private MoveCommands() {}

    public static void init() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(literal("speed").requires(gg.echelon.harbor.game.perms.Perms.req(gg.echelon.harbor.game.perms.PermNodes.SPEED))
                        .then(argument("val", IntegerArgumentType.integer(0, 10))
                                .executes(ctx -> set(ctx.getSource().getPlayer(),
                                        IntegerArgumentType.getInteger(ctx, "val"), true, true)))
                        .then(literal("walk").then(argument("val", IntegerArgumentType.integer(0, 10))
                                .executes(ctx -> set(ctx.getSource().getPlayer(),
                                        IntegerArgumentType.getInteger(ctx, "val"), true, false))))
                        .then(literal("fly").then(argument("val", IntegerArgumentType.integer(0, 10))
                                .executes(ctx -> set(ctx.getSource().getPlayer(),
                                        IntegerArgumentType.getInteger(ctx, "val"), false, true))))));
    }

    private static int set(ServerPlayerEntity pl, int val, boolean walk, boolean fly) {
        if (pl == null) return 0;
        if (walk) pl.getAbilities().setWalkSpeed(Math.min(1f, DEFAULT_WALK * val));
        if (fly) pl.getAbilities().setFlySpeed(Math.min(1f, DEFAULT_FLY * val));
        pl.sendAbilitiesUpdate();
        String what = walk && fly ? "marche+vol" : walk ? "marche" : "vol";
        pl.sendMessage(Text.literal("🏃 ").setStyle(Chat.style(0x54C8E6))
                .append(Text.literal("Vitesse " + what + " réglée sur " + val + (val == 1 ? " (défaut)." : "."))
                        .setStyle(Chat.style(0xE8F5EC))), false);
        Notices.toast(pl, "🏃", "toast.harbor.speed", what + " " + val, Notices.TEAL);
        return 1;
    }
}
