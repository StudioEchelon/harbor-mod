package gg.echelon.harbor.game;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import gg.echelon.harbor.network.WikiOpenPayload;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.network.ServerPlayerEntity;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;

/**
 * WIKI / GUIDE in-game — point d'entrée serveur. Enregistre le payload S2C
 * {@link WikiOpenPayload} et les commandes {@code /wiki}, {@code /guide} et
 * {@code /aide} (alias). Le contenu vit entièrement côté client
 * ({@code WikiScreen}) ; on n'envoie qu'un signal d'ouverture + la catégorie.
 * <p>Une sous-commande numérique optionnelle {@code /wiki <n>} ouvre
 * directement la n-ième catégorie (utilisée par les toasts d'onboarding du
 * {@link Logbook}).</p>
 */
public final class WikiCommands {

    private WikiCommands() {}

    public static void init() {
        PayloadTypeRegistry.playS2C().register(WikiOpenPayload.ID, WikiOpenPayload.CODEC);

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> {
            for (String name : new String[]{"wiki", "guide", "aide"}) {
                dispatcher.register(literal(name)
                        .executes(ctx -> open(ctx.getSource().getPlayer(), 0))
                        // 0..9 : 5 articles historiques + labo, runes, reliques,
                        // tour, accessoires (ajoutés à la fin dans WikiScreen).
                        .then(argument("categorie", IntegerArgumentType.integer(0, 9))
                                .executes(ctx -> open(ctx.getSource().getPlayer(),
                                        IntegerArgumentType.getInteger(ctx, "categorie")))));
            }
        });
    }

    /** ouvre le wiki d'un joueur sur la catégorie donnée (aussi appelée par l'onboarding). */
    public static int open(ServerPlayerEntity pl, int category) {
        if (pl == null) return 0;
        ServerPlayNetworking.send(pl, new WikiOpenPayload(category));
        return 1;
    }
}
