package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.item.ItemStack;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * S2C : ouvre la « caisse de ravitaillement » (/kit, /kits). Pour chaque kit :
 * son id, sa description, son cooldown total et le temps restant AVANT dispo
 * (calculé serveur, par joueur), plus un aperçu de son contenu (mini-slots).
 */
public record KitsDataPayload(List<Entry> kits, boolean canManage) implements CustomPayload {

    /** un kit prêt à l'affichage. readyMs = 0 → réclamable maintenant. */
    public record Entry(String name, String desc, long cooldownSec, long readyMs, List<ItemStack> items) {}

    public static final Id<KitsDataPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "kits_data"));

    public static final PacketCodec<RegistryByteBuf, KitsDataPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeVarInt(p.kits.size());
                for (Entry e : p.kits) {
                    buf.writeString(e.name());
                    buf.writeString(e.desc());
                    buf.writeVarLong(e.cooldownSec());
                    buf.writeVarLong(e.readyMs());
                    buf.writeVarInt(e.items().size());
                    for (ItemStack s : e.items()) ItemStack.PACKET_CODEC.encode(buf, s);
                }
                buf.writeBoolean(p.canManage);
            },
            buf -> {
                int n = buf.readVarInt();
                List<Entry> list = new ArrayList<>(n);
                for (int i = 0; i < n; i++) {
                    String name = buf.readString();
                    String desc = buf.readString();
                    long cd = buf.readVarLong();
                    long ready = buf.readVarLong();
                    int m = buf.readVarInt();
                    List<ItemStack> items = new ArrayList<>(m);
                    for (int j = 0; j < m; j++) items.add(ItemStack.PACKET_CODEC.decode(buf));
                    list.add(new Entry(name, desc, cd, ready, items));
                }
                boolean canManage = buf.readBoolean();
                return new KitsDataPayload(list, canManage);
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
