package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * S2C — état LIVE du joueur pour le SCOREBOARD HUD custom (panneau haut-droite).
 * Poussé tick-gaté (1×/s) et UNIQUEMENT quand une valeur change
 * (voir {@link gg.echelon.harbor.game.ScoreboardHud}). 100 % dérivé de l'état
 * serveur : le client ne fait aucun calcul, il ne fait que rendre.
 *
 * @param coinz     solde CoinZ ({@link gg.echelon.harbor.game.CoinZ#balance})
 * @param pr        points de recherche ({@link gg.echelon.harbor.game.Research#pr})
 * @param branch    branche-métier la mieux avancée (index BRANCH_META), -1 = aucune
 * @param voyType   type du 1er contrat actif (ordinal {@code Voyages.Type}), -1 = aucun
 * @param voyProg   progression du contrat suivi
 * @param voyTarget objectif du contrat suivi
 * @param voyRegion région-cible du contrat suivi
 * @param repFaction meilleure faction (ordinal {@code Reputation.Faction}), -1 = aucune
 * @param repTier   palier de réputation de cette faction
 * @param online    nombre de joueurs connectés
 * @param region    région marine courante du joueur (regionId)
 */
public record ScoreboardPayload(long coinz, int pr, int branch,
                                int voyType, int voyProg, int voyTarget, int voyRegion,
                                int repFaction, int repTier,
                                int online, int region) implements CustomPayload {

    public static final Id<ScoreboardPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "scoreboard"));

    public static final PacketCodec<RegistryByteBuf, ScoreboardPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeVarLong(p.coinz);
                buf.writeVarInt(p.pr);
                buf.writeInt(p.branch);
                buf.writeInt(p.voyType);
                buf.writeVarInt(p.voyProg);
                buf.writeVarInt(p.voyTarget);
                buf.writeInt(p.voyRegion);
                buf.writeInt(p.repFaction);
                buf.writeVarInt(p.repTier);
                buf.writeVarInt(p.online);
                buf.writeInt(p.region);
            },
            buf -> new ScoreboardPayload(
                    buf.readVarLong(), buf.readVarInt(), buf.readInt(),
                    buf.readInt(), buf.readVarInt(), buf.readVarInt(), buf.readInt(),
                    buf.readInt(), buf.readVarInt(),
                    buf.readVarInt(), buf.readInt()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
