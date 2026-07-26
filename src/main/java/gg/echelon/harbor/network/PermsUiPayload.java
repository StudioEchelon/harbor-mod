package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * S2C : ÉTAT COMPLET de l'écran /perms. Envoyé à l'ouverture et après chaque
 * mutation. Jamais par tick.
 * <p>{@code nodesCsv} d'un groupe : nœuds explicites séparés par ';', les
 * négations préfixées par '-'. {@code parentsCsv} : parents séparés par ','.
 * <p>Pour un joueur : {@code groupsCsv} = groupes permanents, {@code temp} =
 * résumé lisible des assignations temporaires ("" si aucune).
 */
public record PermsUiPayload(boolean open, List<Group> groups, List<Player> players) implements CustomPayload {

    public record Group(String name, String prefix, int weight, boolean isDefault,
                        String parentsCsv, String nodesCsv) {}

    public record Player(String name, String groupsCsv, String temp) {}

    public static final Id<PermsUiPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "perms_ui"));

    public static final PacketCodec<RegistryByteBuf, PermsUiPayload> CODEC = PacketCodec.of(
            PermsUiPayload::write, PermsUiPayload::read);

    private void write(RegistryByteBuf buf) {
        buf.writeBoolean(open);
        buf.writeVarInt(groups.size());
        for (Group g : groups) {
            buf.writeString(g.name(), 48);
            buf.writeString(g.prefix(), 64);
            buf.writeVarInt(g.weight());
            buf.writeBoolean(g.isDefault());
            buf.writeString(g.parentsCsv(), 256);
            buf.writeString(g.nodesCsv(), 1024);
        }
        buf.writeVarInt(players.size());
        for (Player p : players) {
            buf.writeString(p.name(), 24);
            buf.writeString(p.groupsCsv(), 256);
            buf.writeString(p.temp(), 256);
        }
    }

    private static PermsUiPayload read(RegistryByteBuf buf) {
        boolean open = buf.readBoolean();
        int n = buf.readVarInt();
        List<Group> groups = new ArrayList<>(Math.max(0, n));
        for (int i = 0; i < n; i++) {
            groups.add(new Group(buf.readString(48), buf.readString(64), buf.readVarInt(),
                    buf.readBoolean(), buf.readString(256), buf.readString(1024)));
        }
        n = buf.readVarInt();
        List<Player> players = new ArrayList<>(Math.max(0, n));
        for (int i = 0; i < n; i++) {
            players.add(new Player(buf.readString(24), buf.readString(256), buf.readString(256)));
        }
        return new PermsUiPayload(open, groups, players);
    }

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
