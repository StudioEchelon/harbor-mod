package gg.echelon.harbor.game;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import gg.echelon.harbor.game.perms.Perms;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;

import java.util.UUID;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;

/**
 * Commande admin CoinZ : {@code /coinz give|take|set <joueur> <n>}.
 * Nœud de permission {@code harbor.coinz.admin} (via {@link Perms}). Fonctionne
 * même joueur hors ligne (résolution pseudo → UUID par l'usercache).
 */
public final class CoinZCommands {

    public static final String PERM = "harbor.coinz.admin";

    private CoinZCommands() {}

    public static void init() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(literal("coinz")
                        // /coinz seul : affiche SON solde (accessible à tous, câblé par le hub)
                        .executes(ctx -> balance(ctx.getSource()))
                        // sous-commandes admin (protégées par le nœud de perm)
                        .then(op("give", 0).requires(Perms.req(PERM)))
                        .then(op("take", 1).requires(Perms.req(PERM)))
                        .then(op("set", 2).requires(Perms.req(PERM)))));
    }

    /** /coinz : affiche le solde CoinZ du joueur qui exécute. */
    private static int balance(net.minecraft.server.command.ServerCommandSource src) {
        ServerPlayerEntity pl = src.getPlayer();
        if (pl == null) { src.sendError(Text.literal("Réservé aux joueurs.")); return 0; }
        long bal = CoinZ.balance(pl.getUuid());
        src.sendFeedback(() -> CoinZ.display(bal), false);
        return 1;
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<net.minecraft.server.command.ServerCommandSource> op(String verb, int mode) {
        return literal(verb).then(argument("joueur", StringArgumentType.word()).suggests(Suggest.PLAYERS)
                .then(argument("montant", IntegerArgumentType.integer(0))
                        .executes(ctx -> run(ctx.getSource(),
                                StringArgumentType.getString(ctx, "joueur"),
                                IntegerArgumentType.getInteger(ctx, "montant"), mode))));
    }

    private static int run(net.minecraft.server.command.ServerCommandSource src, String name, int amount, int mode) {
        UUID id = CoinZ.resolve(name);
        if (id == null) { src.sendError(Text.literal("Joueur inconnu : " + name)); return 0; }
        long bal = switch (mode) {
            case 0 -> CoinZ.add(id, amount);
            case 1 -> CoinZ.add(id, -amount);
            default -> CoinZ.set(id, amount);
        };
        String verb = mode == 0 ? "crédité de" : mode == 1 ? "débité de" : "fixé à";
        src.sendFeedback(() -> Text.literal("§6⛃ " + CoinZ.nameOf(id) + " " + verb + " "
                + CoinZ.format(amount) + " CoinZ §7(solde : " + CoinZ.format(bal) + ")"), true);
        ServerPlayerEntity pl = CoinZ.server() != null ? CoinZ.server().getPlayerManager().getPlayer(id) : null;
        if (pl != null && mode != 1) {
            pl.sendMessage(Text.literal("§6⛃ §fTon solde CoinZ est maintenant de §6" + CoinZ.format(bal)), false);
        }
        if (pl != null) {
            Notices.toast(pl, "⛃", "toast.harbor.coinz.balance", CoinZ.format(bal), Notices.GOLD);
        }
        return 1;
    }
}
