package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * S2C — état du BESTIAIRE (Phase 5). Les métadonnées d'espèces (nom, région,
 * rareté) sont lues côté client dans {@link gg.echelon.harbor.game.Species}
 * (même JVM) : on n'envoie que l'ÉTAT de collection.
 *
 * @param open         ouvre l'écran (sinon rafraîchissement)
 * @param counts       nombre de captures par espèce (indexé par ordinal Species)
 * @param claimedMask  bitmask des régions dont la récompense de complétion est réclamée
 */
public record BestiaryDataPayload(boolean open, int[] counts, int claimedMask) implements CustomPayload {

    public static final Id<BestiaryDataPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "bestiary_data"));

    public static final PacketCodec<RegistryByteBuf, BestiaryDataPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeBoolean(p.open);
                buf.writeVarInt(p.counts.length);
                for (int c : p.counts) buf.writeVarInt(c);
                buf.writeVarInt(p.claimedMask);
            },
            buf -> {
                boolean open = buf.readBoolean();
                int n = buf.readVarInt();
                int[] counts = new int[n];
                for (int i = 0; i < n; i++) counts[i] = buf.readVarInt();
                int claimed = buf.readVarInt();
                return new BestiaryDataPayload(open, counts, claimed);
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
