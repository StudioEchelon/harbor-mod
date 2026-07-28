package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * S2C : ouvre la machine à sous du lucky block sur l'issue DÉJÀ TIRÉE PAR LE
 * SERVEUR.
 *
 * <p>Le client ne tire rien : il reçoit l'index de l'issue (0-39) et joue une
 * animation qui <b>atterrit dessus</b>. Le serveur reste seule source de
 * vérité, et il applique l'effet de son côté via son propre minuteur — fermer
 * l'écran, mourir ou se déconnecter ne change ni le résultat ni le fait qu'il
 * s'applique.</p>
 *
 * @param outcome index de l'issue dans {@code LuckyDrift.NAMES} (0-39)
 * @param spinMs  durée de l'animation côté client, en millisecondes ; le
 *                serveur envoie SA valeur pour que les deux minuteurs collent
 */
public record LuckySpinPayload(byte outcome, int spinMs) implements CustomPayload {

    public static final Id<LuckySpinPayload> ID =
            new Id<>(Identifier.of(Harbor.MOD_ID, "lucky_spin"));

    public static final PacketCodec<RegistryByteBuf, LuckySpinPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeByte(p.outcome);
                buf.writeVarInt(p.spinMs);
            },
            buf -> new LuckySpinPayload(buf.readByte(), buf.readVarInt()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
