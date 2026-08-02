package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * S2C : état de la TOUR DE COMBAT — envoyé sur {@code /tour}, le client ouvre
 * l'écran {@code TowerScreen} à la réception (même contrat que
 * {@link DungeonDataPayload} → {@code DungeonsScreen}).
 * <ul>
 *   <li>{@code myBest} — plus haut étage jamais nettoyé par CE joueur ;</li>
 *   <li>{@code active} / {@code floor} / {@code gold} — run en cours (étage
 *       courant + butin en jeu), tout à zéro sinon ;</li>
 *   <li>{@code blocked} — 0 = peut entrer · 1 = run déjà en cours ·
 *       2 = en donjon · 3 = tous les emplacements occupés ;</li>
 *   <li>{@code topNames}/{@code topFloors} — top 5 des grimpeurs.</li>
 * </ul>
 */
public record TowerDataPayload(int myBest, boolean active, int floor, long gold,
                               int blocked, List<String> topNames,
                               List<Integer> topFloors) implements CustomPayload {

    public static final Id<TowerDataPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "tower_data"));

    public static final PacketCodec<RegistryByteBuf, TowerDataPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeVarInt(p.myBest);
                buf.writeBoolean(p.active);
                buf.writeVarInt(p.floor);
                buf.writeVarLong(p.gold);
                buf.writeVarInt(p.blocked);
                buf.writeVarInt(p.topNames.size());
                for (int i = 0; i < p.topNames.size(); i++) {
                    buf.writeString(p.topNames.get(i));
                    buf.writeVarInt(p.topFloors.get(i));
                }
            },
            buf -> {
                int best = buf.readVarInt();
                boolean active = buf.readBoolean();
                int floor = buf.readVarInt();
                long gold = buf.readVarLong();
                int blocked = buf.readVarInt();
                int n = buf.readVarInt();
                List<String> names = new ArrayList<>(n);
                List<Integer> floors = new ArrayList<>(n);
                for (int i = 0; i < n; i++) { names.add(buf.readString()); floors.add(buf.readVarInt()); }
                return new TowerDataPayload(best, active, floor, gold, blocked, names, floors);
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
