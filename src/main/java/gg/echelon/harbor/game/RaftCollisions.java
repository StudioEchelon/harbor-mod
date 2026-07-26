package gg.echelon.harbor.game;

import gg.echelon.harbor.entity.RaftEntity;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.List;

/**
 * COLLISION PAR BLOC des rafts en mer : chaque bloc de la structure est un cube
 * solide 1×1×1 qui BOUGE avec l'entité. Branché dans le moteur de collision de
 * Minecraft via {@code EntityRaftCollisionMixin} (Entity#adjustMovementForCollisions)
 * → client ET serveur, toutes les entités : on marche sur le pont, on se cogne
 * aux murs, on saute contre le flanc — exactement comme des vrais blocs.
 *
 * Le clipping est un AABB sweep manuel par axe (ordre vanilla Y→X→Z) : zéro
 * dépendance d'API, coût borné (cellules pré-filtrées par la box de mouvement).
 */
public final class RaftCollisions {

    private RaftCollisions() {}

    /** re-clippe le mouvement déjà ajusté par les blocs monde contre les rafts proches. */
    public static Vec3d adjust(Entity e, Vec3d adj) {
        if (adj.lengthSquared() == 0 || e instanceof RaftEntity || e.noClip || e.getWorld() == null) return adj;
        var rafts = e.getWorld().getEntitiesByClass(RaftEntity.class,
                e.getBoundingBox().expand(34), r -> r.isAlive() && !r.collisionCells().isEmpty());
        if (rafts.isEmpty()) return adj;

        // collecte des cubes candidats (dans le couloir de mouvement, marge 1)
        Box path = e.getBoundingBox().stretch(adj).expand(1.0);
        List<Box> cubes = new ArrayList<>();
        for (RaftEntity r : rafts) {
            double rx = r.getX(), ry = r.getY(), rz = r.getZ();
            for (BlockPos c : r.collisionCells()) {
                double x0 = rx + c.getX() - 0.5, y0 = ry + c.getY(), z0 = rz + c.getZ() - 0.5;
                if (x0 + 1 < path.minX || x0 > path.maxX
                        || y0 + 1 < path.minY || y0 > path.maxY
                        || z0 + 1 < path.minZ || z0 > path.maxZ) continue;
                cubes.add(new Box(x0, y0, z0, x0 + 1, y0 + 1, z0 + 1));
            }
        }
        if (cubes.isEmpty()) return adj;

        // sweep par axe, ordre vanilla : Y d'abord (poser/cogner), puis X, puis Z
        Box box = e.getBoundingBox();
        double dy = clip(box, cubes, 1, adj.y);
        box = box.offset(0, dy, 0);
        double dx = clip(box, cubes, 0, adj.x);
        box = box.offset(dx, 0, 0);
        double dz = clip(box, cubes, 2, adj.z);
        return new Vec3d(dx, dy, dz);
    }

    /** distance max parcourable sur l'axe (0=X,1=Y,2=Z) avant de toucher un cube. */
    private static double clip(Box b, List<Box> cubes, int axis, double d) {
        if (d == 0) return 0;
        final double EPS = 1.0e-7;
        for (Box c : cubes) {
            // les deux autres axes doivent se chevaucher pour qu'il y ait contact
            boolean overlap = switch (axis) {
                case 0 -> b.minY < c.maxY - EPS && b.maxY > c.minY + EPS
                        && b.minZ < c.maxZ - EPS && b.maxZ > c.minZ + EPS;
                case 1 -> b.minX < c.maxX - EPS && b.maxX > c.minX + EPS
                        && b.minZ < c.maxZ - EPS && b.maxZ > c.minZ + EPS;
                default -> b.minX < c.maxX - EPS && b.maxX > c.minX + EPS
                        && b.minY < c.maxY - EPS && b.maxY > c.minY + EPS;
            };
            if (!overlap) continue;
            double bMin = switch (axis) { case 0 -> b.minX; case 1 -> b.minY; default -> b.minZ; };
            double bMax = switch (axis) { case 0 -> b.maxX; case 1 -> b.maxY; default -> b.maxZ; };
            double cMin = switch (axis) { case 0 -> c.minX; case 1 -> c.minY; default -> c.minZ; };
            double cMax = switch (axis) { case 0 -> c.maxX; case 1 -> c.maxY; default -> c.maxZ; };
            if (d > 0 && cMin >= bMax - EPS) {
                d = Math.min(d, cMin - bMax);          // on avance vers sa face min
            } else if (d < 0 && cMax <= bMin + EPS) {
                d = Math.max(d, cMax - bMin);          // on recule vers sa face max
            }
        }
        return Math.abs(d) < EPS ? 0 : d;
    }
}
