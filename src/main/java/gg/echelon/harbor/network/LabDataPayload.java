package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * S2C : état du LABORATOIRE DE RECHERCHE. Niveaux des 5 pistes, recherche en
 * cours ({@code activeTrack} = -1 si aucune, sinon la piste + le temps restant
 * en ms — DURÉE, figée en instant côté client à la réception), solde de la
 * monnaie de jeu (coûts de recherche) et solde CoinZ premium (« Terminer
 * maintenant »). {@code open} : true = ouvre l'écran, false = simple refresh
 * (l'écran ne se met à jour que s'il est déjà ouvert).
 *
 * <p>ARMEMENT (upgrades harpon, façon Kingdom Rush) : {@code arm} = rangs des
 * 4 pistes (0..3), {@code specHand}/{@code specGun} = spécialisation choisie
 * (0 = aucune, 1 = branche A, 2 = branche B). Aussi poussé à la CONNEXION
 * (open=false) : le client cache la portée de grappin effective pour le
 * sélecteur WaypointFx (cf. LabClientState).
 */
public record LabDataPayload(int[] levels, int activeTrack, long remainingMs,
                             long balance, long premiumBalance, boolean open,
                             int[] arm, int specHand, int specGun, int tokens)
        implements CustomPayload {

    public static final Id<LabDataPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "lab_data"));

    public static final PacketCodec<RegistryByteBuf, LabDataPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeVarInt(p.levels.length);
                for (int v : p.levels) buf.writeVarInt(v);
                buf.writeVarInt(p.activeTrack);
                buf.writeVarLong(p.remainingMs);
                buf.writeVarLong(p.balance);
                buf.writeVarLong(p.premiumBalance);
                buf.writeBoolean(p.open);
                buf.writeVarInt(p.arm.length);
                for (int v : p.arm) buf.writeVarInt(v);
                buf.writeVarInt(p.specHand);
                buf.writeVarInt(p.specGun);
                // JETONS DE LABORATOIRE — champ ajouté EN FIN (compat préservée)
                buf.writeVarInt(p.tokens);
            },
            buf -> {
                int n = buf.readVarInt();
                int[] lv = new int[n];
                for (int i = 0; i < n; i++) lv[i] = buf.readVarInt();
                int track = buf.readVarInt();
                long remaining = buf.readVarLong();
                long balance = buf.readVarLong();
                long premium = buf.readVarLong();
                boolean open = buf.readBoolean();
                int an = buf.readVarInt();
                int[] arm = new int[an];
                for (int i = 0; i < an; i++) arm[i] = buf.readVarInt();
                int specHand = buf.readVarInt();
                int specGun = buf.readVarInt();
                int tokens = buf.readVarInt();
                return new LabDataPayload(lv, track, remaining, balance, premium, open,
                        arm, specHand, specGun, tokens);
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
