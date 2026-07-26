package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** S2C : taille de pile d'un mob stické (par entityId). 0 = plus stické (retirer le badge). */
public record StackSizePayload(int entityId, int stackSize) implements CustomPayload {

    public static final Id<StackSizePayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "stack_size"));

    public static final PacketCodec<RegistryByteBuf, StackSizePayload> CODEC = PacketCodec.of(
            (p, buf) -> { buf.writeVarInt(p.entityId); buf.writeVarInt(p.stackSize); },
            buf -> new StackSizePayload(buf.readVarInt(), buf.readVarInt()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
