package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * S2C : ÉTAT COMPLET de l'interface de clan (écran /clan).
 * Envoyé à l'ouverture, sur changement réel, et au rafraîchissement demandé
 * par l'écran ouvert (2 s). Jamais par tick.
 * {@code open} = le serveur demande l'ouverture de l'écran (commande /clan).
 */
public record ClanUiPayload(boolean open,
                            boolean hasClan, String name, String tag, int points,
                            long createdAt, int eventsWon, boolean leader,
                            List<Member> members, List<String> sentInvites, List<Offer> offers,
                            List<Rank> ranking,
                            byte eventId, int eventSecondsLeft, int eventTotal, int myClanScore,
                            List<Score> eventTop, List<Won> history) implements CustomPayload {

    /** un membre de l'équipage. lastSeen = epoch secondes (0 = inconnu). */
    public record Member(UUID id, String name, boolean captain, boolean online,
                         long lastSeen, int contribution) {}

    /** une invitation REÇUE par le joueur. */
    public record Offer(String clanName, String tag, int points, int members) {}

    /** une ligne du classement. */
    public record Rank(String name, String tag, int points, int members, boolean mine) {}

    /** un score de l'événement en cours. */
    public record Score(String name, int score) {}

    /** une victoire passée. */
    public record Won(String eventName, String clanName) {}

    public static final Id<ClanUiPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "clan_ui"));

    public static final PacketCodec<RegistryByteBuf, ClanUiPayload> CODEC = PacketCodec.of(
            ClanUiPayload::write, ClanUiPayload::read);

    private void write(RegistryByteBuf buf) {
        buf.writeBoolean(open);
        buf.writeBoolean(hasClan);
        buf.writeString(name, 24);
        buf.writeString(tag, 8);
        buf.writeVarInt(points);
        buf.writeVarLong(createdAt);
        buf.writeVarInt(eventsWon);
        buf.writeBoolean(leader);

        buf.writeByte(members.size());
        for (Member m : members) {
            buf.writeUuid(m.id);
            buf.writeString(m.name, 24);
            buf.writeBoolean(m.captain);
            buf.writeBoolean(m.online);
            buf.writeVarLong(m.lastSeen);
            buf.writeVarInt(m.contribution);
        }
        buf.writeByte(sentInvites.size());
        for (String s : sentInvites) buf.writeString(s, 24);

        buf.writeByte(offers.size());
        for (Offer o : offers) {
            buf.writeString(o.clanName, 24);
            buf.writeString(o.tag, 8);
            buf.writeVarInt(o.points);
            buf.writeVarInt(o.members);
        }
        buf.writeByte(ranking.size());
        for (Rank r : ranking) {
            buf.writeString(r.name, 24);
            buf.writeString(r.tag, 8);
            buf.writeVarInt(r.points);
            buf.writeVarInt(r.members);
            buf.writeBoolean(r.mine);
        }

        buf.writeByte(eventId);
        buf.writeVarInt(eventSecondsLeft);
        buf.writeVarInt(eventTotal);
        buf.writeVarInt(myClanScore);
        buf.writeByte(eventTop.size());
        for (Score s : eventTop) {
            buf.writeString(s.name, 48);
            buf.writeVarInt(s.score);
        }
        buf.writeByte(history.size());
        for (Won w : history) {
            buf.writeString(w.eventName, 48);
            buf.writeString(w.clanName, 32);
        }
    }

    private static ClanUiPayload read(RegistryByteBuf buf) {
        boolean open = buf.readBoolean();
        boolean has = buf.readBoolean();
        String name = buf.readString(24), tag = buf.readString(8);
        int points = buf.readVarInt();
        long created = buf.readVarLong();
        int won = buf.readVarInt();
        boolean leader = buf.readBoolean();

        int n = buf.readByte();
        List<Member> members = new ArrayList<>(Math.max(0, n));
        for (int i = 0; i < n; i++) {
            members.add(new Member(buf.readUuid(), buf.readString(24), buf.readBoolean(),
                    buf.readBoolean(), buf.readVarLong(), buf.readVarInt()));
        }
        n = buf.readByte();
        List<String> sent = new ArrayList<>(Math.max(0, n));
        for (int i = 0; i < n; i++) sent.add(buf.readString(24));

        n = buf.readByte();
        List<Offer> offers = new ArrayList<>(Math.max(0, n));
        for (int i = 0; i < n; i++) {
            offers.add(new Offer(buf.readString(24), buf.readString(8), buf.readVarInt(), buf.readVarInt()));
        }
        n = buf.readByte();
        List<Rank> ranking = new ArrayList<>(Math.max(0, n));
        for (int i = 0; i < n; i++) {
            ranking.add(new Rank(buf.readString(24), buf.readString(8), buf.readVarInt(),
                    buf.readVarInt(), buf.readBoolean()));
        }

        byte ev = buf.readByte();
        int left = buf.readVarInt(), total = buf.readVarInt(), myScore = buf.readVarInt();
        n = buf.readByte();
        List<Score> top = new ArrayList<>(Math.max(0, n));
        for (int i = 0; i < n; i++) top.add(new Score(buf.readString(48), buf.readVarInt()));
        n = buf.readByte();
        List<Won> hist = new ArrayList<>(Math.max(0, n));
        for (int i = 0; i < n; i++) hist.add(new Won(buf.readString(48), buf.readString(32)));

        return new ClanUiPayload(open, has, name, tag, points, created, won, leader,
                members, sent, offers, ranking, ev, left, total, myScore, top, hist);
    }

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
