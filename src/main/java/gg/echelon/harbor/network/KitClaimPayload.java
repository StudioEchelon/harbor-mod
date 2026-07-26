package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** C2S : le joueur clique « RÉCLAMER » sur un kit. Le serveur re-vérifie le cooldown. */
public record KitClaimPayload(String name) implements CustomPayload {

    public static final Id<KitClaimPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "kit_claim"));

    public static final PacketCodec<RegistryByteBuf, KitClaimPayload> CODEC = PacketCodec.of(
            (p, buf) -> buf.writeString(p.name),
            buf -> new KitClaimPayload(buf.readString()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
