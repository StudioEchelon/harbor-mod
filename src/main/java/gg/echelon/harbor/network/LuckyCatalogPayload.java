package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * S2C : ouvre le CATALOGUE des issues du lucky block et transporte la table des
 * poids FAISANT AUTORITÉ.
 *
 * <p>Pourquoi envoyer les poids alors que {@code LuckyDrift} vit déjà dans le
 * source set commun ? Parce qu'un client d'une version antérieure afficherait
 * sinon les cotes de SA table à lui après un rééquilibrage serveur. Le client
 * garde donc sa copie locale en secours (solo / desync) mais préfère toujours
 * celle-ci. Les libellés et descriptions, eux, restent lus dans le code commun :
 * ils ne changent pas la promesse de tirage, et 40 chaînes par ouverture d'écran
 * seraient du gaspillage.</p>
 *
 * <p>Envoyé UNIQUEMENT à l'ouverture (clic droit sur le bloc posé). Une
 * quarantaine de varints ≤ 9 : ~40 octets sur le fil.</p>
 *
 * <p>⚠️ Ce paquet ne contient <b>aucune</b> information sur un tirage en cours —
 * il liste ce qui est possible, jamais ce qui vient de sortir.</p>
 *
 * @param weights poids de tirage, même indexation que {@code LuckyDrift.NAMES}
 */
public record LuckyCatalogPayload(int[] weights) implements CustomPayload {

    /** garde-fou anti-paquet aberrant (table corrompue / hostile). */
    private static final int MAX = 256;

    public static final Id<LuckyCatalogPayload> ID =
            new Id<>(Identifier.of(Harbor.MOD_ID, "lucky_catalog"));

    public static final PacketCodec<RegistryByteBuf, LuckyCatalogPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeVarInt(p.weights.length);
                for (int w : p.weights) buf.writeVarInt(w);
            },
            buf -> {
                int n = Math.min(MAX, Math.max(0, buf.readVarInt()));
                int[] w = new int[n];
                for (int i = 0; i < n; i++) w[i] = Math.max(0, buf.readVarInt());
                return new LuckyCatalogPayload(w);
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
