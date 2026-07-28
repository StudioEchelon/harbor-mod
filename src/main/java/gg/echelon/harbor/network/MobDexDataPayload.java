package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * S2C — état du BESTIAIRE DES CRÉATURES (le « Pokédex » des mobs).
 *
 * <p>Les métadonnées de fiches (nom, habitat, PV, butin, catégorie) vivent dans
 * {@link gg.echelon.harbor.game.MobBestiary}, classe du sourceset commun donc
 * lisible telle quelle côté client : on ne transporte que les COMPTEURS,
 * indexés dans l'ordre du catalogue.
 *
 * @param open   ouvre l'écran (sinon simple rafraîchissement)
 * @param kills  éliminations par espèce
 * @param seen   observations par espèce
 */
public record MobDexDataPayload(boolean open, int[] kills, int[] seen) implements CustomPayload {

    public static final Id<MobDexDataPayload> ID =
            new Id<>(Identifier.of(Harbor.MOD_ID, "mobdex_data"));

    public static final PacketCodec<RegistryByteBuf, MobDexDataPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeBoolean(p.open);
                buf.writeVarInt(p.kills.length);
                for (int v : p.kills) buf.writeVarInt(v);
                buf.writeVarInt(p.seen.length);
                for (int v : p.seen) buf.writeVarInt(v);
            },
            buf -> {
                boolean open = buf.readBoolean();
                int n = buf.readVarInt();
                int[] kills = new int[n];
                for (int i = 0; i < n; i++) kills[i] = buf.readVarInt();
                int m = buf.readVarInt();
                int[] seen = new int[m];
                for (int i = 0; i < m; i++) seen[i] = buf.readVarInt();
                return new MobDexDataPayload(open, kills, seen);
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
