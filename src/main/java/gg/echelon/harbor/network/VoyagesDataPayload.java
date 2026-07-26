package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * S2C : état complet du REGISTRE DES VOYAGES pour un joueur (Phase 2).
 * Sert AUSSI d'alimentation à la carte de zone (le champ {@code unlocked}
 * dit quelles zones sont accessibles ; la carte échantillonne
 * {@link gg.echelon.harbor.game.SeaRegions} côté client).
 *
 * @param screen 0 = écran registre, 1 = écran carte de zone
 * @param open   ouvre l'écran (sinon simple rafraîchissement sur place)
 */
public record VoyagesDataPayload(byte screen, boolean open, long balance, int unlocked,
                                 List<C> offers, List<C> active, int[] completed,
                                 int secondsToReroll) implements CustomPayload {

    /** un contrat sérialisé (offre OU contrat actif — {@code progress} = 0 pour une offre). */
    public record C(int id, int type, int region, String species, int diff, int target, int param,
                    long rewardCoinz, int rewardXp, int rewardKeys, int permitCost, int progress) {}

    public static final Id<VoyagesDataPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "voyages_data"));

    private static void writeC(RegistryByteBuf buf, C c) {
        buf.writeVarInt(c.id());
        buf.writeVarInt(c.type());
        buf.writeVarInt(c.region());
        buf.writeString(c.species());
        buf.writeVarInt(c.diff());
        buf.writeVarInt(c.target());
        buf.writeVarInt(c.param());
        buf.writeVarLong(c.rewardCoinz());
        buf.writeVarInt(c.rewardXp());
        buf.writeVarInt(c.rewardKeys());
        buf.writeVarInt(c.permitCost());
        buf.writeVarInt(c.progress());
    }

    private static C readC(RegistryByteBuf buf) {
        return new C(buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readString(),
                buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarLong(),
                buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt());
    }

    public static final PacketCodec<RegistryByteBuf, VoyagesDataPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeByte(p.screen);
                buf.writeBoolean(p.open);
                buf.writeVarLong(p.balance);
                buf.writeVarInt(p.unlocked);
                buf.writeVarInt(p.offers.size());
                for (C c : p.offers) writeC(buf, c);
                buf.writeVarInt(p.active.size());
                for (C c : p.active) writeC(buf, c);
                for (int i = 0; i < 5; i++) buf.writeVarInt(i < p.completed.length ? p.completed[i] : 0);
                buf.writeVarInt(p.secondsToReroll);
            },
            buf -> {
                byte screen = buf.readByte();
                boolean open = buf.readBoolean();
                long balance = buf.readVarLong();
                int unlocked = buf.readVarInt();
                int no = buf.readVarInt();
                List<C> offers = new ArrayList<>(no);
                for (int i = 0; i < no; i++) offers.add(readC(buf));
                int na = buf.readVarInt();
                List<C> active = new ArrayList<>(na);
                for (int i = 0; i < na; i++) active.add(readC(buf));
                int[] completed = new int[5];
                for (int i = 0; i < 5; i++) completed[i] = buf.readVarInt();
                int secs = buf.readVarInt();
                return new VoyagesDataPayload(screen, open, balance, unlocked, offers, active, completed, secs);
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
