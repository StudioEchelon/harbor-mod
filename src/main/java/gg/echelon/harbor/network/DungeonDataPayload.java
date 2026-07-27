package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * S2C : état des donjons — clears par type SUR LE SERVEUR (10) + top 5 joueurs
 * + tes clears totaux, et depuis la refonte de l'écran :
 * <ul>
 *   <li>{@code myClearsByType} — TES clears type par type : c'est ce qui permet
 *       d'afficher « jamais tenté / terminé » par donjon et la progression
 *       « n / 10 » du succès « Les dix ont cédé » ;</li>
 *   <li>{@code activeType} — type de la run en cours (-1 si aucune) → marqueur
 *       « EN COURS » dans la liste et bouton d'action grisé avec sa raison ;</li>
 *   <li>{@code canPortal} — le joueur a-t-il la permission {@code /portail} :
 *       sans elle le bouton est grisé AVANT le clic au lieu d'échouer après.</li>
 * </ul>
 *
 * <p>Les trois champs sont écrits/lus <b>en fin</b> de trame : la partie
 * historique du paquet est inchangée octet pour octet.</p>
 */
public record DungeonDataPayload(List<Integer> clearsByType, List<String> topNames,
                                 List<Integer> topClears, int myClears,
                                 List<Integer> myClearsByType, int activeType,
                                 boolean canPortal) implements CustomPayload {

    /** forme historique à 4 champs — aucun détail par type, aucune run connue. */
    public DungeonDataPayload(List<Integer> clearsByType, List<String> topNames,
                              List<Integer> topClears, int myClears) {
        this(clearsByType, topNames, topClears, myClears, List.of(), -1, false);
    }

    public static final Id<DungeonDataPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "dungeon_data"));

    public static final PacketCodec<RegistryByteBuf, DungeonDataPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeVarInt(p.clearsByType.size());
                for (int c : p.clearsByType) buf.writeVarInt(c);
                buf.writeVarInt(p.topNames.size());
                for (int i = 0; i < p.topNames.size(); i++) {
                    buf.writeString(p.topNames.get(i));
                    buf.writeVarInt(p.topClears.get(i));
                }
                buf.writeVarInt(p.myClears);
                buf.writeVarInt(p.myClearsByType.size());
                for (int c : p.myClearsByType) buf.writeVarInt(c);
                buf.writeVarInt(p.activeType);
                buf.writeBoolean(p.canPortal);
            },
            buf -> {
                int n = buf.readVarInt();
                List<Integer> clears = new ArrayList<>(n);
                for (int i = 0; i < n; i++) clears.add(buf.readVarInt());
                int m = buf.readVarInt();
                List<String> names = new ArrayList<>(m);
                List<Integer> tc = new ArrayList<>(m);
                for (int i = 0; i < m; i++) { names.add(buf.readString()); tc.add(buf.readVarInt()); }
                int mine = buf.readVarInt();
                int k = buf.readVarInt();
                List<Integer> byType = new ArrayList<>(k);
                for (int i = 0; i < k; i++) byType.add(buf.readVarInt());
                return new DungeonDataPayload(clears, names, tc, mine, byType,
                        buf.readVarInt(), buf.readBoolean());
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
