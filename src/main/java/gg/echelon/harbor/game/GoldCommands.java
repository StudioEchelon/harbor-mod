package gg.echelon.harbor.game;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import gg.echelon.harbor.game.perms.PermNodes;
import gg.echelon.harbor.game.perms.Perms;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;

import java.util.UUID;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;

/**
 * Commandes de l'OR — jumelles des commandes CoinZ.
 * <ul>
 *   <li>{@code /or} — alias de solde (même sortie que /balance) ;</li>
 *   <li>{@code /or give|take|set <joueur> <n>} — admin, nœud
 *       {@link PermNodes#GOLD_ADMIN} ({@code harbor.gold.admin}, déclaré dans
 *       PermNodes à côté de {@code harbor.coinz.admin}).</li>
 * </ul>
 */
public final class GoldCommands {

    private GoldCommands() {}

    public static void init() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(literal("or")
                        .executes(ctx -> Economy.balanceOf(ctx.getSource().getPlayer(), null))
                        .then(op("give", 0).requires(Perms.req(PermNodes.GOLD_ADMIN)))
                        .then(op("take", 1).requires(Perms.req(PermNodes.GOLD_ADMIN)))
                        .then(op("set", 2).requires(Perms.req(PermNodes.GOLD_ADMIN)))));
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<net.minecraft.server.command.ServerCommandSource> op(String verb, int mode) {
        return literal(verb).then(argument("joueur", StringArgumentType.word()).suggests(Suggest.PLAYERS)
                .then(argument("montant", IntegerArgumentType.integer(0))
                        .executes(ctx -> run(ctx.getSource(),
                                StringArgumentType.getString(ctx, "joueur"),
                                IntegerArgumentType.getInteger(ctx, "montant"), mode))));
    }

    private static int run(net.minecraft.server.command.ServerCommandSource src, String name, int amount, int mode) {
        UUID id = Gold.resolve(name);
        if (id == null) { src.sendError(Text.literal("Joueur inconnu : " + name)); return 0; }
        long bal = switch (mode) {
            case 0 -> Gold.add(id, amount);
            case 1 -> Gold.add(id, -amount);
            default -> Gold.set(id, amount);
        };
        String verb = mode == 0 ? "crédité de" : mode == 1 ? "débité de" : "fixé à";
        src.sendFeedback(() -> Text.literal("§6⛃ " + Gold.nameOf(id) + " " + verb + " "
                + Gold.format(amount) + " Or §7(solde : " + Gold.format(bal) + ")"), true);
        ServerPlayerEntity pl = Gold.server() != null ? Gold.server().getPlayerManager().getPlayer(id) : null;
        if (pl != null && mode != 1) {
            pl.sendMessage(Text.literal("§6⛃ §fTon solde d'Or est maintenant de §6" + Gold.format(bal)), false);
        }
        if (pl != null) {
            Notices.toast(pl, "⛃", "toast.harbor.gold.balance", Gold.format(bal), Notices.GOLD);
        }
        return 1;
    }
}
