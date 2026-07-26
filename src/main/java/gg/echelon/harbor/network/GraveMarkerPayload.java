package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * S2C : la liste des TOMBES du joueur (envoyée à la mort, à la connexion, à
 * chaque récupération/expiration et pendant que des tombes flottent — pour
 * suivre leur dérive). Le client s'en sert pour dessiner le faisceau 3D
 * ({@link gg.echelon.harbor.client.fx.GraveWaypointFx}) et le marqueur à
 * l'écran avec la distance. Une liste vide = « range tous les waypoints ».
 *
 * <p>Chaque entrée : position monde, chemin de la dimension (pour n'afficher
 * que les tombes de la dimension courante) et un drapeau {@code floating}
 * (tombe-baril en pleine mer vs baril posé au sol) pour teinter le faisceau.</p>
 */
public record GraveMarkerPayload(List<Grave> graves) implements CustomPayload {

    /** une tombe visible : où, dans quelle dimension, et posée ou flottante. */
    public record Grave(double x, double y, double z, String dim, boolean floating) {}

    public static final Id<GraveMarkerPayload> ID =
            new Id<>(Identifier.of(Harbor.MOD_ID, "grave_markers"));

    public static final PacketCodec<RegistryByteBuf, GraveMarkerPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeVarInt(p.graves.size());
                for (Grave g : p.graves) {
                    buf.writeDouble(g.x());
                    buf.writeDouble(g.y());
                    buf.writeDouble(g.z());
                    buf.writeString(g.dim(), 64);
                    buf.writeBoolean(g.floating());
                }
            },
            buf -> {
                int n = buf.readVarInt();
                List<Grave> out = new ArrayList<>(n);
                for (int i = 0; i < n; i++) {
                    out.add(new Grave(buf.readDouble(), buf.readDouble(), buf.readDouble(),
                            buf.readString(64), buf.readBoolean()));
                }
                return new GraveMarkerPayload(out);
            });

    /** raccourci : plus aucune tombe (range tous les waypoints côté client). */
    public static GraveMarkerPayload empty() {
        return new GraveMarkerPayload(List.of());
    }

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
