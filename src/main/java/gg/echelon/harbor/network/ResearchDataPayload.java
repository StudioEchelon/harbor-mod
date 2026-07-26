package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * S2C — état de l'ARBRE DE RECHERCHE (Phase 5) pour un joueur. Les MÉTADONNÉES
 * des nœuds (nom, coût, perk) ne voyagent PAS : le client lit la table statique
 * {@link gg.echelon.harbor.game.Research#BRANCHES} (même JVM). On n'envoie que
 * l'ÉTAT : Points de Recherche, soldes, avancement par branche et le NORTH-STAR
 * du prochain palier de prestige.
 *
 * @param open           ouvre l'écran (sinon rafraîchissement sur place)
 * @param pr             Points de Recherche disponibles
 * @param coinz          solde CoinZ (affichage/affordabilité)
 * @param unlocked       nombre de nœuds débloqués par branche (len = 5)
 * @param prestigeStars  étoiles de prestige acquises
 * @param prestigeReady  le rituel du Grand Départ est-il accessible ?
 * @param unlockedTotal  total de nœuds débloqués (progression prestige)
 * @param needNodes      nœuds requis pour le prestige (north-star)
 * @param repBest        meilleur palier de réputation
 * @param needRep        palier de réputation requis pour le prestige (north-star)
 */
public record ResearchDataPayload(boolean open, int pr, long coinz, int[] unlocked,
                                  int prestigeStars, boolean prestigeReady,
                                  int unlockedTotal, int needNodes, int repBest, int needRep)
        implements CustomPayload {

    /** nombre de branches (métiers). Doit rester aligné sur Research.BRANCH_COUNT. */
    public static final int BRANCHES = 5;

    public static final Id<ResearchDataPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "research_data"));

    public static final PacketCodec<RegistryByteBuf, ResearchDataPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeBoolean(p.open);
                buf.writeVarInt(p.pr);
                buf.writeVarLong(p.coinz);
                for (int i = 0; i < BRANCHES; i++) buf.writeVarInt(i < p.unlocked.length ? p.unlocked[i] : 0);
                buf.writeVarInt(p.prestigeStars);
                buf.writeBoolean(p.prestigeReady);
                buf.writeVarInt(p.unlockedTotal);
                buf.writeVarInt(p.needNodes);
                buf.writeVarInt(p.repBest);
                buf.writeVarInt(p.needRep);
            },
            buf -> {
                boolean open = buf.readBoolean();
                int pr = buf.readVarInt();
                long coinz = buf.readVarLong();
                int[] unlocked = new int[BRANCHES];
                for (int i = 0; i < BRANCHES; i++) unlocked[i] = buf.readVarInt();
                int stars = buf.readVarInt();
                boolean ready = buf.readBoolean();
                int total = buf.readVarInt();
                int needNodes = buf.readVarInt();
                int repBest = buf.readVarInt();
                int needRep = buf.readVarInt();
                return new ResearchDataPayload(open, pr, coinz, unlocked, stars, ready,
                        total, needNodes, repBest, needRep);
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
