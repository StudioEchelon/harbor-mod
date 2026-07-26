package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * C2S : « re-scanne mon radeau ». Envoyé UNIQUEMENT tant que l'écran /raft
 * est ouvert (à l'ouverture puis toutes les ~2 s) — zéro trafic sinon.
 */
public record RaftPreviewRequestPayload() implements CustomPayload {

    public static final RaftPreviewRequestPayload INSTANCE = new RaftPreviewRequestPayload();

    public static final Id<RaftPreviewRequestPayload> ID =
            new Id<>(Identifier.of(Harbor.MOD_ID, "raft_preview_req"));

    public static final PacketCodec<RegistryByteBuf, RaftPreviewRequestPayload> CODEC =
            PacketCodec.of((p, buf) -> {}, buf -> INSTANCE);

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
