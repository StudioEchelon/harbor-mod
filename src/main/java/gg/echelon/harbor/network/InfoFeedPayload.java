package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.text.Text;
import net.minecraft.text.TextCodecs;
import net.minecraft.util.Identifier;

/**
 * S2C : une entrée du FIL D'INFOS ({@code client/InfoFeedHud}). Tout le bruit
 * systémique du mod (progression, événements, gains, récompenses, machines…)
 * passe par là au lieu de tomber dans le chat.
 *
 * <p>On transporte le {@link Text} déjà construit (même codec que le chat
 * vanilla) : les émetteurs n'ont rien à changer à leurs libellés, seul le canal
 * change. {@code accent} = RVB du liseré (0 = accent par défaut du fil).
 *
 * <p>Le point d'entrée serveur est {@code game.Notify} — ne jamais envoyer ce
 * payload à la main.
 */
public record InfoFeedPayload(Text text, int accent) implements CustomPayload {

    public static final Id<InfoFeedPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "info_feed"));

    public static final PacketCodec<RegistryByteBuf, InfoFeedPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                TextCodecs.REGISTRY_PACKET_CODEC.encode(buf, p.text);
                buf.writeVarInt(p.accent);
            },
            buf -> new InfoFeedPayload(TextCodecs.REGISTRY_PACKET_CODEC.decode(buf), buf.readVarInt()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
