package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * S2C : état des ACCESSOIRES d'un joueur.
 *
 * <p>{@code equipped} = 5 entrées (ordre de {@code Accessories.Slot}), chaîne
 * vide si l'emplacement est libre. {@code bagSlots}/{@code bagIds} = les
 * accessoires présents dans l'inventaire vanilla (indice de slot + id d'effet),
 * de quoi peupler la réserve de l'écran sans envoyer d'{@code ItemStack} : un
 * accessoire n'a ni durabilité ni NBT, son id suffit.</p>
 *
 * <p>{@code open} : true = ouvre l'écran, false = simple refresh (aussi poussé à
 * la CONNEXION — le client a besoin de savoir s'il porte les lunettes de
 * plongée pour dissiper le fog sous-marin en local).</p>
 */
public record AccessoriesDataPayload(String[] equipped, int[] bagSlots, String[] bagIds, boolean open)
        implements CustomPayload {

    public static final Id<AccessoriesDataPayload> ID =
            new Id<>(Identifier.of(Harbor.MOD_ID, "accessories_data"));

    public static final PacketCodec<RegistryByteBuf, AccessoriesDataPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeVarInt(p.equipped.length);
                for (String s : p.equipped) buf.writeString(s == null ? "" : s);
                buf.writeVarInt(p.bagSlots.length);
                for (int i = 0; i < p.bagSlots.length; i++) {
                    buf.writeVarInt(p.bagSlots[i]);
                    buf.writeString(p.bagIds[i] == null ? "" : p.bagIds[i]);
                }
                buf.writeBoolean(p.open);
            },
            buf -> {
                int n = buf.readVarInt();
                String[] eq = new String[n];
                for (int i = 0; i < n; i++) eq[i] = buf.readString();
                int m = buf.readVarInt();
                int[] slots = new int[m];
                String[] ids = new String[m];
                for (int i = 0; i < m; i++) {
                    slots[i] = buf.readVarInt();
                    ids[i] = buf.readString();
                }
                return new AccessoriesDataPayload(eq, slots, ids, buf.readBoolean());
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
