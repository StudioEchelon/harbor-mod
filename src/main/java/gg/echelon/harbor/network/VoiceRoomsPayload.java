package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** S2C : état des salons vocaux (liste + membres + ton salon actuel). */
public record VoiceRoomsPayload(List<Room> rooms, int myRoom) implements CustomPayload {

    public record Member(UUID id, String name) {}

    public record Room(int id, String name, boolean isPrivate, UUID owner, List<Member> members) {}

    public static final Id<VoiceRoomsPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "voice_rooms"));

    public static final PacketCodec<RegistryByteBuf, VoiceRoomsPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeVarInt(p.rooms.size());
                for (Room r : p.rooms) {
                    buf.writeVarInt(r.id());
                    buf.writeString(r.name(), 32);
                    buf.writeBoolean(r.isPrivate());
                    buf.writeUuid(r.owner());
                    buf.writeVarInt(r.members().size());
                    for (Member m : r.members()) {
                        buf.writeUuid(m.id());
                        buf.writeString(m.name(), 16);
                    }
                }
                buf.writeVarInt(p.myRoom);
            },
            buf -> {
                int n = buf.readVarInt();
                List<Room> rooms = new ArrayList<>(n);
                for (int i = 0; i < n; i++) {
                    int id = buf.readVarInt();
                    String name = buf.readString(32);
                    boolean priv = buf.readBoolean();
                    UUID owner = buf.readUuid();
                    int mc = buf.readVarInt();
                    List<Member> members = new ArrayList<>(mc);
                    for (int j = 0; j < mc; j++) {
                        members.add(new Member(buf.readUuid(), buf.readString(16)));
                    }
                    rooms.add(new Room(id, name, priv, owner, members));
                }
                return new VoiceRoomsPayload(rooms, buf.readVarInt());
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
