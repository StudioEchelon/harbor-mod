package gg.echelon.harbor.game;

import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;

/**
 * INSTANCES DE DONJON — allocateur d'emprises, une par joueur.
 *
 * <p><b>Le problème corrigé.</b> Jusqu'ici l'arène était une adresse FIXE :
 * {@code Portals.enter()} envoyait tout le monde sur {@code p.arena}, calculé
 * une seule fois à la création du portail, et {@code DungeonMapItem} creusait
 * systématiquement 45 blocs sous les pieds du lecteur. Deux joueurs qui
 * entraient par le même portail — ou qui lisaient leur carte au même endroit,
 * typiquement la plateforme donjons du spawn — se retrouvaient physiquement
 * dans la MÊME salle : deux salves mélangées, deux Capitaines, et surtout la
 * purge {@code r.mobs.removeIf(mort)} qui ne regarde pas QUI a tué — la salve
 * de A tombait toute seule pendant que B faisait le ménage, et le coffre du
 * Capitaine de A pouvait être écrasé par celui de B (même {@code setBlockState}).</p>
 *
 * <p><b>La solution.</b> Chaque run réserve ici une <i>emprise</i> : un centre
 * d'arène dans un monde donné, garanti à {@link #MIN_SEP} blocs au moins de
 * toute autre emprise vivante. On part du point demandé par l'appelant (sous le
 * portail, sous les pieds du joueur…) et on s'en écarte en spirale par pas de
 * {@link #SPACING} jusqu'à trouver une place libre : le premier joueur garde
 * l'emplacement « naturel », les suivants sont poussés dans la roche voisine.</p>
 *
 * <p><b>Pourquoi {@code SPACING} = 96 suffit.</b> L'arène la plus large (les
 * couloirs en croix) fait 44 blocs de diamètre ; 96 laisse plus de 25 blocs de
 * roche entre deux salles. Surtout, l'abandon de {@code Dungeons} se déclenche
 * à 60 blocs du centre : un joueur ne peut PAS marcher jusqu'à l'instance du
 * voisin, sa propre run se referme bien avant (contrôle 1×/s, soit ~7 blocs de
 * marge au sprint). L'isolement est donc géométrique, pas déclaratif.</p>
 *
 * <p>Le plafond {@link #MAX} borne à la fois le nombre de runs simultanées et
 * l'empreinte de terrain creusé : les emprises sont RENDUES à la fin de la run
 * et réutilisées telles quelles par la suivante (la coquille elliptique est
 * réécrite intégralement à chaque construction), donc le monde ne se troue pas
 * indéfiniment.</p>
 */
public final class DungeonInstances {

    /** plafond d'instances simultanées (≈ 13 000 poses de blocs chacune). */
    public static final int MAX = 8;

    /** pas de la grille de recherche, en blocs. */
    private static final int SPACING = 96;

    /** distance minimale tolérée entre deux centres d'arène vivants. */
    private static final int MIN_SEP = 96;

    private static final class Slot {
        UUID owner;
        Identifier worldId;
        BlockPos center;
    }

    private static final List<Slot> SLOTS = new ArrayList<>();

    private DungeonInstances() {}

    /** anneaux de la spirale de recherche : (0,0) puis les couronnes 1, 2, 3. */
    private static final int[][] RING = buildRing(3);

    private static int[][] buildRing(int maxR) {
        List<int[]> out = new ArrayList<>();
        out.add(new int[]{0, 0});
        for (int r = 1; r <= maxR; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) == r) out.add(new int[]{dx, dz});
                }
            }
        }
        return out.toArray(new int[0][]);
    }

    /** nombre d'emprises actuellement réservées. */
    public static int live() { return SLOTS.size(); }

    /** vrai si le plafond d'instances simultanées est atteint. */
    public static boolean full() { return SLOTS.size() >= MAX; }

    /**
     * Réserve une emprise pour {@code owner}, aussi près que possible de
     * {@code anchor}.
     *
     * @return le centre d'arène à construire, ou {@code null} si le plafond est
     *         atteint / aucune place libre (bord de monde compris).
     */
    public static BlockPos claim(ServerWorld world, BlockPos anchor, UUID owner) {
        release(owner);                       // une seule emprise par joueur
        if (full()) return null;
        Identifier wid = world.getRegistryKey().getValue();
        for (int[] off : RING) {
            BlockPos cand = new BlockPos(anchor.getX() + off[0] * SPACING, anchor.getY(),
                    anchor.getZ() + off[1] * SPACING);
            if (!world.getWorldBorder().contains(cand)) continue;
            if (!free(wid, cand)) continue;
            Slot s = new Slot();
            s.owner = owner;
            s.worldId = wid;
            s.center = cand;
            SLOTS.add(s);
            return cand;
        }
        return null;
    }

    /** rend l'emprise du joueur (fin de run, échec, déconnexion, arrêt serveur). */
    public static void release(UUID owner) {
        for (Iterator<Slot> it = SLOTS.iterator(); it.hasNext(); ) {
            if (it.next().owner.equals(owner)) it.remove();
        }
    }

    /** purge totale — arrêt du serveur uniquement. */
    public static void clear() { SLOTS.clear(); }

    private static boolean free(Identifier wid, BlockPos cand) {
        for (Slot s : SLOTS) {
            if (!s.worldId.equals(wid)) continue;
            long dx = s.center.getX() - cand.getX();
            long dz = s.center.getZ() - cand.getZ();
            long dy = s.center.getY() - cand.getY();
            // deux arènes qui se croisent en Y sont aussi un conflit : on ne
            // sépare qu'en XZ, donc une différence d'altitude n'est PAS une
            // isolation (la coquille fait 14 niveaux de haut).
            if (Math.abs(dy) < 24 && dx * dx + dz * dz < (long) MIN_SEP * MIN_SEP) return false;
        }
        return true;
    }
}
