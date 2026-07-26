package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * S2C — indicateur HUD du CARGO LOURD (Phase 3). Remplace l'ancien rappel
 * actionbar par une jauge SDF discrète (cf. HUD de soif). Envoyé UNIQUEMENT
 * quand la valeur change (voir {@link gg.echelon.harbor.game.Cargo}) : {@code count = 0}
 * masque l'indicateur.
 *
 * @param count nombre de cargos lourds portés
 * @param cap   capacité de cale (au-delà = surcharge)
 */
public record CargoHudPayload(int count, int cap) implements CustomPayload {

    public static final Id<CargoHudPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "cargo_hud"));

    public static final PacketCodec<RegistryByteBuf, CargoHudPayload> CODEC = PacketCodec.of(
            (p, buf) -> { buf.writeVarInt(p.count); buf.writeVarInt(p.cap); },
            buf -> new CargoHudPayload(buf.readVarInt(), buf.readVarInt()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
