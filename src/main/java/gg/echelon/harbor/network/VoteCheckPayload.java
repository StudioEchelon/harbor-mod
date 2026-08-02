package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * C2S : le joueur clique « J'ai voté » dans l'écran {@code /vote}.
 *
 * <p><b>Aucune donnée.</b> Et c'est volontaire : le client ne dit ni QUI il est,
 * ni QUEL site vérifier. Le serveur connaît déjà l'expéditeur du paquet, décide
 * seul des sites à interroger et applique seul la limite de fréquence
 * ({@link gg.echelon.harbor.game.VoteCheck#COOLDOWN_MS}). Un client modifié ne
 * gagne donc rien à envoyer ce paquet en boucle : il se fait simplement
 * répondre « attends ».</p>
 */
public record VoteCheckPayload() implements CustomPayload {

    public static final Id<VoteCheckPayload> ID =
            new Id<>(Identifier.of(Harbor.MOD_ID, "vote_check"));

    public static final PacketCodec<RegistryByteBuf, VoteCheckPayload> CODEC =
            PacketCodec.of((p, buf) -> { }, buf -> new VoteCheckPayload());

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
