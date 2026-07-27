package gg.echelon.harbor.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.arguments.StringArgumentType;
import gg.echelon.harbor.Harbor;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.MutableText;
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
 * Votes : /vote ouvre l'écran client (liste des sites), le compteur par
 * joueur est persisté en JSON dans le monde. Validation d'un vote (pour
 * l'instant /votetest <joueur>, plus tard un vrai listener) → annonce chat
 * stylée + récompense + son de level-up pour tous.
 */
public final class Votes {

    /** bonus CoinZ accordé à chaque vote (en plus de la clé de crate). */
    public static final int VOTE_COINZ = 50;

    private static final Map<UUID, Integer> VOTES = new HashMap<>();
    private static MinecraftServer server;

    private Votes() {}

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> save());

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> {
            // /vote → écran client (liste des sites + compteur)
            dispatcher.register(literal("vote").executes(ctx -> {
                ServerPlayerEntity pl = ctx.getSource().getPlayer();
                if (pl == null) return 0;
                ServerPlayNetworking.send(pl,
                        new gg.echelon.harbor.network.VoteDataPayload(count(pl.getUuid())));
                return 1;
            }));
            // /votetest <joueur> (op) : simule la validation d'un vote
            dispatcher.register(literal("votetest")
                    .requires(gg.echelon.harbor.game.perms.Perms.req(gg.echelon.harbor.game.perms.PermNodes.VOTEADMIN))
                    .then(argument("joueur", StringArgumentType.word()).suggests(Suggest.PLAYERS)
                            .executes(ctx -> {
                                var to = ctx.getSource().getServer().getPlayerManager()
                                        .getPlayer(StringArgumentType.getString(ctx, "joueur"));
                                if (to == null) {
                                    ctx.getSource().sendError(Text.literal("Joueur introuvable."));
                                    return 0;
                                }
                                confirm(to);
                                return 1;
                            })));
        });
    }

    public static int count(UUID id) { return VOTES.getOrDefault(id, 0); }

    /** un vote validé : compteur + annonce stylée + récompense + son global. */
    public static void confirm(ServerPlayerEntity pl) {
        MinecraftServer srv = pl.getServer();
        if (srv == null) return;
        VOTES.merge(pl.getUuid(), 1, Integer::sum);
        save();

        // annonce chat DA Harbor (font smooth, navy/vert)
        MutableText out = Text.literal("🗳 ").setStyle(Chat.style(0x5AE68C))
                .append(Text.literal("‹" + pl.getGameProfile().getName() + "›")
                        .setStyle(Chat.style(0x8FD8FF)))
                .append(Text.literal(" vient de voter pour Harbor ! ").setStyle(Chat.style(0xE8F5EC)))
                .append(Text.literal("+1 clé de vote").setStyle(Chat.style(0xFFD060)));
        Chat.broadcast(srv, out);

        Crates.giveKey(pl, 1);
        CoinZ.add(pl.getUuid(), VOTE_COINZ);   // bonus CoinZ de vote

        // HUD de remerciement de vote (grand bandeau acheteur + toast discret aux autres)
        ShopApi.sendThanks(pl, "vote",
                "+1 clé de vote  ·  +" + CoinZ.format(VOTE_COINZ) + " " + CoinZ.SYMBOL + " CoinZ");

        // son de level-up pour tout le monde
        for (ServerPlayerEntity p : srv.getPlayerManager().getPlayerList()) {
            p.getServerWorld().playSound(null, p.getBlockPos(),
                    SoundEvents.ENTITY_PLAYER_LEVELUP, SoundCategory.PLAYERS, 0.7f, 1.2f);
        }
    }

    // ── persistance JSON dans le dossier du monde ─────────────────────
    private static Path file() {
        return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_votes.json");
    }

    private static void save() {
        if (server == null) return;
        JsonObject root = new JsonObject();
        for (var e : VOTES.entrySet()) root.addProperty(e.getKey().toString(), e.getValue());
        try {
            SafeIO.writeString(file(), root.toString());
        } catch (Exception e) {
            Harbor.LOGGER.error("Sauvegarde votes impossible", e);
        }
    }

    private static void load() {
        VOTES.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8))
                    .getAsJsonObject();
            for (var e : root.entrySet()) {
                VOTES.put(UUID.fromString(e.getKey()), e.getValue().getAsInt());
            }
        } catch (Exception e) {
            Harbor.LOGGER.error("Chargement votes impossible", e);
        }
    }
}
