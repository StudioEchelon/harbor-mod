package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.List;

/**
 * S2C : APERÇU 3D du radeau du joueur pour l'écran /raft — positions
 * relatives (shorts) + états de blocs (raw id). Compact : ≈ 7 octets/bloc,
 * et les blocs enfouis sont cullés côté SERVEUR avant envoi : ~15-25 Ko
 * pour un radeau de 10 000 blocs. Envoyé uniquement quand l'écran est ouvert.
 *
 * <p>Les offsets sont en SHORT (±32767) et non plus en byte : un radeau de
 * plusieurs milliers de blocs peut dépasser 120 blocs de côté, l'ancien
 * encodage 1 octet débordait silencieusement.</p>
 */
public record RaftPreviewPayload(byte status, int total, List<BlockPos> rel, List<Integer> stateIds)
        implements CustomPayload {

    /** aucun radeau encore créé. */
    public static final byte NONE = 0;
    /** à quai : les blocs sont posés sur la parcelle. */
    public static final byte DOCKED = 1;
    /** en mer : voyage en cours (BlockSail) ou raft-entité. */
    public static final byte SAILING = 2;
    /** parcelle pas encore chargée — un ticket de chunk vient d'être posé. */
    public static final byte LOADING = 3;

    public static final Id<RaftPreviewPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "raft_preview"));

    public static final PacketCodec<RegistryByteBuf, RaftPreviewPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeByte(p.status);
                buf.writeVarInt(p.total);       // taille RÉELLE (avant culling)
                buf.writeVarInt(p.rel.size());
                for (int i = 0; i < p.rel.size(); i++) {
                    BlockPos r = p.rel.get(i);
                    buf.writeShort(r.getX());
                    buf.writeShort(r.getY());
                    buf.writeShort(r.getZ());
                    buf.writeVarInt(p.stateIds.get(i));
                }
            },
            buf -> {
                byte st = buf.readByte();
                int total = buf.readVarInt();
                int n = buf.readVarInt();
                List<BlockPos> rel = new ArrayList<>(n);
                List<Integer> ids = new ArrayList<>(n);
                for (int i = 0; i < n; i++) {
                    rel.add(new BlockPos(buf.readShort(), buf.readShort(), buf.readShort()));
                    ids.add(buf.readVarInt());
                }
                return new RaftPreviewPayload(st, total, rel, ids);
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
