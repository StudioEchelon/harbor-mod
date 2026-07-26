package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.List;

/** S2C : lance l'anim de crate — bande d'items défilés + index gagnant + rareté (0..3). */
public record CrateOpenPayload(BlockPos pos, byte rarity, int winIndex,
                               List<Identifier> reel) implements CustomPayload {

    public static final Id<CrateOpenPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "crate_open"));

    public static final PacketCodec<RegistryByteBuf, CrateOpenPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeBlockPos(p.pos);
                buf.writeByte(p.rarity);
                buf.writeVarInt(p.winIndex);
                buf.writeVarInt(p.reel.size());
                for (Identifier id : p.reel) buf.writeIdentifier(id);
            },
            buf -> {
                BlockPos pos = buf.readBlockPos();
                byte rarity = buf.readByte();
                int win = buf.readVarInt();
                int n = buf.readVarInt();
                List<Identifier> reel = new ArrayList<>(n);
                for (int i = 0; i < n; i++) reel.add(buf.readIdentifier());
                return new CrateOpenPayload(pos, rarity, win, reel);
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
