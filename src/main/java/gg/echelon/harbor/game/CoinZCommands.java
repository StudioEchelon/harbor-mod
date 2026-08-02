package gg.echelon.harbor.game;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import gg.echelon.harbor.game.perms.Perms;
import gg.echelon.harbor.network.CoinzSendPayload;
import gg.echelon.harbor.network.CoinzUiPayload;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;

/**
 * Commandes CoinZ.
 * <ul>
 *   <li>{@code /coinz} — ouvre le PORTEFEUILLE (écran client, accessible à tous,
 *       également câblé par le hub). Le nœud sans argument existait déjà (il
 *       affichait le solde en chat) : on ne fait qu'en changer l'exécutable,
 *       donc aucun conflit de routage Brigadier avec les sous-commandes.</li>
 *   <li>{@code /coinz give|take|set <joueur> <n>} — admin, nœud de permission
 *       {@code harbor.coinz.admin} (via {@link Perms}). Inchangé.</li>
 * </ul>
 * Porte aussi le réseau du portefeuille : {@link CoinzUiPayload} (S2C) et
 * {@link CoinzSendPayload} (C2S, envoi de CoinZ entre joueurs).
 */
public final class CoinZCommands {

    public static final String PERM = "harbor.coinz.admin";

    /** taille du classement transmis à l'écran (au-delà, personne ne défile). */
    private static final int TOP_SIZE = 50;

    private CoinZCommands() {}

    public static void init() {
        PayloadTypeRegistry.playS2C().register(CoinzUiPayload.ID, CoinzUiPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(CoinzSendPayload.ID, CoinzSendPayload.CODEC);

        // ── envoi de CoinZ depuis l'écran : TOUT est revérifié ici ──────────
        ServerPlayNetworking.registerGlobalReceiver(CoinzSendPayload.ID, (payload, ctx) ->
                ctx.player().server.execute(() -> handleSend(ctx.player(), payload)));

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(literal("coinz")
                        // /coinz seul : ouvre le portefeuille (accessible à tous)
                        .executes(ctx -> open(ctx.getSource()))
                        // sous-commandes admin (protégées par le nœud de perm)
                        .then(op("give", 0).requires(Perms.req(PERM)))
                        .then(op("take", 1).requires(Perms.req(PERM)))
                        .then(op("set", 2).requires(Perms.req(PERM)))));
    }

    // ══ PORTEFEUILLE ══════════════════════════════════════════════════════

    /** /coinz : ouvre l'écran portefeuille. */
    private static int open(net.minecraft.server.command.ServerCommandSource src) {
        ServerPlayerEntity pl = src.getPlayer();
        if (pl == null) { src.sendError(Text.literal("Réservé aux joueurs.")); return 0; }
        sendUi(pl, "", "", false);
        return 1;
    }

    /** pousse (ou rafraîchit) l'état du portefeuille vers un joueur. */
    public static void sendUi(ServerPlayerEntity pl, String fbKey, String fbArg, boolean fbOk) {
        if (pl == null) return;
        UUID me = pl.getUuid();
        // le portefeuille met l'OR en vedette (solde, classement, envoi) et
        // transmet le solde CoinZ premium pour l'encart secondaire.
        List<CoinzUiPayload.Entry> rows = new ArrayList<>();
        for (Object[] r : Gold.top(TOP_SIZE)) {
            UUID id = (UUID) r[0];
            rows.add(new CoinzUiPayload.Entry((String) r[1], (Long) r[2], id.equals(me)));
        }
        ServerPlayNetworking.send(pl, new CoinzUiPayload(
                Gold.balance(me), CoinZ.balance(me), Gold.rank(me), rows,
                fbKey == null ? "" : fbKey, fbArg == null ? "" : fbArg, fbOk));
    }

    /**
     * Traite un envoi demandé par l'écran. Le client n'est JAMAIS cru : format
     * du pseudo, existence du destinataire, montant strictement positif et
     * borné à l'int, non-auto-envoi et solde suffisant sont tous revérifiés ici,
     * puis {@link Economy#pay} refait ses propres contrôles (débit atomique via
     * {@code CoinZ.trySpend}).
     */
    private static void handleSend(ServerPlayerEntity pl, CoinzSendPayload p) {
        if (pl == null) return;
        String name = p.target() == null ? "" : p.target().trim();
        long amount = p.amount();

        if (!name.matches("[A-Za-z0-9_]{1,16}")) {
            sendUi(pl, "harbor.ui.coinz.fb.unknown", name.isEmpty() ? "?" : name, false);
            return;
        }
        if (amount <= 0 || amount > Integer.MAX_VALUE) {
            sendUi(pl, "harbor.ui.coinz.fb.amount", "", false);
            return;
        }
        UUID to = CoinZ.resolve(name);
        if (to == null) {
            sendUi(pl, "harbor.ui.coinz.fb.unknown", name, false);
            return;
        }
        if (to.equals(pl.getUuid())) {
            sendUi(pl, "harbor.ui.coinz.fb.self", "", false);
            return;
        }
        if (Gold.balance(pl.getUuid()) < amount) {
            sendUi(pl, "harbor.ui.coinz.fb.funds", Gold.format(Gold.balance(pl.getUuid())), false);
            return;
        }
        // logique de transfert : celle de /pay (en OR), pas une copie
        if (Economy.pay(pl, name, (int) amount) == 1) {
            sendUi(pl, "harbor.ui.coinz.fb.sent",
                    Gold.format(amount) + " " + Gold.SYMBOL + " → " + Gold.nameOf(to), true);
        } else {
            sendUi(pl, "harbor.ui.coinz.fb.failed", "", false);
        }
    }

    // ══ ADMIN (inchangé) ══════════════════════════════════════════════════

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
        CoinZ.flushNow();   // argent réel (admin) : durabilité immédiate
        String verb = mode == 0 ? "crédité de" : mode == 1 ? "débité de" : "fixé à";
        // DA premium : ❖ lilas (§d), pour ne jamais confondre avec l'Or ⛃ doré
        src.sendFeedback(() -> Text.literal("§d❖ " + CoinZ.nameOf(id) + " " + verb + " "
                + CoinZ.format(amount) + " CoinZ §7(solde : " + CoinZ.format(bal) + ")"), true);
        ServerPlayerEntity pl = CoinZ.server() != null ? CoinZ.server().getPlayerManager().getPlayer(id) : null;
        if (pl != null && mode != 1) {
            Notify.action(pl, Text.literal("§d❖ §fTon solde CoinZ est maintenant de §d" + CoinZ.format(bal)));
        }
        if (pl != null) {
            Notices.toast(pl, "❖", "toast.harbor.coinz.balance", CoinZ.format(bal), Notices.GOLD);
        }
        return 1;
    }
}
