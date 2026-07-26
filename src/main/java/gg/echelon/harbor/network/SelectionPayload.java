package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;

/**
 * S2C — SÉLECTION de l'outil de build (WorldEdit staff). Le serveur pousse au
 * joueur ses deux points de sélection à chaque changement (clic gauche = pos1,
 * clic droit = pos2). Le client stocke ça et dessine la boîte 3D (CUI) tant que
 * l'outil est en main : voir {@code client.fx.BuildCuiFx}.
 *
 * <p>Chaque point est facultatif : un drapeau booléen précède la position
 * (l'ancienne valeur sentinelle était fragile). Une sélection sans aucun point
 * range simplement le CUI côté client.</p>
 */
public record SelectionPayload(boolean has1, BlockPos pos1, boolean has2, BlockPos pos2)
        implements CustomPayload {

    public static final Id<SelectionPayload> ID =
            new Id<>(Identifier.of(Harbor.MOD_ID, "build_selection"));

    public static final PacketCodec<RegistryByteBuf, SelectionPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeBoolean(p.has1);
                buf.writeBlockPos(p.pos1 == null ? BlockPos.ORIGIN : p.pos1);
                buf.writeBoolean(p.has2);
                buf.writeBlockPos(p.pos2 == null ? BlockPos.ORIGIN : p.pos2);
            },
            buf -> new SelectionPayload(
                    buf.readBoolean(), buf.readBlockPos(),
                    buf.readBoolean(), buf.readBlockPos()));

    /** raccourci : plus aucune sélection (range le CUI côté client). */
    public static SelectionPayload none() {
        return new SelectionPayload(false, BlockPos.ORIGIN, false, BlockPos.ORIGIN);
    }

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
