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
 * S2C : ÉTAT COMPLET du panneau /staff. Envoyé à l'ouverture et après chaque
 * action, JAMAIS par tick (rafraîchi côté client toutes les 2 s tant qu'il est
 * ouvert, via une demande C2S).
 * <ul>
 *   <li>{@link Player} : un joueur EN LIGNE + son état (grade, ping, monde,
 *       muet/gelé/nb warns) ;</li>
 *   <li>{@link Sanc} : une sanction EN COURS (mute ou ban), avec son instant
 *       d'expiration ABSOLU — le client fait s'écouler le compteur tout seul,
 *       sans nouveau paquet ;</li>
 *   <li>{@link Hist} : une entrée de l'historique des sanctions (récent d'abord) ;</li>
 *   <li>{@link Report} : un signalement en attente (file /report).</li>
 * </ul>
 *
 * <p>{@code perms} est un MASQUE des nœuds que porte le destinataire. Il ne sert
 * QU'À griser des boutons et à afficher la raison : le serveur revérifie chaque
 * nœud dans {@code Moderation.handle} — un client modifié n'obtient rien de plus.
 */
public record StaffUiPayload(boolean open, int perms, List<Player> players, List<Sanc> sanctions,
                             List<Hist> history, List<Report> reports) implements CustomPayload {

    // ── masque de permissions (miroir client-only des nœuds MOD_*) ──────────
    public static final int P_REPORTS = 1, P_MUTE = 2, P_KICK = 4, P_BAN = 8,
            P_FREEZE = 16, P_WARN = 32, P_CLEARCHAT = 64, P_TP = 128;

    /**
     * {@code muteInfo} : "" si non muet, sinon durée restante lisible ("perm" ou "12m").
     * {@code rank} : libellé de grade (préfixe nettoyé de ses codes §), "" si aucun.
     * {@code world} : chemin de la dimension courante (« overworld », « the_nether »…).
     */
    public record Player(UUID id, String name, String rank, int ping, String world,
                         boolean muted, boolean frozen, int warns, String muteInfo) {}

    /**
     * Sanction ACTIVE. {@code kind} : "mute" ou "ban". {@code expiry} = instant
     * absolu d'expiration en ms epoch, 0 = permanent. Le client en dérive un
     * compte à rebours vivant sans réinterroger le serveur.
     */
    public record Sanc(String kind, String target, String by, String reason, long expiry) {}

    public record Hist(String time, String staff, String action, String target, String detail) {}

    public record Report(int id, String time, String reporter, String target, String reason) {}

    public static final Id<StaffUiPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "staff_ui"));

    public static final PacketCodec<RegistryByteBuf, StaffUiPayload> CODEC = PacketCodec.of(
            StaffUiPayload::write, StaffUiPayload::read);

    private void write(RegistryByteBuf buf) {
        buf.writeBoolean(open);
        buf.writeVarInt(perms);
        buf.writeVarInt(players.size());
        for (Player p : players) {
            buf.writeUuid(p.id());
            buf.writeString(p.name(), 24);
            buf.writeString(p.rank(), 24);
            buf.writeVarInt(p.ping());
            buf.writeString(p.world(), 32);
            buf.writeBoolean(p.muted());
            buf.writeBoolean(p.frozen());
            buf.writeVarInt(p.warns());
            buf.writeString(p.muteInfo(), 24);
        }
        buf.writeVarInt(sanctions.size());
        for (Sanc s : sanctions) {
            buf.writeString(s.kind(), 8);
            buf.writeString(s.target(), 24);
            buf.writeString(s.by(), 24);
            buf.writeString(s.reason(), 200);
            buf.writeLong(s.expiry());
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
        int perms = buf.readVarInt();
        int n = buf.readVarInt();
        List<Player> players = new ArrayList<>(Math.max(0, n));
        for (int i = 0; i < n; i++)
            players.add(new Player(buf.readUuid(), buf.readString(24), buf.readString(24),
                    buf.readVarInt(), buf.readString(32), buf.readBoolean(), buf.readBoolean(),
                    buf.readVarInt(), buf.readString(24)));
        n = buf.readVarInt();
        List<Sanc> sanctions = new ArrayList<>(Math.max(0, n));
        for (int i = 0; i < n; i++)
            sanctions.add(new Sanc(buf.readString(8), buf.readString(24), buf.readString(24),
                    buf.readString(200), buf.readLong()));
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
        return new StaffUiPayload(open, perms, players, sanctions, history, reports);
    }

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
