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
 * ÉCONOMIE Essentials, branchée sur {@link CoinZ} — LA monnaie de référence
 * d'Harbor (boutique web + battlepass). Plus d'émeraude physique.
 * <ul>
 *   <li>/balance [joueur] (alias /bal, /money) — solde CoinZ (fonctionne hors ligne) ;</li>
 *   <li>/pay &lt;joueur&gt; &lt;montant&gt; — transfert de CoinZ entre soldes ;</li>
 *   <li>/baltop — classement des soldes CoinZ (hors ligne inclus).</li>
 * </ul>
 * Affichage DA : ⛃ CoinZ en or. 1 € = 100 CoinZ.
 */
public final class Economy {

    private static MinecraftServer server;

    private Economy() {}

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> server = s);

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> {
            for (String alias : new String[]{"balance", "bal", "money"}) {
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

    private static int balance(ServerPlayerEntity asker, String targetName) {
        if (asker == null) return 0;
        UUID target = targetName == null ? asker.getUuid() : CoinZ.resolve(targetName);
        if (target == null) {
            asker.sendMessage(Text.literal("§cJoueur introuvable."), false);
            return 0;
        }
        boolean self = target.equals(asker.getUuid());
        long bal = CoinZ.balance(target);
        MutableText out = Text.literal(CoinZ.SYMBOL + " ").setStyle(Chat.style(CoinZ.GOLD))
                .append(Text.literal((self ? "Ton solde" : CoinZ.nameOf(target)) + " : ")
                        .setStyle(Chat.style(0xE8F5EC)))
                .append(Text.literal(CoinZ.format(bal) + " CoinZ").setStyle(Chat.style(CoinZ.GOLD)));
        asker.sendMessage(out, false);
        return 1;
    }

    /**
     * transfert de CoinZ entre deux soldes. Rendu PUBLIC pour que le
     * portefeuille {@code /coinz} (écran + payload) réutilise EXACTEMENT cette
     * logique — vérifications et messages compris — au lieu de la dupliquer.
     * Renvoie 1 si le transfert a eu lieu, 0 sinon.
     */
    public static int pay(ServerPlayerEntity from, String name, int amount) {
        if (from == null) return 0;
        if (amount <= 0) {   // garde-fou : /pay borne déjà à >= 1, un payload non
            from.sendMessage(Text.literal("§cMontant invalide."), false);
            return 0;        // (portefeuille /coinz) pourrait ne pas le faire.
        }
        UUID to = CoinZ.resolve(name);
        if (to == null || to.equals(from.getUuid())) {
            from.sendMessage(Text.literal("§cDestinataire introuvable."), false);
            return 0;
        }
        if (!CoinZ.trySpend(from.getUuid(), amount)) {
            from.sendMessage(Text.literal("§cSolde CoinZ insuffisant (tu as "
                    + CoinZ.format(CoinZ.balance(from.getUuid())) + ")."), false);
            return 0;
        }
        CoinZ.add(to, amount);
        from.sendMessage(Text.literal("⛃ ").setStyle(Chat.style(CoinZ.GOLD))
                .append(Text.literal("Tu as versé " + CoinZ.format(amount) + " CoinZ à "
                        + CoinZ.nameOf(to) + ".").setStyle(Chat.style(0xE8F5EC))), false);
        Notices.toast(from, "⛃", "toast.harbor.coinz.sent", CoinZ.format(amount), Notices.GOLD);
        ServerPlayerEntity toPl = server == null ? null : server.getPlayerManager().getPlayer(to);
        if (toPl != null) {
            toPl.sendMessage(Text.literal("⛃ ").setStyle(Chat.style(CoinZ.GOLD))
                    .append(Text.literal(from.getGameProfile().getName() + " t'a versé "
                            + CoinZ.format(amount) + " CoinZ.").setStyle(Chat.style(0xE8F5EC))), false);
            toPl.getServerWorld().playSound(null, toPl.getBlockPos(),
                    SoundEvents.ENTITY_EXPERIENCE_ORB_PICKUP, SoundCategory.PLAYERS, 0.6f, 1.4f);
            Notices.toast(toPl, "⛃", "toast.harbor.coinz.recv", CoinZ.format(amount), Notices.GOLD);
        }
        return 1;
    }

    private static int baltop(ServerPlayerEntity pl) {
        if (pl == null) return 0;
        List<Object[]> top = CoinZ.top(10);
        pl.sendMessage(Text.literal("🏆 Fortunes du port :").setStyle(Chat.style(CoinZ.GOLD)), false);
        int rank = 1;
        for (Object[] row : top) {
            pl.sendMessage(Text.literal("  " + rank + ". ").setStyle(Chat.style(0x445E66))
                    .append(Text.literal((String) row[1]).setStyle(Chat.style(0xE8F5EC)))
                    .append(Text.literal(" — " + CoinZ.format((Long) row[2]) + " ⛃")
                            .setStyle(Chat.style(CoinZ.GOLD))), false);
            rank++;
        }
        if (top.isEmpty()) pl.sendMessage(Text.literal("  §7Aucun solde pour l'instant."), false);
        return 1;
    }
}
