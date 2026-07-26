package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.UUID;

/**
 * S2C (diffusion) : cosmétiques équipés d'un joueur, pour que TOUT LE MONDE le
 * voie (chapeau, cape, effets de radeau). Envoyé au changement, au join, et
 * l'état de chacun est poussé à un nouveau connecté. Le tableau est indexé sur
 * l'ordinal de {@code Cosmetics.Slot} ("" = slot vide).
 */
public record CosmeticEquipPayload(UUID player, String[] equipped) implements CustomPayload {

    public static final Id<CosmeticEquipPayload> ID =
            new Id<>(Identifier.of(Harbor.MOD_ID, "cosmetic_equip"));

    public static final PacketCodec<RegistryByteBuf, CosmeticEquipPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeUuid(p.player);
                buf.writeVarInt(p.equipped.length);
                for (String s : p.equipped) buf.writeString(s == null ? "" : s);
            },
            buf -> {
                UUID id = buf.readUuid();
                int m = buf.readVarInt();
                String[] eq = new String[m];
                for (int i = 0; i < m; i++) {
                    String s = buf.readString();
                    eq[i] = s.isEmpty() ? null : s;
                }
                return new CosmeticEquipPayload(id, eq);
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
