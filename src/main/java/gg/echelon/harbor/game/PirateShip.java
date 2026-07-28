package gg.echelon.harbor.game;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.util.SafeIO;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerWorldEvents;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.state.property.Properties;
import net.minecraft.util.Identifier;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * LE NAVIRE PIRATE — construction en blocs, mémoire d'annulation et
 * disparition, au service du {@link PirateRaid raid pirate}.
 *
 * <h2>Garantie de propreté (la contrainte n°1)</h2>
 * Le navire est un décor <b>éphémère</b> : il ne doit jamais rester dans le
 * monde. Trois filets superposés :
 * <ol>
 *   <li><b>On ne pose que sur du vide.</b> {@link Site#place} refuse toute
 *       position qui n'est pas exactement de l'eau source (sous la ligne de
 *       flottaison) ou de l'air (au-dessus). Un navire ne peut donc
 *       <i>physiquement pas</i> écraser une construction du joueur — et
 *       l'état d'origine d'une position posée se résume à un bit déductible de
 *       son Y. C'est pourquoi la mémoire d'annulation tient en une liste de
 *       positions + la cote de la mer, sans NBT.</li>
 *   <li><b>Journal sur disque</b> ({@code harbor_pirate_ships.json}), écrit dès
 *       que la coque est posée et effacé seulement quand tout est restauré. Au
 *       chargement d'un monde ({@link ServerWorldEvents#LOAD}, et pas au
 *       démarrage du serveur : les mondes-radeau sont des dimensions Fantasy
 *       créées à la volée), un navire orphelin — laissé par un crash — est
 *       démonté avant que quiconque le voie.</li>
 *   <li><b>{@code SERVER_STOPPING}</b> : tous les navires encore debout sont
 *       restaurés immédiatement, mondes encore chargés, journal remis à zéro.</li>
 * </ol>
 *
 * <h2>Silhouette</h2>
 * 21 blocs de long × 7 de large, coque en chêne noir sur 5 niveaux (1 sous la
 * flottaison, 3 de franc-bord), pont en sapin, château arrière surélevé,
 * grand mât de 11 avec vergue et voile de 7×5 marquée d'une tête de mort,
 * mât de misaine, beaupré, haubans de chaînes, lanternes d'âme, pavillon noir
 * en tête de mât et <b>2 canons</b> pointant par leurs sabords du bord tourné
 * vers le radeau. ≈ 550 blocs, plafond dur {@value #MAX_BLOCKS}.
 */
public final class PirateShip {

    private PirateShip() {}

    /** plafond dur de blocs posés — un navire qui le dépasserait est tronqué. */
    public static final int MAX_BLOCKS = 900;

    /** demi-longueur : u ∈ [-10, +10] → 21 blocs de la poupe à l'étrave. */
    private static final int HALF_LEN = 10;
    /** ticks entre deux niveaux effacés pendant le naufrage. */
    private static final int SINK_STEP = 6;

    // ══════════════════════════════════════════════════════════════════
    //  le navire
    // ══════════════════════════════════════════════════════════════════
    public static final class Ship {
        final Identifier worldId;
        ServerWorld world;                 // null pour un navire relu du journal
        /** Y du bloc d'eau le plus haut : tout ce qui est ≤ était de l'eau, le reste de l'air. */
        final int sea;
        /** mémoire d'annulation : chaque position touchée, dans l'ordre de pose. */
        final List<BlockPos> placed = new ArrayList<>();

        // ── repères de jeu (non persistés : inutiles à la restauration) ──
        /** cases du pont où poser un assaillant. */
        final List<BlockPos> deckSpawns = new ArrayList<>();
        /** postes de tir des canonniers, à côté des sabords. */
        final List<BlockPos> gunPosts = new ArrayList<>();
        /** dunette : là où le capitaine paraît. */
        BlockPos captainPost;
        /** centre du pont — cible des particules d'ambiance. */
        BlockPos deckCenter;
        int minY, maxY;
        /** niveau en cours d'effacement pendant le naufrage (maxY → minY). */
        int peelY = Integer.MIN_VALUE;
        int sinkTimer;

        Ship(Identifier worldId, int sea) {
            this.worldId = worldId;
            this.sea = sea;
        }

        public int blockCount() { return placed.size(); }
        public BlockPos deckCenter() { return deckCenter; }
        public List<BlockPos> deckSpawns() { return deckSpawns; }
        public List<BlockPos> gunPosts() { return gunPosts; }
        public BlockPos captainPost() { return captainPost; }
    }

    /** navires actuellement posés dans le monde (au plus un par raid). */
    private static final List<Ship> LIVE = new ArrayList<>();
    /** navires connus du journal mais dont le monde n'est pas (encore) chargé. */
    private static final List<Ship> ORPHANS = new ArrayList<>();
    private static MinecraftServer server;

    // ══════════════════════════════════════════════════════════════════
    //  cycle de vie
    // ══════════════════════════════════════════════════════════════════
    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> {
            server = s;
            loadJournal();
            // les dimensions permanentes (océan gabarit, Haute Mer) sont déjà
            // ouvertes à ce stade : leur LOAD est passé avant qu'on ait lu le
            // journal, donc on les balaie ici.
            for (ServerWorld w : s.getWorlds()) sweep(w);
        });

        // un monde s'ouvre : si le journal y garde un navire orphelin (crash), on
        // le démonte tout de suite. Les mondes-radeau, dimensions Fantasy créées
        // à la volée, n'existent QUE par ce chemin.
        ServerWorldEvents.LOAD.register((srv, world) -> sweep(world));

        // arrêt propre : rien ne survit à un /stop.
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> {
            for (Ship ship : List.copyOf(LIVE)) restoreAll(ship);
            LIVE.clear();
            saveJournal();
        });
    }

    /** démonte les navires orphelins que le journal garde pour ce monde. */
    private static void sweep(ServerWorld world) {
        if (ORPHANS.isEmpty()) return;
        Identifier id = world.getRegistryKey().getValue();
        boolean any = false;
        for (int i = ORPHANS.size() - 1; i >= 0; i--) {
            Ship s = ORPHANS.get(i);
            if (!s.worldId.equals(id)) continue;
            s.world = world;
            restoreAll(s);
            ORPHANS.remove(i);
            any = true;
        }
        if (any) {
            Harbor.LOGGER.info("[raid] navire pirate orphelin démonté dans {}", id);
            saveJournal();
        }
    }

    // ══════════════════════════════════════════════════════════════════
    //  construction
    // ══════════════════════════════════════════════════════════════════

    /**
     * Fait paraître un navire sur l'eau libre, à 25-35 blocs de {@code px,pz},
     * le bord tribord tourné vers ce point (les canons regardent le radeau).
     *
     * @return le navire posé, ou {@code null} si aucun emplacement dégagé n'a
     *         été trouvé en 12 essais (île, autre radeau, bordure de monde…)
     */
    public static Ship raise(ServerWorld w, double px, double pz) {
        for (int tries = 0; tries < 12; tries++) {
            double ang = w.random.nextDouble() * Math.PI * 2;
            double dist = 25 + w.random.nextDouble() * 10;
            int cx = (int) Math.round(px + Math.cos(ang) * dist);
            int cz = (int) Math.round(pz + Math.sin(ang) * dist);

            // bord tourné vers le joueur, arrondi au cardinal le plus proche
            double dx = px - cx, dz = pz - cz;
            Direction side = Math.abs(dx) >= Math.abs(dz)
                    ? (dx >= 0 ? Direction.EAST : Direction.WEST)
                    : (dz >= 0 ? Direction.SOUTH : Direction.NORTH);
            Direction fwd = side.rotateYCounterclockwise();

            Site site = Site.probe(w, cx, cz, fwd, side);
            if (site == null) continue;
            site.build();
            LIVE.add(site.ship);
            saveJournal();
            return site.ship;
        }
        return null;
    }

    /** demi-largeur de la coque à l'abscisse {@code u} (l'étrave s'affine). */
    private static int halfWidth(int u) {
        int a = Math.abs(u);
        if (a <= 6) return 3;
        if (a <= 8) return 2;
        return 1;
    }

    private static boolean inside(int u, int v) {
        return Math.abs(u) <= HALF_LEN && Math.abs(v) <= halfWidth(u);
    }

    /** cellule de coque : dans l'emprise, mais au contact du vide. */
    private static boolean rim(int u, int v) {
        return inside(u, v) && (!inside(u + 1, v) || !inside(u - 1, v)
                || !inside(u, v + 1) || !inside(u, v - 1));
    }

    /**
     * Un emplacement candidat : repère local (u le long de la quille, v en
     * travers — positif vers le joueur) et poseur de blocs à mémoire.
     */
    private static final class Site {
        final ServerWorld w;
        final int cx, cz;
        final Direction fwd, side;
        final Ship ship;
        /** positions déjà mémorisées : une seconde écriture ne re-mémorise pas. */
        final Set<Long> seen = new HashSet<>();
        boolean full;

        Site(ServerWorld w, int cx, int cz, Direction fwd, Direction side, int sea) {
            this.w = w; this.cx = cx; this.cz = cz;
            this.fwd = fwd; this.side = side;
            this.ship = new Ship(w.getRegistryKey().getValue(), sea);
            this.ship.world = w;
            this.ship.minY = sea - 1;
            this.ship.maxY = sea + 15;
        }

        BlockPos at(int u, int v, int y) {
            return new BlockPos(cx + fwd.getOffsetX() * u + side.getOffsetX() * v, y,
                    cz + fwd.getOffsetZ() * u + side.getOffsetZ() * v);
        }

        /**
         * Pose un bloc — et ne le pose QUE si l'emplacement est exactement ce
         * qu'on croit (eau source sous la flottaison, air au-dessus). C'est ce
         * refus qui rend la restauration exacte sans stocker le moindre NBT, et
         * qui garantit qu'aucune construction de joueur n'est écrasée.
         */
        void place(BlockPos p, BlockState st) {
            if (full) return;
            long key = p.asLong();
            if (!seen.contains(key)) {
                if (ship.placed.size() >= MAX_BLOCKS) { full = true; return; }
                BlockState cur = w.getBlockState(p);
                boolean ok = p.getY() <= ship.sea ? cur.isOf(Blocks.WATER) : cur.isAir();
                if (!ok) return;
                seen.add(key);
                ship.placed.add(p.toImmutable());
            }
            w.setBlockState(p, st, 2 | 16);      // ni voisins prévenus, ni eau qui coule
        }

        void place(int u, int v, int y, BlockState st) { place(at(u, v, y), st); }

        /** l'eau est-elle libre et dégagée sur toute l'emprise de la coque ? */
        static Site probe(ServerWorld w, int cx, int cz, Direction fwd, Direction side) {
            if (!w.isChunkLoaded(cx >> 4, cz >> 4)) return null;
            int top = w.getTopY(net.minecraft.world.Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, cx, cz);
            int sea = top - 1;
            if (!w.getFluidState(new BlockPos(cx, sea, cz)).isIn(FluidTags.WATER)) return null;

            Site s = new Site(w, cx, cz, fwd, side, sea);
            var border = w.getWorldBorder();
            for (int u = -HALF_LEN; u <= HALF_LEN + 3; u++) {
                for (int v = -4; v <= 4; v++) {
                    if (Math.abs(u) <= HALF_LEN && !inside(u, v)) continue;
                    BlockPos surface = s.at(u, v, sea);
                    if (!border.contains(surface)) return null;
                    if (!w.isChunkLoaded(surface.getX() >> 4, surface.getZ() >> 4)) return null;
                    if (Math.abs(u) > HALF_LEN) continue;              // beaupré : au-dessus de l'eau
                    if (!w.getBlockState(surface).isOf(Blocks.WATER)) return null;
                    if (!w.getBlockState(surface.up()).isAir()) return null;
                }
            }
            return s;
        }

        // ── le chantier ───────────────────────────────────────────────
        void build() {
            final int sea = ship.sea;
            final BlockState hull = Blocks.DARK_OAK_PLANKS.getDefaultState();
            final BlockState wale = Blocks.SPRUCE_PLANKS.getDefaultState();
            final BlockState deck = Blocks.SPRUCE_PLANKS.getDefaultState();
            final BlockState mast = Blocks.SPRUCE_LOG.getDefaultState();
            final BlockState spar = Blocks.SPRUCE_LOG.getDefaultState()
                    .with(Properties.AXIS, side.getAxis());
            final BlockState beak = Blocks.SPRUCE_LOG.getDefaultState()
                    .with(Properties.AXIS, fwd.getAxis());
            final BlockState canvas = Blocks.WHITE_WOOL.getDefaultState();
            final BlockState mark = Blocks.BLACK_WOOL.getDefaultState();

            // 1) coque : 5 niveaux, avec une préceinte claire au niveau du pont
            for (int u = -HALF_LEN; u <= HALF_LEN; u++) {
                int hw = halfWidth(u);
                for (int v = -hw; v <= hw; v++) {
                    if (!rim(u, v)) continue;
                    for (int y = sea - 1; y <= sea + 3; y++) {
                        place(u, v, y, y == sea + 2 ? wale : hull);
                    }
                }
            }
            // 2) pont principal, et repères de spawn juste au-dessus
            for (int u = -HALF_LEN; u <= HALF_LEN; u++) {
                int hw = halfWidth(u);
                for (int v = -hw; v <= hw; v++) {
                    if (rim(u, v)) continue;
                    place(u, v, sea + 2, deck);
                }
            }
            ship.deckCenter = at(0, 0, sea + 3);

            // 3) château arrière (dunette) — u ∈ [-10,-7]
            for (int u = -HALF_LEN; u <= -7; u++) {
                int hw = halfWidth(u);
                for (int v = -hw; v <= hw; v++) {
                    if (rim(u, v)) {
                        place(u, v, sea + 4, hull);
                        place(u, v, sea + 6, Blocks.DARK_OAK_FENCE.getDefaultState());
                    }
                    place(u, v, sea + 5, deck);
                }
            }
            ship.captainPost = at(-8, 0, sea + 6);

            // 4) mâture, vergues, voiles
            for (int y = sea + 3; y <= sea + 13; y++) place(1, 0, y, mast);   // grand mât
            for (int y = sea + 3; y <= sea + 9; y++) place(7, 0, y, mast);    // misaine
            for (int v = -4; v <= 4; v++) if (v != 0) place(1, v, sea + 11, spar);
            for (int v = -3; v <= 3; v++) if (v != 0) place(7, v, sea + 8, spar);
            for (int y = sea + 6; y <= sea + 10; y++) {
                for (int v = -3; v <= 3; v++) place(2, v, y, canvas);
            }
            for (int y = sea + 5; y <= sea + 7; y++) {
                for (int v = -2; v <= 2; v++) place(8, v, y, canvas);
            }
            // tête de mort cousue sur la grand-voile
            place(2, -1, sea + 9, mark); place(2, 1, sea + 9, mark);          // orbites
            place(2, -1, sea + 7, mark); place(2, 0, sea + 7, mark); place(2, 1, sea + 7, mark);
            place(2, -3, sea + 6, mark); place(2, 3, sea + 6, mark);          // tibias croisés

            // 5) beaupré, haubans, pavillon
            for (int i = 1; i <= 3; i++) place(HALF_LEN + i, 0, sea + 3 + (i > 2 ? 1 : 0), beak);
            for (int y = sea + 6; y <= sea + 10; y++) {
                place(1, 4, y, Blocks.CHAIN.getDefaultState());
                place(1, -4, y, Blocks.CHAIN.getDefaultState());
            }
            place(1, 0, sea + 14, Blocks.BLACK_BANNER.getDefaultState()
                    .with(Properties.ROTATION, 0));

            // 6) fanaux (lanternes d'âme : équipage mort-vivant)
            place(-4, 3, sea + 4, Blocks.SOUL_LANTERN.getDefaultState());
            place(-4, -3, sea + 4, Blocks.SOUL_LANTERN.getDefaultState());
            place(5, 3, sea + 4, Blocks.SOUL_LANTERN.getDefaultState());
            place(5, -3, sea + 4, Blocks.SOUL_LANTERN.getDefaultState());
            place(1, 3, sea + 10, Blocks.SOUL_LANTERN.getDefaultState()
                    .with(Properties.HANGING, true));
            place(1, -3, sea + 10, Blocks.SOUL_LANTERN.getDefaultState()
                    .with(Properties.HANGING, true));

            // 7) LES CANONS — bord tourné vers le radeau (v positif), sabord ouvert
            //    dans la lisse, tube de basalte qui dépasse de la muraille.
            BlockState barrel = Blocks.POLISHED_BASALT.getDefaultState()
                    .with(Properties.AXIS, side.getAxis());
            for (int u : new int[]{-2, 4}) {
                int hw = halfWidth(u);
                place(u, hw, sea + 3, barrel);                 // le sabord devient le tube
                place(u, hw + 1, sea + 3, barrel);             // bouche à feu, hors muraille
                place(u, hw - 1, sea + 3, Blocks.DARK_OAK_SLAB.getDefaultState());  // affût
                ship.gunPosts.add(at(u, hw - 2, sea + 3));
            }

            // 8) postes d'abordage : cases du pont restées dégagées
            for (int u = -6; u <= 6; u += 2) {
                for (int v = -2; v <= 2; v += 2) {
                    BlockPos p = at(u, v, sea + 3);
                    if (w.getBlockState(p).isAir() && w.getBlockState(p.up()).isAir()) {
                        ship.deckSpawns.add(p);
                    }
                }
            }
            if (ship.deckSpawns.isEmpty()) ship.deckSpawns.add(ship.deckCenter);
            if (ship.gunPosts.isEmpty()) ship.gunPosts.add(ship.deckCenter);
        }
    }

    // ══════════════════════════════════════════════════════════════════
    //  disparition
    // ══════════════════════════════════════════════════════════════════

    /** amorce le naufrage : le navire s'efface par le haut, en brume. */
    public static void beginSink(Ship s) {
        s.peelY = s.maxY;
        s.sinkTimer = 0;
        if (s.world != null && s.deckCenter != null) {
            s.world.playSound(null, s.deckCenter, net.minecraft.sound.SoundEvents.ENTITY_GENERIC_EXPLODE.value(),
                    net.minecraft.sound.SoundCategory.AMBIENT, 1.2f, 0.5f);
        }
    }

    /**
     * Un pas de naufrage ({@code step} ticks écoulés). Efface un niveau de
     * blocs par palier, du plus haut au plus bas, en nuage de brume.
     *
     * @return vrai quand il ne reste plus rien du navire
     */
    public static boolean tickSink(Ship s, int step) {
        if (s.world == null) return true;
        s.sinkTimer += step;
        while (s.sinkTimer >= SINK_STEP) {
            s.sinkTimer -= SINK_STEP;
            if (s.peelY < s.minY) { forget(s); return true; }
            ServerWorld w = s.world;
            for (BlockPos p : s.placed) {
                if (p.getY() != s.peelY) continue;
                w.setBlockState(p, restored(s, p), 2 | 16);
                if (w.random.nextInt(3) == 0) {
                    w.spawnParticles(ParticleTypes.CLOUD, p.getX() + 0.5, p.getY() + 0.5, p.getZ() + 0.5,
                            2, 0.3, 0.3, 0.3, 0.01);
                }
            }
            if (s.deckCenter != null && (s.peelY - s.minY) % 3 == 0) {
                w.playSound(null, s.deckCenter, net.minecraft.sound.SoundEvents.BLOCK_WOOD_BREAK,
                        net.minecraft.sound.SoundCategory.AMBIENT, 1.4f, 0.6f);
            }
            s.peelY--;
        }
        return false;
    }

    /** restauration immédiate et totale (déconnexion, arrêt serveur, orphelin). */
    public static void restoreAll(Ship s) {
        if (s.world != null) {
            for (BlockPos p : s.placed) s.world.setBlockState(p, restored(s, p), 2 | 16);
        }
        forget(s);
    }

    private static BlockState restored(Ship s, BlockPos p) {
        return p.getY() <= s.sea ? Blocks.WATER.getDefaultState() : Blocks.AIR.getDefaultState();
    }

    private static void forget(Ship s) {
        s.placed.clear();
        LIVE.remove(s);
        saveJournal();
    }

    // ══════════════════════════════════════════════════════════════════
    //  journal sur disque
    // ══════════════════════════════════════════════════════════════════
    private static Path file() {
        return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_pirate_ships.json");
    }

    private static void saveJournal() {
        if (server == null) return;
        JsonArray arr = new JsonArray();
        List<Ship> all = new ArrayList<>(LIVE);
        all.addAll(ORPHANS);
        for (Ship s : all) {
            if (s.placed.isEmpty()) continue;
            JsonObject o = new JsonObject();
            o.addProperty("world", s.worldId.toString());
            o.addProperty("sea", s.sea);
            JsonArray pos = new JsonArray();
            for (BlockPos p : s.placed) pos.add(p.asLong());
            o.add("pos", pos);
            arr.add(o);
        }
        JsonObject root = new JsonObject();
        root.add("ships", arr);
        try {
            SafeIO.writeString(file(), root.toString());
        } catch (Exception ex) {
            Harbor.LOGGER.error("[raid] journal des navires pirates non sauvegardé", ex);
        }
    }

    private static void loadJournal() {
        ORPHANS.clear();
        try {
            Path f = file();
            if (!java.nio.file.Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(
                    java.nio.file.Files.readString(f, java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
            if (!root.has("ships")) return;
            for (var el : root.getAsJsonArray("ships")) {
                JsonObject o = el.getAsJsonObject();
                Identifier id = Identifier.tryParse(o.get("world").getAsString());
                if (id == null) continue;
                Ship s = new Ship(id, o.get("sea").getAsInt());
                for (var p : o.getAsJsonArray("pos")) s.placed.add(BlockPos.fromLong(p.getAsLong()));
                if (!s.placed.isEmpty()) ORPHANS.add(s);
            }
            if (!ORPHANS.isEmpty()) {
                Harbor.LOGGER.warn("[raid] {} navire(s) pirate(s) à démonter (arrêt brutal)", ORPHANS.size());
            }
        } catch (Exception ex) {
            Harbor.LOGGER.error("[raid] journal des navires pirates illisible", ex);
        }
    }
}
