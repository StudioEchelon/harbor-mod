package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * S2C : ouvre (open=true) ou rafraîchit (open=false) l'écran de l'ENCLUME EN
 * ÉMERAUDE. Volontairement minimal : l'inventaire du joueur est déjà synchronisé
 * côté client et le registre des enchantements est dynamique (même contenu des
 * deux côtés), donc l'écran lit tout localement — le serveur reste l'autorité
 * au moment de l'action ({@link EmeraldAnvilActionPayload}).
 */
public record EmeraldAnvilDataPayload(boolean open) implements CustomPayload {

    public static final Id<EmeraldAnvilDataPayload> ID =
            new Id<>(Identifier.of(Harbor.MOD_ID, "eanvil_data"));

    public static final PacketCodec<RegistryByteBuf, EmeraldAnvilDataPayload> CODEC = PacketCodec.of(
            (p, buf) -> buf.writeBoolean(p.open),
            buf -> new EmeraldAnvilDataPayload(buf.readBoolean()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
