package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * S2C : ouvre la machine à sous <b>NITRO</b> (5 rouleaux) sur l'issue DÉJÀ
 * TIRÉE PAR LE SERVEUR.
 *
 * <p>Jumeau volontairement SÉPARÉ de {@code LuckySpinPayload} : le lucky block
 * classique est en cours de retouche par un autre chantier, on ne partage donc
 * ni son paquet ni son écran. Même invariant qu'au classique : le client ne
 * tire rien, il reçoit l'index de l'issue (0-39) et joue une animation qui
 * <b>atterrit dessus</b>. Fermer l'écran, mourir ou se déconnecter ne change
 * ni le résultat ni le fait qu'il s'applique — le serveur a son propre
 * minuteur (cf. {@code NitroLucky.PENDING}).</p>
 *
 * @param outcome index de l'issue dans {@code NitroLucky.NAMES} (0-39)
 * @param spinMs  durée de l'animation côté client, en millisecondes ; le
 *                serveur envoie SA valeur pour que les deux minuteurs collent
 */
public record NitroSpinPayload(byte outcome, int spinMs) implements CustomPayload {

    public static final Id<NitroSpinPayload> ID =
            new Id<>(Identifier.of(Harbor.MOD_ID, "nitro_spin"));

    public static final PacketCodec<RegistryByteBuf, NitroSpinPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeByte(p.outcome);
                buf.writeVarInt(p.spinMs);
            },
            buf -> new NitroSpinPayload(buf.readByte(), buf.readVarInt()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
