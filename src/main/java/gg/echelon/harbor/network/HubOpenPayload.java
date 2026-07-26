package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * S2C : signal d'ouverture du HUB (boussole de la hotbar).
 * <p>Porte un simple masque de bits {@code unlocked} : chaque bit indique si
 * un raccourci est débloqué pour ce joueur (selon son rang, à terme). Pour
 * l'instant le serveur envoie {@code ~0} (tout débloqué) — l'écran est prêt à
 * griser des boutons dès que la logique de rang sera branchée.</p>
 */
public record HubOpenPayload(int unlocked) implements CustomPayload {

    public static final Id<HubOpenPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "hub_open"));

    public static final PacketCodec<RegistryByteBuf, HubOpenPayload> CODEC = PacketCodec.of(
            (p, buf) -> buf.writeVarInt(p.unlocked),
            buf -> new HubOpenPayload(buf.readVarInt()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
