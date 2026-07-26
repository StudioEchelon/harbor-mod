package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * S2C : marqueur d'un ÉVÉNEMENT DE MONDE « à l'horizon » de la mer partagée
 * (Phase 4). Suit le patron de {@link OceanEventPayload}/{@link SeaEventPayload}
 * mais isolé — il ne clobber pas la bannière des événements-océan ambiants.
 *
 * <ul>
 *   <li>{@code state} : 0 apparition, 1 en cours, 2 terminé/nettoyé ;</li>
 *   <li>{@code type}  : 0 Fort Hanté, 1 Navire Fantôme, 2 Kraken ;</li>
 *   <li>{@code x}/{@code z} : position du site (pour la boussole du HUD) ;</li>
 *   <li>{@code secondsLeft} : temps restant du contrat (barre de progression).</li>
 * </ul>
 *
 * <p>Envoyé à TOUS les joueurs de la dimension d'expédition : un seul événement
 * actif à la fois côté serveur (plafond dur), donc pas besoin d'identifiant.</p>
 */
public record WorldEventPayload(byte state, byte type, double x, double z, int secondsLeft)
        implements CustomPayload {

    public static final Id<WorldEventPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "world_event"));

    public static final PacketCodec<RegistryByteBuf, WorldEventPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeByte(p.state);
                buf.writeByte(p.type);
                buf.writeDouble(p.x);
                buf.writeDouble(p.z);
                buf.writeVarInt(p.secondsLeft);
            },
            buf -> new WorldEventPayload(buf.readByte(), buf.readByte(),
                    buf.readDouble(), buf.readDouble(), buf.readVarInt()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
