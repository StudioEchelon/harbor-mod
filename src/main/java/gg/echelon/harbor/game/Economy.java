package gg.echelon.harbor.game;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;

import java.util.List;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;

/**
 * ÉCONOMIE Essentials, branchée sur {@link Gold} — l'OR, monnaie d'échange
 * entre joueurs et de progression. Plus d'émeraude physique.
 * <ul>
 *   <li>/balance [joueur] (alias /bal, /money, /or) — solde d'Or (fonctionne hors ligne) ;</li>
 *   <li>/pay &lt;joueur&gt; &lt;montant&gt; — transfert d'Or entre soldes ;</li>
 *   <li>/baltop — classement des soldes d'Or (hors ligne inclus).</li>
 * </ul>
 * Affichage DA : ⛃ Or (0xFFD060). Les CoinZ premium (❖ lilas) vivent à part.
 */
public final class Economy {

    private static MinecraftServer server;

    private Economy() {}

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> server = s);

        net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry.playS2C()
                .register(gg.echelon.harbor.network.WalletPayload.ID,
                        gg.echelon.harbor.network.WalletPayload.CODEC);

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> {
            // /money ouvre le PORTEFEUILLE (écran) ; /balance et /bal gardent la
            // sortie chat, qui reste la seule forme utilisable sur un autre
            // joueur et depuis la console.
            for (String alias : new String[]{"money", "portefeuille"}) {
                dispatcher.register(literal(alias)
                        .executes(ctx -> wallet(ctx.getSource().getPlayer())));
            }
            for (String alias : new String[]{"balance", "bal"}) {
                dispatcher.register(literal(alias)
                        .executes(ctx -> balance(ctx.getSource().getPlayer(),
                                ctx.getSource().getPlayer() == null ? null
                                        : ctx.getSource().getPlayer().getGameProfile().getName()))
                        .then(argument("joueur", StringArgumentType.word()).suggests(Suggest.PLAYERS)
                                .executes(ctx -> balance(ctx.getSource().getPlayer(),
                                        StringArgumentType.getString(ctx, "joueur")))));
            }
            dispatcher.register(literal("pay")
                    .then(argument("joueur", StringArgumentType.word()).suggests(Suggest.PLAYERS)
                            .then(argument("montant", IntegerArgumentType.integer(1))
                                    .executes(ctx -> pay(ctx.getSource().getPlayer(),
                                            StringArgumentType.getString(ctx, "joueur"),
                                            IntegerArgumentType.getInteger(ctx, "montant"))))));
            dispatcher.register(literal("baltop").executes(ctx -> baltop(ctx.getSource().getPlayer())));
        });
    }

    /** {@code /money} : pousse le portefeuille, le client ouvre l'écran. */
    private static int wallet(ServerPlayerEntity pl) {
        if (pl == null) return 0;
        UUID id = pl.getUuid();
        net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(pl,
                new gg.echelon.harbor.network.WalletPayload(
                        Gold.balance(id), CoinZ.balance(id),
                        Gold.rank(id), CoinZ.rank(id),
                        server == null ? 0 : server.getPlayerManager().getCurrentPlayerCount()));
        return 1;
    }

    /** PUBLIC : réutilisé par {@code /or} (GoldCommands) comme alias de solde. */
    public static int balanceOf(ServerPlayerEntity asker, String targetName) {
        return balance(asker, targetName);
    }

    private static int balance(ServerPlayerEntity asker, String targetName) {
        if (asker == null) return 0;
        UUID target = targetName == null ? asker.getUuid() : Gold.resolve(targetName);
        if (target == null) {
            Notify.action(asker, Text.literal("§cJoueur introuvable."));
            return 0;
        }
        boolean self = target.equals(asker.getUuid());
        long bal = Gold.balance(target);
        MutableText out = Text.literal(Gold.SYMBOL + " ").setStyle(Chat.style(Gold.COLOR))
                .append(Text.literal((self ? "Ton solde" : Gold.nameOf(target)) + " : ")
                        .setStyle(Chat.style(0xE8F5EC)))
                .append(Text.literal(Gold.format(bal) + " Or").setStyle(Chat.style(Gold.COLOR)));
        asker.sendMessage(out, false);
        return 1;
    }

    /**
     * transfert d'Or entre deux soldes. Rendu PUBLIC pour que le
     * portefeuille {@code /coinz} (écran + payload) réutilise EXACTEMENT cette
     * logique — vérifications et messages compris — au lieu de la dupliquer.
     * Renvoie 1 si le transfert a eu lieu, 0 sinon.
     */
    public static int pay(ServerPlayerEntity from, String name, int amount) {
        if (from == null) return 0;
        if (amount <= 0) {   // garde-fou : /pay borne déjà à >= 1, un payload non
            Notify.action(from, Text.literal("§cMontant invalide."));
            return 0;        // (portefeuille /coinz) pourrait ne pas le faire.
        }
        UUID to = Gold.resolve(name);
        if (to == null || to.equals(from.getUuid())) {
            Notify.action(from, Text.literal("§cDestinataire introuvable."));
            return 0;
        }
        if (!Gold.trySpend(from.getUuid(), amount)) {
            Notify.action(from, Text.literal("§cSolde d'Or insuffisant (tu as "
                    + Gold.format(Gold.balance(from.getUuid())) + ")."));
            return 0;
        }
        Gold.add(to, amount);
        Notify.action(from, Text.literal("⛃ ").setStyle(Chat.style(Gold.COLOR))
                .append(Text.literal("Tu as versé " + Gold.format(amount) + " Or à "
                        + Gold.nameOf(to) + ".").setStyle(Chat.style(0xE8F5EC))));
        Notices.toast(from, "⛃", "toast.harbor.gold.sent", Gold.format(amount), Notices.GOLD);
        ServerPlayerEntity toPl = server == null ? null : server.getPlayerManager().getPlayer(to);
        if (toPl != null) {
            Notify.info(toPl, Text.literal("⛃ ").setStyle(Chat.style(Gold.COLOR))
                    .append(Text.literal(from.getGameProfile().getName() + " t'a versé "
                            + Gold.format(amount) + " Or.").setStyle(Chat.style(0xE8F5EC))));
            toPl.getServerWorld().playSound(null, toPl.getBlockPos(),
                    SoundEvents.ENTITY_EXPERIENCE_ORB_PICKUP, SoundCategory.PLAYERS, 0.6f, 1.4f);
            Notices.toast(toPl, "⛃", "toast.harbor.gold.recv", Gold.format(amount), Notices.GOLD);
        }
        return 1;
    }

    private static int baltop(ServerPlayerEntity pl) {
        if (pl == null) return 0;
        List<Object[]> top = Gold.top(10);
        pl.sendMessage(Text.literal("🏆 Fortunes du port :").setStyle(Chat.style(Gold.COLOR)), false);
        int rank = 1;
        for (Object[] row : top) {
            pl.sendMessage(Text.literal("  " + rank + ". ").setStyle(Chat.style(0x445E66))
                    .append(Text.literal((String) row[1]).setStyle(Chat.style(0xE8F5EC)))
                    .append(Text.literal(" — " + Gold.format((Long) row[2]) + " ⛃")
                            .setStyle(Chat.style(Gold.COLOR))), false);
            rank++;
        }
        if (top.isEmpty()) pl.sendMessage(Text.literal("  §7Aucun solde pour l'instant."), false);
        return 1;
    }
}
