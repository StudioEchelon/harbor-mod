package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * S2C : état d'un ÉVÉNEMENT DE CLAN pour le HUD scoreboard (haut droite).
 * eventId : 0..9 (voir ClanEvents), phase : 0 début, 1 en cours, 2 fin.
 * top : top 3 clans (nom affiché + score). myScore : contribution perso du joueur.
 */
public record ClanEventPayload(byte eventId, byte phase, int secondsLeft, int totalSeconds,
                               int myScore, List<Entry> top) implements CustomPayload {

    public record Entry(String name, int score) {}

    public static final Id<ClanEventPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "clan_event"));

    public static final PacketCodec<RegistryByteBuf, ClanEventPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeByte(p.eventId);
                buf.writeByte(p.phase);
                buf.writeVarInt(p.secondsLeft);
                buf.writeVarInt(p.totalSeconds);
                buf.writeVarInt(p.myScore);
                buf.writeByte(p.top.size());
                for (Entry e : p.top) {
                    buf.writeString(e.name, 48);
                    buf.writeVarInt(e.score);
                }
            },
            buf -> {
                byte id = buf.readByte(), phase = buf.readByte();
                int secs = buf.readVarInt(), total = buf.readVarInt(), my = buf.readVarInt();
                int n = buf.readByte();
                List<Entry> top = new ArrayList<>(n);
                for (int i = 0; i < n; i++) top.add(new Entry(buf.readString(48), buf.readVarInt()));
                return new ClanEventPayload(id, phase, secs, total, my, top);
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
