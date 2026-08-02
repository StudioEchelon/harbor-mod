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
 * <p>Le même paquet sert aux <b>lucky blocks de métier</b> : {@code job} vaut
 * -1 pour le lucky block doré classique (table {@code LuckyDrift}), 0 à 4 pour
 * le métier correspondant ({@code Jobs.Job.ordinal()}, table {@code JobLucky}).
 * Un seul écran, un seul minutage, deux jeux de tables — on ne duplique pas le
 * moteur d'animation.</p>
 *
 * @param outcome index de l'issue dans la table concernée
 * @param spinMs  durée de l'animation côté client, en millisecondes ; le
 *                serveur envoie SA valeur pour que les deux minuteurs collent
 * @param job     -1 = lucky block classique · 0-4 = métier ({@code Jobs.Job})
 */
public record LuckySpinPayload(byte outcome, int spinMs, byte job) implements CustomPayload {

    public static final Id<LuckySpinPayload> ID =
            new Id<>(Identifier.of(Harbor.MOD_ID, "lucky_spin"));

    public static final PacketCodec<RegistryByteBuf, LuckySpinPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeByte(p.outcome);
                buf.writeVarInt(p.spinMs);
                buf.writeByte(p.job);
            },
            buf -> new LuckySpinPayload(buf.readByte(), buf.readVarInt(), buf.readByte()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
