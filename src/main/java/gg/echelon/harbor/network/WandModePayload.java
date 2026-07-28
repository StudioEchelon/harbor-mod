package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * C2S : réglage de la BAGUETTE DU CHARPENTIER à la molette (⇧ + molette).
 * {@code op} : 0 = cycler le MODE, 1 = cycler la TAILLE. {@code dir} : sens du
 * cran (+1 / −1). Le serveur revérifie que la baguette est bien en main —
 * un client qui spamme ne fait que tourner son propre réglage.
 */
public record WandModePayload(byte op, byte dir) implements CustomPayload {

    public static final byte OP_MODE = 0;
    public static final byte OP_SIZE = 1;

    public static final Id<WandModePayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "wand_mode"));

    public static final PacketCodec<RegistryByteBuf, WandModePayload> CODEC = PacketCodec.of(
            (p, buf) -> { buf.writeByte(p.op); buf.writeByte(p.dir); },
            buf -> new WandModePayload(buf.readByte(), buf.readByte()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
