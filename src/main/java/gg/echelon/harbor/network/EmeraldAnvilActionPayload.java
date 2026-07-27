package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * C2S : une action de l'ENCLUME EN ÉMERAUDE. {@code a}/{@code b} sont des INDEX
 * D'INVENTAIRE (0..40, armures et main gauche comprises), {@code enchant}
 * l'identifiant de l'enchant visé quand l'action porte sur un enchant précis.
 *
 * <ul>
 *   <li>op 1 — FORGER : a = slot du livre-émeraude, b = slot de l'équipement.</li>
 *   <li>op 2 — AMÉLIORER (équipement) : a = slot de l'item, enchant = lequel monter.</li>
 *   <li>op 3 — COMBINER (livres) : a et b = slots de deux livres identiques.</li>
 *   <li>op 4 — RETIRER : a = slot de l'item, enchant = lequel extraire.</li>
 *   <li>op 5 — RÉPARER : a = slot de l'item abîmé.</li>
 * </ul>
 * Tout est revalidé serveur : slots, familles, compatibilités, coûts.
 */
public record EmeraldAnvilActionPayload(byte op, int a, int b, String enchant) implements CustomPayload {

    public static final Id<EmeraldAnvilActionPayload> ID =
            new Id<>(Identifier.of(Harbor.MOD_ID, "eanvil_action"));

    public static final PacketCodec<RegistryByteBuf, EmeraldAnvilActionPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeByte(p.op);
                buf.writeVarInt(p.a);
                buf.writeVarInt(p.b);
                buf.writeString(p.enchant);
            },
            buf -> new EmeraldAnvilActionPayload(buf.readByte(), buf.readVarInt(),
                    buf.readVarInt(), buf.readString(64)));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
