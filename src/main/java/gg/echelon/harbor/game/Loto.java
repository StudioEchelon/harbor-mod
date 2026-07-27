package gg.echelon.harbor.game;

import gg.echelon.harbor.network.LotoActionPayload;
import gg.echelon.harbor.network.LotoDrawPayload;
import gg.echelon.harbor.network.LotoStatePayload;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.literal;

/**
 * LOTO (bingo français) — /loto ouvre l'écran client ({@code LotoScreen}).
 *
 * <p>Partie par joueur, entièrement serveur : 1 à 4 tickets de 15 numéros
 * (grille 3×5, numéros uniques 1..90) à {@link #TICKET_PRICE} CoinZ, puis
 * tirage d'1 numéro toutes les ~2 s ({@link #DRAW_INTERVAL} ticks). Les
 * gains sont payés une fois par palier et par partie : quine (1 ligne) 400,
 * double quine (2 lignes d'un même ticket) 900, carton plein 3000 + feu
 * d'artifice de particules. Le tirage s'arrête au carton ou au 60e numéro.</p>
 *
 * <p>Fermer l'écran ne stoppe rien : la partie continue et /loto la
 * retrouve. Pas de persistance disque : à l'arrêt du serveur, les parties
 * non terminées sont remboursées (prix des tickets) via Gold.</p>
 */
public final class Loto {

    public static final int TICKET_PRICE = 250;
    public static final int MAX_TICKETS = 4;
    public static final int MAX_DRAWS = 60;
    public static final int DRAW_INTERVAL = 40;   // ticks entre deux numéros (~2 s)
    public static final int PRIZE_QUINE = 400, PRIZE_DOUBLE = 900, PRIZE_CARTON = 3000;

    private static final Random RNG = new Random();
    private static final Map<UUID, Game> GAMES = new HashMap<>();

    private Loto() {}

    /** une partie : tickets, ordre de tirage, avancement, paliers payés. */
    private static final class Game {
        final List<int[]> tickets = new ArrayList<>();   // 15 numéros chacun (3 lignes × 5)
        List<Integer> order;                             // 1..90 mélangés (null tant que pas lancé)
        int drawn;                                       // numéros déjà tirés
        boolean finished;
        int paidTiers;                                   // bit0 quine, bit1 double, bit2 carton
        int totalWon;
        long nextDrawTick;

        byte phase() { return finished ? (byte) 2 : (order != null ? (byte) 1 : (byte) 0); }

        boolean isDrawn(int n) {
            for (int i = 0; i < drawn; i++) if (order.get(i) == n) return true;
            return false;
        }

        /** lignes complètes d'un ticket (0..3) avec les numéros tirés. */
        int lines(int[] ticket) {
            int lines = 0;
            for (int r = 0; r < 3; r++) {
                boolean full = true;
                for (int c = 0; c < 5; c++) if (!isDrawn(ticket[r * 5 + c])) { full = false; break; }
                if (full) lines++;
            }
            return lines;
        }
    }

    public static void init() {
        PayloadTypeRegistry.playS2C().register(LotoStatePayload.ID, LotoStatePayload.CODEC);
        PayloadTypeRegistry.playS2C().register(LotoDrawPayload.ID, LotoDrawPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(LotoActionPayload.ID, LotoActionPayload.CODEC);

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(literal("loto").executes(ctx -> {
                    ServerPlayerEntity pl = ctx.getSource().getPlayer();
                    if (pl == null) return 0;
                    sendState(pl, game(pl.getUuid()));
                    return 1;
                })));

        ServerPlayNetworking.registerGlobalReceiver(LotoActionPayload.ID, (payload, context) ->
                context.server().execute(() -> handle(context.player(), payload.action())));

        Perf.tick("loto", Loto::tick);

        // FUITE : une partie TERMINÉE ne sert plus qu'à réafficher le résultat —
        // au départ du joueur, on la retire (les parties en cours restent en
        // pause et se retrouvent au /loto suivant, comportement inchangé).
        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.DISCONNECT.register(
                (handler, srv) -> {
                    Game g = GAMES.get(handler.player.getUuid());
                    if (g != null && g.finished) GAMES.remove(handler.player.getUuid());
                });

        // arrêt serveur : parties non terminées annulées, tickets remboursés
        ServerLifecycleEvents.SERVER_STOPPING.register(srv -> {
            for (var e : GAMES.entrySet()) {
                Game g = e.getValue();
                if (!g.finished && !g.tickets.isEmpty())
                    Gold.add(e.getKey(), (long) TICKET_PRICE * g.tickets.size());
            }
            GAMES.clear();
            Gold.flushNow();
        });
    }

    private static Game game(UUID id) { return GAMES.computeIfAbsent(id, k -> new Game()); }

    // ── actions client ─────────────────────────────────────────────────
    private static void handle(ServerPlayerEntity pl, int action) {
        if (pl == null) return;
        Game g = game(pl.getUuid());
        switch (action) {
            case 1 -> {   // acheter un ticket
                if (g.order != null) return;   // partie déjà lancée
                if (g.tickets.size() >= MAX_TICKETS) {
                    pl.sendMessage(Text.literal("§cMaximum " + MAX_TICKETS + " tickets par partie."), false);
                    return;
                }
                if (!Gold.trySpend(pl.getUuid(), TICKET_PRICE)) {
                    pl.sendMessage(Text.literal("§cSolde insuffisant — un ticket coûte ")
                            .append(Gold.display(TICKET_PRICE)).append(Text.literal("§c.")), false);
                    pl.getServerWorld().playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_VILLAGER_NO, SoundCategory.PLAYERS, 0.7f, 1.0f);
                    return;
                }
                g.tickets.add(makeTicket());
                pl.getServerWorld().playSound(null, pl.getBlockPos(), SoundEvents.ITEM_BOOK_PAGE_TURN, SoundCategory.PLAYERS, 0.8f, 1.1f);
                sendState(pl, g);
            }
            case 2 -> {   // lancer le tirage
                if (g.order != null || g.tickets.isEmpty()) return;
                g.order = new ArrayList<>(90);
                for (int n = 1; n <= 90; n++) g.order.add(n);
                Collections.shuffle(g.order, RNG);
                g.nextDrawTick = pl.getServer().getTicks() + DRAW_INTERVAL;
                pl.getServerWorld().playSound(null, pl.getBlockPos(), SoundEvents.BLOCK_NOTE_BLOCK_BELL.value(), SoundCategory.PLAYERS, 0.9f, 1.0f);
                sendState(pl, g);
            }
            case 3 -> {   // rejouer (uniquement partie terminée)
                if (!g.finished) return;
                GAMES.put(pl.getUuid(), new Game());
                sendState(pl, GAMES.get(pl.getUuid()));
            }
            default -> sendState(pl, g);   // 0 = re-sync
        }
    }

    // ── tirage : 1 numéro toutes les DRAW_INTERVAL ticks ───────────────
    private static void tick(MinecraftServer srv) {
        if (GAMES.isEmpty()) return;
        long now = srv.getTicks();
        for (var e : GAMES.entrySet()) {
            Game g = e.getValue();
            if (g.order == null || g.finished || now < g.nextDrawTick) continue;
            ServerPlayerEntity pl = srv.getPlayerManager().getPlayer(e.getKey());
            if (pl == null) continue;   // joueur déconnecté : partie en pause
            g.nextDrawTick = now + DRAW_INTERVAL;
            draw(pl, g);
        }
    }

    private static void draw(ServerPlayerEntity pl, Game g) {
        int number = g.order.get(g.drawn++);

        // meilleurs paliers atteints APRÈS ce numéro (payés une seule fois chacun)
        int bestLines = 0;
        boolean carton = false;
        for (int[] t : g.tickets) {
            int l = g.lines(t);
            bestLines = Math.max(bestLines, l);
            if (l == 3) carton = true;
        }
        int tier = 0, amount = 0;
        if (bestLines >= 1 && (g.paidTiers & 1) == 0) {
            g.paidTiers |= 1; tier = 1; amount += PRIZE_QUINE;
        }
        if (bestLines >= 2 && (g.paidTiers & 2) == 0) {
            g.paidTiers |= 2; tier = 2; amount += PRIZE_DOUBLE;
        }
        if (carton && (g.paidTiers & 4) == 0) {
            g.paidTiers |= 4; tier = 3; amount += PRIZE_CARTON;
        }

        boolean finished = carton || g.drawn >= MAX_DRAWS;
        g.finished = finished;

        if (amount > 0) {
            g.totalWon += amount;
            Gold.add(pl.getUuid(), amount);
            String label = switch (tier) {
                case 3 -> "CARTON PLEIN !";
                case 2 -> "DOUBLE QUINE !";
                default -> "QUINE !";
            };
            pl.sendMessage(Text.literal("§6🎱 LOTO — §e" + label + " §7+")
                    .append(Gold.display(amount)), false);
            if (tier == 3) {
                pl.getServerWorld().playSound(null, pl.getBlockPos(), SoundEvents.ITEM_TOTEM_USE, SoundCategory.PLAYERS, 0.8f, 1.0f);
                pl.getServerWorld().spawnParticles(ParticleTypes.FIREWORK,
                        pl.getX(), pl.getY() + 1.5, pl.getZ(), 80, 1.2, 1.0, 1.2, 0.12);
                pl.getServerWorld().spawnParticles(ParticleTypes.TOTEM_OF_UNDYING,
                        pl.getX(), pl.getY() + 1.8, pl.getZ(), 40, 0.8, 0.8, 0.8, 0.25);
            } else {
                pl.getServerWorld().playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_VILLAGER_YES, SoundCategory.PLAYERS, 0.9f, 1.1f);
            }
        }
        if (finished && g.totalWon == 0)
            pl.sendMessage(Text.literal("§7🎱 LOTO — tirage terminé, pas de gain cette fois."), false);

        ServerPlayNetworking.send(pl, new LotoDrawPayload((byte) number, g.drawn,
                (byte) tier, amount, finished));
    }

    // ── ticket : 15 numéros uniques 1..90, 3 lignes de 5 triées ────────
    private static int[] makeTicket() {
        List<Integer> pool = new ArrayList<>(90);
        for (int n = 1; n <= 90; n++) pool.add(n);
        Collections.shuffle(pool, RNG);
        int[] t = new int[15];
        for (int r = 0; r < 3; r++) {
            List<Integer> row = new ArrayList<>(pool.subList(r * 5, r * 5 + 5));
            Collections.sort(row);
            for (int c = 0; c < 5; c++) t[r * 5 + c] = row.get(c);
        }
        return t;
    }

    private static void sendState(ServerPlayerEntity pl, Game g) {
        int[][] tickets = g.tickets.toArray(new int[0][]);
        int[] drawn = new int[g.drawn];
        for (int i = 0; i < g.drawn; i++) drawn[i] = g.order.get(i);
        ServerPlayNetworking.send(pl, new LotoStatePayload(g.phase(), tickets, drawn,
                (byte) g.paidTiers, g.totalWon, MAX_DRAWS, Gold.balance(pl.getUuid())));
    }
}
