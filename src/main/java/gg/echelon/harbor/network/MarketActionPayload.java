package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * C2S : action marché.
 * <ul>
 *   <li>0 acheter boutique(a = index catalogue)</li>
 *   <li>1 vendre main</li>
 *   <li>2 acheter / retirer annonce(a = id)</li>
 *   <li>3 publier l'objet en main (a = prix)</li>
 *   <li>4 réclamer les crédits</li>
 *   <li>5 publier depuis l'inventaire (a = slot, b = prix) — HDV</li>
 * </ul>
 * {@code b} est un SECOND argument ajouté pour l'écran HDV ; toutes les
 * anciennes opérations l'ignorent (envoyer 0).
 */
public record MarketActionPayload(byte op, int a, int b) implements CustomPayload {

    /** compat : anciennes opérations à un seul argument. */
    public MarketActionPayload(byte op, int a) { this(op, a, 0); }

    public static final Id<MarketActionPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "market_action"));

    public static final PacketCodec<RegistryByteBuf, MarketActionPayload> CODEC = PacketCodec.of(
            (p, buf) -> { buf.writeByte(p.op); buf.writeVarInt(p.a); buf.writeVarInt(p.b); },
            buf -> new MarketActionPayload(buf.readByte(), buf.readVarInt(), buf.readVarInt()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
