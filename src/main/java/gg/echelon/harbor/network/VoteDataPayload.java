package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * S2C : ouvre (ou rafraîchit) l'écran /vote.
 *
 * <p>Tout est calculé SERVEUR : la liste des sites vient de
 * {@code config/harbor-votes.json}, et {@code readyMs} est le temps restant
 * avant que CE joueur puisse revoter sur CE site. Le client ne fait
 * qu'afficher — il ne décide de rien.</p>
 */
public record VoteDataPayload(int votes, int streak, int best,
                              int partyVotes, int partyTarget,
                              boolean open,
                              int goalsDone, int goalsTotal,
                              int goalFrom, int goalAt, String goalReward,
                              boolean canCheck,
                              List<Site> sites) implements CustomPayload {

    /** {@code canCheck} : au moins un site est réellement vérifiable à la demande
     *  (URL ET token renseignés côté serveur). Faux ⇒ le bouton « J'ai voté »
     *  reste affiché mais grisé : le joueur voit que le canal existe et qu'il
     *  n'est pas armé, plutôt que de cliquer dans le vide. C'est le SERVEUR qui
     *  tranche — le client n'a aucun moyen de le savoir, et n'a pas à le savoir. */

    /** Paliers de votes CUMULÉS : {@code goalsDone}/{@code goalsTotal} déjà
     *  débloqués, prochain palier à {@code goalAt} votes (0 = tout est pris),
     *  {@code goalFrom} = palier précédent (borne basse de la jauge),
     *  {@code goalReward} = libellé de la récompense du prochain palier. */

    /** {@code open} = false : simple rafraîchissement, n'ouvre pas l'écran de
     *  force (un vote validé pendant qu'on joue ne doit pas interrompre la partie). */

    /** une ligne de l'écran. {@code readyMs} = 0 → « disponible ».
     *  {@code url} est l'URL que le bouton de la ligne doit ouvrir : le SERVEUR y
     *  met la page /vote du site quand {@code portalUrl} est configurée, l'URL du
     *  listing sinon. Le client ne choisit rien, il ouvre ce qu'on lui donne. */
    public record Site(String name, String url, String reward, long readyMs) {}

    public static final Id<VoteDataPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "vote_data"));

    public static final PacketCodec<RegistryByteBuf, VoteDataPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeVarInt(p.votes);
                buf.writeVarInt(p.streak);
                buf.writeVarInt(p.best);
                buf.writeVarInt(p.partyVotes);
                buf.writeVarInt(p.partyTarget);
                buf.writeBoolean(p.open);
                buf.writeVarInt(p.goalsDone);
                buf.writeVarInt(p.goalsTotal);
                buf.writeVarInt(p.goalFrom);
                buf.writeVarInt(p.goalAt);
                buf.writeString(p.goalReward);
                buf.writeBoolean(p.canCheck);
                buf.writeVarInt(p.sites.size());
                for (Site s : p.sites) {
                    buf.writeString(s.name());
                    buf.writeString(s.url());
                    buf.writeString(s.reward());
                    buf.writeVarLong(s.readyMs());
                }
            },
            buf -> {
                int votes = buf.readVarInt();
                int streak = buf.readVarInt();
                int best = buf.readVarInt();
                int pv = buf.readVarInt();
                int pt = buf.readVarInt();
                boolean open = buf.readBoolean();
                int gd = buf.readVarInt();
                int gt = buf.readVarInt();
                int gf = buf.readVarInt();
                int ga = buf.readVarInt();
                String gr = buf.readString();
                boolean canCheck = buf.readBoolean();
                int n = buf.readVarInt();
                List<Site> list = new ArrayList<>(n);
                for (int i = 0; i < n; i++) {
                    String name = buf.readString();
                    String url = buf.readString();
                    String reward = buf.readString();
                    long ready = buf.readVarLong();
                    list.add(new Site(name, url, reward, ready));
                }
                return new VoteDataPayload(votes, streak, best, pv, pt, open,
                        gd, gt, gf, ga, gr, canCheck, list);
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
