package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.UUID;

/**
 * Profil d'UN joueur, diffusé à TOUT LE MONDE : la teinte et le skin sont
 * visibles par les autres (tablist, chat, rendu), donc chaque changement est
 * rebroadcasté plutôt qu'envoyé au seul propriétaire.
 *
 * @param open true seulement pour le paquet qui répond à {@code /profil} —
 *             il ouvre l'écran chez son propriétaire. Les diffusions passives
 *             sont à false et ne font que mettre à jour le cache.
 */
public record ProfilePayload(UUID player, int tint, String skin, boolean open) implements CustomPayload {

    public static final CustomPayload.Id<ProfilePayload> ID =
            new CustomPayload.Id<>(Identifier.of(Harbor.MOD_ID, "profile"));

    public static final PacketCodec<RegistryByteBuf, ProfilePayload> CODEC =
            PacketCodec.of((value, buf) -> {
                buf.writeUuid(value.player());
                buf.writeInt(value.tint());
                buf.writeString(value.skin() == null ? "" : value.skin(), 256);
                buf.writeBoolean(value.open());
            }, buf -> {
                UUID id = buf.readUuid();
                int tint = buf.readInt();
                String skin = buf.readString(256);
                return new ProfilePayload(id, tint, skin, buf.readBoolean());
            });

    @Override
    public Id<? extends CustomPayload> getId() { return ID; }
}
