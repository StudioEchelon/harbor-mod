package gg.echelon.harbor.game;

import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.minecraft.command.CommandSource;
import net.minecraft.registry.Registries;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.command.ServerCommandSource;

import java.util.Arrays;
import java.util.List;

/**
 * FOURNISSEURS DE SUGGESTIONS Brigadier réutilisables pour l'autocomplétion des
 * commandes Harbor. Chaque champ est un {@link SuggestionProvider} branché via
 * {@code .suggests(...)} sur l'argument concerné.
 *
 * <p>Le filtrage par le texte déjà tapé est délégué à {@link CommandSource}
 * ({@code suggestMatching} / {@code suggestIdentifiers}) qui ne renvoie que les
 * entrées correspondant au « remaining input » du builder. On ne modifie jamais
 * l'exécution des commandes : ces providers ne servent qu'à proposer des valeurs.
 */
public final class Suggest {

    private Suggest() {}

    /** Tous les blocs enregistrés (harbor: + minecraft:). */
    public static final SuggestionProvider<ServerCommandSource> BLOCKS =
            (ctx, builder) -> CommandSource.suggestIdentifiers(Registries.BLOCK.getIds().stream(), builder);

    /** Tous les items enregistrés (harbor: + minecraft:). */
    public static final SuggestionProvider<ServerCommandSource> ITEMS =
            (ctx, builder) -> CommandSource.suggestIdentifiers(Registries.ITEM.getIds().stream(), builder);

    /** Tous les enchantements (registre dynamique lié au serveur). */
    public static final SuggestionProvider<ServerCommandSource> ENCHANTS =
            (ctx, builder) -> CommandSource.suggestIdentifiers(
                    ctx.getSource().getRegistryManager().get(RegistryKeys.ENCHANTMENT).getIds().stream(), builder);

    /** Noms des joueurs actuellement en ligne. */
    public static final SuggestionProvider<ServerCommandSource> PLAYERS =
            (ctx, builder) -> CommandSource.suggestMatching(
                    Arrays.asList(ctx.getSource().getServer().getPlayerNames()), builder);

    /** Noms des warps publics (+ destinations réservées spawn / donjons). */
    public static final SuggestionProvider<ServerCommandSource> WARPS =
            (ctx, builder) -> CommandSource.suggestMatching(Warps.getWarpNames(), builder);

    /** Ids des kits disponibles. */
    public static final SuggestionProvider<ServerCommandSource> KITS =
            (ctx, builder) -> CommandSource.suggestMatching(Kits.getKitNames(), builder);

    /** Domiciles du joueur qui tape la commande. */
    public static final SuggestionProvider<ServerCommandSource> HOMES =
            (ctx, builder) -> {
                var pl = ctx.getSource().getPlayer();
                return CommandSource.suggestMatching(
                        pl == null ? List.of() : Homes.getHomeNames(pl.getUuid()), builder);
            };

    /** Valeurs fixes du masque de build. */
    public static final SuggestionProvider<ServerCommandSource> MASK =
            (ctx, builder) -> CommandSource.suggestMatching(
                    List.of("air", "solid", "non-air", "none"), builder);

    /** Noms des groupes de permissions. */
    public static final SuggestionProvider<ServerCommandSource> GROUPS =
            (ctx, builder) -> CommandSource.suggestMatching(
                    gg.echelon.harbor.game.perms.Perms.getGroupNames(), builder);

    /** Ids des sites de vote configurés (config/harbor-votes.json). */
    public static final SuggestionProvider<ServerCommandSource> VOTE_SITES =
            (ctx, builder) -> CommandSource.suggestMatching(
                    VoteSites.all().stream().map(VoteSites.Site::id).toList(), builder);
}
