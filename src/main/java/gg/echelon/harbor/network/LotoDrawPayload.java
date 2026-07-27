package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * S2C : un numéro vient d'être tiré (toutes les ~2 s pendant une partie).
 *
 * number : le numéro (1..90).
 * index : rang du tirage (1-based, « n° X/60 »).
 * tier : palier atteint PAR CE TIRAGE (0 aucun, 1 quine, 2 double quine, 3 carton).
 * amount : CoinZ crédités par ce palier (0 si tier = 0 ; cumule si plusieurs
 *          paliers tombent d'un coup — ex : quine + double sur le même numéro).
 * finished : true si la partie s'arrête sur ce numéro (carton ou 60e tirage).
 */
public record LotoDrawPayload(byte number, int index, byte tier, int amount,
                              boolean finished) implements CustomPayload {

    public static final Id<LotoDrawPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "loto_draw"));

    public static final PacketCodec<RegistryByteBuf, LotoDrawPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeByte(p.number);
                buf.writeVarInt(p.index);
                buf.writeByte(p.tier);
                buf.writeVarInt(p.amount);
                buf.writeBoolean(p.finished);
            },
            buf -> new LotoDrawPayload(buf.readByte(), buf.readVarInt(),
                    buf.readByte(), buf.readVarInt(), buf.readBoolean()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
