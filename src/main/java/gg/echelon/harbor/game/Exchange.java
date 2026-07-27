package gg.echelon.harbor.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.network.BourseActionPayload;
import gg.echelon.harbor.network.BourseDataPayload;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;
import gg.echelon.harbor.util.SafeIO;

/**
 * BOURSE — le régulateur monétaire de la PHASE 5, au COMPTOIR. Convertit les
 * trois « monnaies » du jeu — CoinZ, ÉMERAUDES et POINTS DE RECHERCHE (PR) —
 * avec des PLAFONDS QUOTIDIENS anti-inflation sur les opérations qui « créent »
 * de la ressource rare (achat d'émeraudes, achat/vente de PR). Les taux sont
 * DÉTERMINISTES et croisés pour bloquer tout aller-retour rentable.
 *
 * <p>Accès gaté par un terminal HarborOS ({@link Cargo#nearComptoir}). Texte
 * cliquable (patron {@link HullTiers}/{@code /warp}) : {@code /bourse}.
 */
public final class Exchange {

    // ── taux (croisés pour interdire l'arbitrage) ───────────────────────
    // ⚠ EM_BUY_COST doit rester STRICTEMENT supérieur au MEILLEUR prix de
    // revente d'une émeraude tous bonus cumulés, sinon la boucle « acheter à
    // la bourse → revendre » imprime de l'Or :
    //   · /shop rachète l'émeraude 11 ⛃ (jusqu'à 13 avec NÉGOCE niv 5) ;
    //   · HarborOS (sellHand) paie 8 × rang (≤1,35) × Trésorier (≤1,3) ≈ 14 ⛃.
    // À 10, la boucle rapportait jusqu'à +4 ⛃/émeraude, 64/jour. 18 > 14 ferme
    // la porte tout en restant sous le prix boutique (24 ⛃) : la bourse reste
    // la source la moins chère pour un usage légitime.
    private static final long EM_BUY_COST = 18;   // Or pour 1 émeraude (achat)
    private static final long EM_SELL_GAIN = 8;    // CoinZ pour 1 émeraude (vente) = Market.EMERALD_TO_COINZ
    private static final long PR_BUY_COST = 40;    // CoinZ pour 1 PR
    private static final long PR_SELL_GAIN = 15;   // CoinZ pour 1 PR

    // ── plafonds quotidiens (par jour réel, remis à zéro au changement de jour) ──
    private static final int EM_BUY_CAP = 64;
    private static final int PR_BUY_CAP = 40;
    private static final int PR_SELL_CAP = 40;

    private static final class Day {
        long day;      // epoch-day
        int emBuy, prBuy, prSell;
    }

    private static final Map<UUID, Day> DATA = new HashMap<>();
    private static MinecraftServer server;

    private Exchange() {}

    public static void init() {
        // écran DA Harbor : data S2C + action C2S (patron Voyages/Research)
        PayloadTypeRegistry.playS2C().register(BourseDataPayload.ID, BourseDataPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(BourseActionPayload.ID, BourseActionPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(BourseActionPayload.ID, (payload, ctx) ->
                ctx.server().execute(() -> handleAction(ctx.player(), payload.op(), payload.n())));

        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> save());

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(literal("bourse")
                        .executes(ctx -> open(ctx.getSource().getPlayer()))
                        .then(literal("embuy").then(argument("n", IntegerArgumentType.integer(1, 64))
                                .executes(ctx -> { emBuy(ctx.getSource().getPlayer(),
                                        IntegerArgumentType.getInteger(ctx, "n")); return 1; })))
                        .then(literal("emsell").executes(ctx -> { emSell(ctx.getSource().getPlayer()); return 1; }))
                        .then(literal("prbuy").then(argument("n", IntegerArgumentType.integer(1, 40))
                                .executes(ctx -> { prBuy(ctx.getSource().getPlayer(),
                                        IntegerArgumentType.getInteger(ctx, "n")); return 1; })))
                        .then(literal("prsell").then(argument("n", IntegerArgumentType.integer(1, 40))
                                .executes(ctx -> { prSell(ctx.getSource().getPlayer(),
                                        IntegerArgumentType.getInteger(ctx, "n")); return 1; })))));
    }

    private static Day today(UUID id) {
        Day d = DATA.computeIfAbsent(id, k -> new Day());
        long now = System.currentTimeMillis() / 86_400_000L;
        if (d.day != now) { d.day = now; d.emBuy = 0; d.prBuy = 0; d.prSell = 0; }
        return d;
    }

    private static boolean gate(ServerPlayerEntity pl) {
        if (pl == null) return false;
        if (!Cargo.nearComptoir(pl)) {
            pl.sendMessage(Text.translatable("harbor.cargo.no_terminal").setStyle(Chat.style(0xE0645A)), false);
            pl.getServerWorld().playSound(null, pl.getBlockPos(),
                    SoundEvents.BLOCK_NOTE_BLOCK_BASS.value(), SoundCategory.PLAYERS, 0.7f, 0.6f);
            return false;
        }
        return true;
    }

    // ── opérations ───────────────────────────────────────────────────────
    private static void emBuy(ServerPlayerEntity pl, int n) {
        if (!gate(pl)) return;
        Day d = today(pl.getUuid());
        int allow = Math.min(n, EM_BUY_CAP - d.emBuy);
        if (allow <= 0) { deny(pl, "harbor.bourse.cap"); return; }
        long cost = allow * EM_BUY_COST;
        if (!Gold.trySpend(pl.getUuid(), cost)) { deny(pl, "harbor.bourse.no_coinz"); return; }
        d.emBuy += allow;
        save();
        ItemStack em = new ItemStack(Items.EMERALD, allow);
        if (!pl.giveItemStack(em)) pl.dropItem(em, false);
        ok(pl, Text.translatable("harbor.bourse.embuy_ok", allow, Gold.format(cost)));
        send(pl, false);
    }

    private static void emSell(ServerPlayerEntity pl) {
        if (!gate(pl)) return;
        int have = countEmeralds(pl);
        if (have <= 0) { deny(pl, "harbor.bourse.no_emerald"); return; }
        removeEmeralds(pl, have);
        long gain = have * EM_SELL_GAIN;
        Gold.add(pl.getUuid(), gain);
        ok(pl, Text.translatable("harbor.bourse.emsell_ok", have, Gold.format(gain)));
        send(pl, false);
    }

    private static void prBuy(ServerPlayerEntity pl, int n) {
        if (!gate(pl)) return;
        Day d = today(pl.getUuid());
        int allow = Math.min(n, PR_BUY_CAP - d.prBuy);
        if (allow <= 0) { deny(pl, "harbor.bourse.cap"); return; }
        long cost = allow * PR_BUY_COST;
        if (!Gold.trySpend(pl.getUuid(), cost)) { deny(pl, "harbor.bourse.no_coinz"); return; }
        d.prBuy += allow;
        save();
        Research.addPr(pl.getUuid(), allow);
        ok(pl, Text.translatable("harbor.bourse.prbuy_ok", allow, Gold.format(cost)));
        send(pl, false);
    }

    private static void prSell(ServerPlayerEntity pl, int n) {
        if (!gate(pl)) return;
        Day d = today(pl.getUuid());
        int allow = Math.min(n, PR_SELL_CAP - d.prSell);
        if (allow <= 0) { deny(pl, "harbor.bourse.cap"); return; }
        if (!Research.spendPr(pl.getUuid(), allow)) { deny(pl, "harbor.bourse.no_pr"); return; }
        d.prSell += allow;
        save();
        long gain = allow * PR_SELL_GAIN;
        Gold.add(pl.getUuid(), gain);
        ok(pl, Text.translatable("harbor.bourse.prsell_ok", allow, Gold.format(gain)));
        send(pl, false);
    }

    // ── écran DA Harbor (data S2C, patron Voyages) ──────────────────────
    /** ouvre l'écran (gaté par un terminal HarborOS, comme les opérations). */
    private static int open(ServerPlayerEntity pl) {
        if (!gate(pl)) return 0;
        send(pl, true);
        return 1;
    }

    /** action réseau de l'écran (autorité serveur : gate + caps + funds re-vérifiés). */
    private static void handleAction(ServerPlayerEntity pl, byte op, int n) {
        if (pl == null) return;
        switch (op) {
            case 1 -> emBuy(pl, Math.max(1, Math.min(EM_BUY_CAP, n)));
            case 2 -> emSell(pl);
            case 3 -> prBuy(pl, Math.max(1, Math.min(PR_BUY_CAP, n)));
            case 4 -> prSell(pl, Math.max(1, Math.min(PR_SELL_CAP, n)));
            default -> send(pl, false);   // simple rafraîchissement
        }
    }

    /** envoie l'état de la bourse (taux + plafonds restants + soldes) à l'écran. */
    private static void send(ServerPlayerEntity pl, boolean open) {
        if (pl == null) return;
        Day d = today(pl.getUuid());
        ServerPlayNetworking.send(pl, new BourseDataPayload(open,
                Gold.balance(pl.getUuid()), Research.pr(pl.getUuid()),
                (int) EM_BUY_COST, (int) EM_SELL_GAIN, (int) PR_BUY_COST, (int) PR_SELL_GAIN,
                EM_BUY_CAP - d.emBuy, PR_BUY_CAP - d.prBuy, PR_SELL_CAP - d.prSell,
                countEmeralds(pl)));
    }

    private static int countEmeralds(ServerPlayerEntity pl) {
        int n = 0;
        var inv = pl.getInventory();
        for (int i = 0; i < inv.size(); i++) if (inv.getStack(i).getItem() == Items.EMERALD) n += inv.getStack(i).getCount();
        return n;
    }

    private static void removeEmeralds(ServerPlayerEntity pl, int count) {
        int left = count;
        var inv = pl.getInventory();
        for (int i = 0; i < inv.size() && left > 0; i++) {
            ItemStack s = inv.getStack(i);
            if (s.getItem() == Items.EMERALD) { int take = Math.min(left, s.getCount()); s.decrement(take); left -= take; }
        }
    }

    private static void ok(ServerPlayerEntity pl, Text msg) {
        pl.sendMessage(msg.copy().setStyle(Chat.style(0x5AE68C)), false);
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.BLOCK_NOTE_BLOCK_BIT.value(), SoundCategory.PLAYERS, 0.6f, 1.8f);
    }

    private static void deny(ServerPlayerEntity pl, String key) {
        pl.sendMessage(Text.translatable(key).setStyle(Chat.style(0xD64538)), false);
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.BLOCK_NOTE_BLOCK_BASS.value(), SoundCategory.PLAYERS, 0.6f, 0.7f);
    }

    // ── persistance ─────────────────────────────────────────────────────
    private static Path file() { return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_exchange.json"); }

    private static void save() {
        if (server == null) return;
        try {
            JsonObject root = new JsonObject();
            for (var e : DATA.entrySet()) {
                Day d = e.getValue();
                JsonObject o = new JsonObject();
                o.addProperty("day", d.day);
                o.addProperty("emBuy", d.emBuy);
                o.addProperty("prBuy", d.prBuy);
                o.addProperty("prSell", d.prSell);
                root.add(e.getKey().toString(), o);
            }
            SafeIO.writeString(file(), root.toString());
        } catch (Exception e) {
            Harbor.LOGGER.error("Sauvegarde bourse impossible", e);
        }
    }

    private static void load() {
        DATA.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            for (String k : root.keySet()) {
                JsonObject o = root.getAsJsonObject(k);
                Day d = new Day();
                d.day = o.get("day").getAsLong();
                d.emBuy = o.get("emBuy").getAsInt();
                d.prBuy = o.get("prBuy").getAsInt();
                d.prSell = o.get("prSell").getAsInt();
                DATA.put(UUID.fromString(k), d);
            }
        } catch (Exception e) {
            Harbor.LOGGER.error("Chargement bourse impossible", e);
        }
    }
}
