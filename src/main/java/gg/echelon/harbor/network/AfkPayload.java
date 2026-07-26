package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** S2C : statut AFK du joueur local → petit indicateur HUD discret. */
public record AfkPayload(boolean afk) implements CustomPayload {

    public static final Id<AfkPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "afk"));

    public static final PacketCodec<RegistryByteBuf, AfkPayload> CODEC = PacketCodec.of(
            (p, buf) -> buf.writeBoolean(p.afk),
            buf -> new AfkPayload(buf.readBoolean()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
