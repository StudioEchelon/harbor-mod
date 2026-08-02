package gg.echelon.harbor.game;

import gg.echelon.harbor.network.InfoFeedPayload;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;

/**
 * POINT DE PASSAGE UNIQUE de tout ce que le mod « dit » au joueur.
 *
 * <p>Le chat était noyé : ~600 {@code sendMessage} pour 140 fichiers, dont
 * l'écrasante majorité tombait dans le chat. Résultat : le chat n'était plus
 * lisible comme canal de discussion. Cette façade range chaque message dans le
 * bon canal. <b>N'appelle plus jamais {@code player.sendMessage(...)}
 * directement</b> — passe par une des quatre méthodes ci-dessous.
 *
 * <h2>La règle (à appliquer pour tout nouveau message)</h2>
 * <ul>
 *   <li><b>{@link #chat}</b> — CONVERSATION uniquement : messages entre joueurs
 *       ({@code /msg}, chat de clan, chat global), annonces d'administration.
 *       Le chat doit rester un vrai canal de discussion : si ce n'est pas
 *       quelqu'un qui parle à quelqu'un, ça ne va pas dans le chat.</li>
 *   <li><b>{@link #info}</b> — INFORMATION AMBIANTE : objectifs et nudges,
 *       événements, montées de niveau de métier, avancement de quête, gains
 *       d'Or, bestiaire, récompenses, retours de machines… C'est le gros du
 *       volume, et c'est le défaut quand on hésite. Va dans le FIL D'INFOS
 *       ({@code client/InfoFeedHud}) : 6 lignes max, fondu, disparition
 *       automatique, regroupement des répétitions en « ×3 ».</li>
 *   <li><b>{@link #action}</b> — RETOUR D'ACTION IMMÉDIAT : « pas assez d'Or »,
 *       « rechargement… », « il te faut une clé », confirmation d'achat. Le
 *       joueur vient de cliquer, il regarde son curseur : barre d'action.</li>
 *   <li><b>{@link #both}</b> — visibilité immédiate <i>et</i> trace consultable
 *       (récompense rare, record serveur). <b>RARE et volontaire</b> : en
 *       abuser recrée exactement le problème qu'on vient de corriger.</li>
 * </ul>
 *
 * <p>ÉVÉNEMENT MAJEUR (lune de sang, assaut, raid) → titre à l'écran, déjà géré
 * ailleurs ({@code sendTitle}/HUDs dédiés) : ne pas passer par ici.
 *
 * <p>Repli sûr : si le client n'a pas le mod (ou n'accepte pas le payload), les
 * {@link #info} retombent dans le chat — on ne perd jamais un message.
 */
public final class Notify {

    /** accents DA Harbor pour le liseré du fil (0 = accent par défaut). */
    public static final int DEFAULT = 0;
    public static final int GREEN = Notices.GREEN, TEAL = Notices.TEAL,
            GOLD = Notices.GOLD, RED = Notices.RED, LILAC = Notices.LILAC;

    private Notify() {}

    public static void init() {
        PayloadTypeRegistry.playS2C().register(InfoFeedPayload.ID, InfoFeedPayload.CODEC);
    }

    // ── INFORMATION AMBIANTE → fil d'infos ────────────────────────────────

    public static void info(PlayerEntity pl, Text text) {
        info(pl, text, DEFAULT);
    }

    /**
     * MARQUEUR SYSTÈME — toute ligne qui ne vient pas d'un joueur commence par
     * un liseré menthe « ⁞ ». Un message de joueur commence TOUJOURS par une
     * pastille de grade ou un pseudo : les deux familles ne se confondent plus.
     */
    public static net.minecraft.text.MutableText system(Text body) {
        return net.minecraft.text.Text.literal("⁞ ")
                .setStyle(net.minecraft.text.Style.EMPTY
                        .withColor(net.minecraft.text.TextColor.fromRgb(0x5AE68C)))
                .append(body);
    }

    public static void info(PlayerEntity pl, Text text, int accent) {
        if (text == null) return;
        text = system(text);   // toute notification système porte son liseré
        if (!(pl instanceof ServerPlayerEntity sp)) {   // client / faux joueur : rien à pousser
            if (pl != null) pl.sendMessage(text, false);
            return;
        }
        if (ServerPlayNetworking.canSend(sp, InfoFeedPayload.ID)) {
            ServerPlayNetworking.send(sp, new InfoFeedPayload(text, accent));
        } else {
            sp.sendMessage(text, false);   // client vanilla : on ne perd pas l'info
        }
    }

    /** même chose pour tout le monde (annonce d'événement, record serveur…). */
    public static void infoAll(MinecraftServer server, Text text) {
        infoAll(server, text, DEFAULT);
    }

    public static void infoAll(MinecraftServer server, Text text, int accent) {
        if (server == null || text == null) return;
        for (ServerPlayerEntity sp : server.getPlayerManager().getPlayerList()) info(sp, text, accent);
    }

    // ── RETOUR D'ACTION IMMÉDIAT → barre d'action ─────────────────────────

    public static void action(PlayerEntity pl, Text text) {
        if (pl != null && text != null) pl.sendMessage(text, true);
    }

    // ── CONVERSATION → chat (et rien d'autre) ─────────────────────────────

    public static void chat(PlayerEntity pl, Text text) {
        if (pl != null && text != null) pl.sendMessage(text, false);
    }

    public static void chatAll(MinecraftServer server, Text text) {
        if (server == null || text == null) return;
        for (ServerPlayerEntity sp : server.getPlayerManager().getPlayerList()) sp.sendMessage(text, false);
    }

    // ── EXCEPTIONNEL : visibilité + historique ────────────────────────────

    /** À n'utiliser que pour ce qui doit rester consultable après coup. */
    public static void both(PlayerEntity pl, Text text) {
        both(pl, text, DEFAULT);
    }

    public static void both(PlayerEntity pl, Text text, int accent) {
        info(pl, text, accent);
        if (pl instanceof ServerPlayerEntity sp
                && ServerPlayNetworking.canSend(sp, InfoFeedPayload.ID)) {
            sp.sendMessage(text, false);   // info() a déjà écrit dans le chat sinon
        }
    }
}
