package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * C2S — action sur la TOUR DE COMBAT (bouton de {@code TowerScreen}).
 * <ul>
 *   <li>0 = entrer dans la Tour (démarre une run à l'étage 1) ;</li>
 *   <li>1 = encaisser et sortir (équivalent {@code /tour stop}).</li>
 * </ul>
 * Toutes les gardes (déjà en run, en donjon, emplacements pleins) restent
 * CÔTÉ SERVEUR dans {@code CombatTower} — le paquet n'est qu'une intention.
 */
public record TowerActionPayload(byte op) implements CustomPayload {

    public static final Id<TowerActionPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "tower_action"));

    public static final PacketCodec<RegistryByteBuf, TowerActionPayload> CODEC = PacketCodec.of(
            (p, buf) -> buf.writeByte(p.op),
            buf -> new TowerActionPayload(buf.readByte()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
