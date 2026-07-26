package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * S2C : ÉTAT COMPLET du panneau /staff. Envoyé à l'ouverture et après chaque
 * action, JAMAIS par tick (rafraîchi côté client toutes les 2 s tant qu'il est
 * ouvert, via une demande C2S).
 * <ul>
 *   <li>{@link Player} : un joueur EN LIGNE + son état (muet/gelé/nb warns) ;</li>
 *   <li>{@link Hist} : une entrée de l'historique des sanctions (récent d'abord) ;</li>
 *   <li>{@link Report} : un signalement en attente (file /report).</li>
 * </ul>
 */
public record StaffUiPayload(boolean open, List<Player> players, List<Hist> history,
                             List<Report> reports) implements CustomPayload {

    /** {@code muteInfo} : "" si non muet, sinon durée restante lisible ("perm" ou "12m"). */
    public record Player(String name, boolean muted, boolean frozen, int warns, String muteInfo) {}

    public record Hist(String time, String staff, String action, String target, String detail) {}

    public record Report(int id, String time, String reporter, String target, String reason) {}

    public static final Id<StaffUiPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "staff_ui"));

    public static final PacketCodec<RegistryByteBuf, StaffUiPayload> CODEC = PacketCodec.of(
            StaffUiPayload::write, StaffUiPayload::read);

    private void write(RegistryByteBuf buf) {
        buf.writeBoolean(open);
        buf.writeVarInt(players.size());
        for (Player p : players) {
            buf.writeString(p.name(), 24);
            buf.writeBoolean(p.muted());
            buf.writeBoolean(p.frozen());
            buf.writeVarInt(p.warns());
            buf.writeString(p.muteInfo(), 24);
        }
        buf.writeVarInt(history.size());
        for (Hist h : history) {
            buf.writeString(h.time(), 24);
            buf.writeString(h.staff(), 24);
            buf.writeString(h.action(), 16);
            buf.writeString(h.target(), 24);
            buf.writeString(h.detail(), 200);
        }
        buf.writeVarInt(reports.size());
        for (Report r : reports) {
            buf.writeVarInt(r.id());
            buf.writeString(r.time(), 24);
            buf.writeString(r.reporter(), 24);
            buf.writeString(r.target(), 24);
            buf.writeString(r.reason(), 200);
        }
    }

    private static StaffUiPayload read(RegistryByteBuf buf) {
        boolean open = buf.readBoolean();
        int n = buf.readVarInt();
        List<Player> players = new ArrayList<>(Math.max(0, n));
        for (int i = 0; i < n; i++)
            players.add(new Player(buf.readString(24), buf.readBoolean(), buf.readBoolean(),
                    buf.readVarInt(), buf.readString(24)));
        n = buf.readVarInt();
        List<Hist> history = new ArrayList<>(Math.max(0, n));
        for (int i = 0; i < n; i++)
            history.add(new Hist(buf.readString(24), buf.readString(24), buf.readString(16),
                    buf.readString(24), buf.readString(200)));
        n = buf.readVarInt();
        List<Report> reports = new ArrayList<>(Math.max(0, n));
        for (int i = 0; i < n; i++)
            reports.add(new Report(buf.readVarInt(), buf.readString(24), buf.readString(24),
                    buf.readString(24), buf.readString(200)));
        return new StaffUiPayload(open, players, history, reports);
    }

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
