package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * S2C : un coup de mêlée Harbor a touché. Envoyé à l'ATTAQUANT pour piloter
 * le feel client (hitstop, shake caméra) et à tout le monde autour pour les
 * chiffres de dégâts flottants.
 *
 * @param victimId id d'entité de la cible (résolu client-side pour la position)
 * @param damage   dégâts réellement infligés (chiffre flottant)
 * @param crit     coup critique (chiffre doré + shake renforcé)
 * @param heavy    arme lourde (battleaxe) → hitstop/shake plus marqués
 * @param combo    palier de combo courant (0 = pas de combo) pour le HUD
 */
public record MeleeHitPayload(int victimId, float damage, boolean crit, boolean heavy, int combo)
        implements CustomPayload {

    public static final Id<MeleeHitPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "melee_hit"));

    public static final PacketCodec<RegistryByteBuf, MeleeHitPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeVarInt(p.victimId);
                buf.writeFloat(p.damage);
                buf.writeBoolean(p.crit);
                buf.writeBoolean(p.heavy);
                buf.writeVarInt(p.combo);
            },
            buf -> new MeleeHitPayload(buf.readVarInt(), buf.readFloat(),
                    buf.readBoolean(), buf.readBoolean(), buf.readVarInt()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
