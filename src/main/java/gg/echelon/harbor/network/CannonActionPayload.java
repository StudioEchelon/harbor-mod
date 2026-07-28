package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * C2S : action sur le CANON auquel le joueur est rattaché (poste de tir ou GUI
 * ouverte). Aucune position n'est transmise — le serveur ne connaît qu'un
 * canon par joueur, ce qui rend impossible de piloter la pièce d'un voisin.
 *
 * <p>{@code op} : 0 = quitter le poste · 1 = choisir la munition {@code extra}
 * · 2 = cycler la munition dans le sens {@code arg} · 3 = charger tout le stock
 * du type {@code extra} · 4 = décharger le type {@code extra} · 5 = charger la
 * poudre · 6 = FEU · 7 = rafraîchir l'état.
 */
public record CannonActionPayload(byte op, byte arg, int extra) implements CustomPayload {

    public static final byte OP_LEAVE = 0;
    public static final byte OP_SELECT = 1;
    public static final byte OP_CYCLE_AMMO = 2;
    public static final byte OP_LOAD = 3;
    public static final byte OP_UNLOAD = 4;
    public static final byte OP_POWDER = 5;
    public static final byte OP_FIRE = 6;
    public static final byte OP_REFRESH = 7;

    public static final Id<CannonActionPayload> ID =
            new Id<>(Identifier.of(Harbor.MOD_ID, "cannon_action"));

    public static final PacketCodec<RegistryByteBuf, CannonActionPayload> CODEC = PacketCodec.of(
            (p, buf) -> { buf.writeByte(p.op); buf.writeByte(p.arg); buf.writeVarInt(p.extra); },
            buf -> new CannonActionPayload(buf.readByte(), buf.readByte(), buf.readVarInt()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
