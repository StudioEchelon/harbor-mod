package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * S2C : état cosmétique du joueur pour l'écran (le CATALOGUE lui-même est
 * statique côté client, cf. {@code Cosmetics.CATALOG}). On transporte donc
 * juste : ids débloqués, ids équipés par slot (tableau indexé sur Slot),
 * et le solde CoinZ pour l'entête.
 */
public record CosmeticsDataPayload(List<String> unlocked, String[] equipped, long balance)
        implements CustomPayload {

    public static final Id<CosmeticsDataPayload> ID =
            new Id<>(Identifier.of(Harbor.MOD_ID, "cosmetics_data"));

    public static final PacketCodec<RegistryByteBuf, CosmeticsDataPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeVarInt(p.unlocked.size());
                for (String s : p.unlocked) buf.writeString(s);
                buf.writeVarInt(p.equipped.length);
                for (String s : p.equipped) buf.writeString(s == null ? "" : s);
                buf.writeLong(p.balance);
            },
            buf -> {
                int n = buf.readVarInt();
                List<String> unlocked = new ArrayList<>(n);
                for (int i = 0; i < n; i++) unlocked.add(buf.readString());
                int m = buf.readVarInt();
                String[] eq = new String[m];
                for (int i = 0; i < m; i++) {
                    String s = buf.readString();
                    eq[i] = s.isEmpty() ? null : s;
                }
                return new CosmeticsDataPayload(unlocked, eq, buf.readLong());
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
