package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * S2C : signal d'ouverture du WIKI / GUIDE in-game (commandes /wiki, /guide,
 * /aide, ou entrée « Guide » du HUB de la boussole).
 * <p>Le contenu du wiki est 100 % statique côté client : le payload ne porte
 * qu'un octet {@code category} = l'onglet à ouvrir en premier (0 par défaut).
 * Le serveur peut ainsi pointer le joueur vers la bonne page depuis un toast
 * d'onboarding.</p>
 */
public record WikiOpenPayload(int category) implements CustomPayload {

    public static final Id<WikiOpenPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "wiki_open"));

    public static final PacketCodec<RegistryByteBuf, WikiOpenPayload> CODEC = PacketCodec.of(
            (p, buf) -> buf.writeVarInt(p.category),
            buf -> new WikiOpenPayload(buf.readVarInt()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
