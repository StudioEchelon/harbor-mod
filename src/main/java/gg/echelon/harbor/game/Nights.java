package gg.echelon.harbor.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.echelon.harbor.network.NightPayload;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.Heightmap;
import net.minecraft.world.World;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import static net.minecraft.server.command.CommandManager.literal;
import gg.echelon.harbor.util.SafeIO;

/**
 * NUITS VARIABLES : à chaque tombée de nuit, le serveur tire un « grade » de
 * nuit. Toutes les nuits ne se ressemblent plus.
 *
 *  — CLAIRE (25 %)  pleine lune : on y voit presque, mer argentée, paisible.
 *  — NORMALE (50 %) la nuit vanilla.
 *  — NOIRE (21 %)   sans lune : brouillard nocturne serré, lampe obligatoire,
 *                   mais la pêche est bonne et le plancton s'allume.
 *  — ENCRE (4 %)    les abysses remontent : quelques blocs de visibilité,
 *                   requins enragés, bancs de poissons-lanternes en surface.
 *
 * Source de vérité 100 % serveur ; le client reçoit un NightPayload au tirage,
 * à l'aube et à la connexion, et fait lui-même le fondu (~7 s).
 * Persisté dans harbor_nights.json (un redémarrage en pleine nuit ne change
 * pas l'ambiance).
 *
 * Coût : une passe toutes les 20 ticks par monde peuplé, plus des particules
 * budgétées (grade ≥ NOIRE seulement).
 */
public final class Nights {

    public static final int CLEAR = 0, NORMAL = 1, DARK = 2, INK = 3;

    private static final class State {
        int grade = NORMAL;
        boolean active;        // true entre le crépuscule et l'aube
        boolean forced;        // posé par /nuit : ne sera pas re-tiré cette nuit
    }

    private static final Map<RegistryKey<World>, State> STATES = new HashMap<>();
    private static MinecraftServer server;

    private Nights() {}

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; STATES.clear(); load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> save());
        ServerTickEvents.END_SERVER_TICK.register(srv -> Perf.time("nuits", () -> tick(srv)));
        // un joueur qui se connecte doit voir la MÊME nuit que les autres
        ServerPlayConnectionEvents.JOIN.register((handler, sender, srv) -> {
            ServerPlayerEntity pl = handler.getPlayer();
            State st = STATES.get(pl.getServerWorld().getRegistryKey());
            if (st != null) ServerPlayNetworking.send(pl, new NightPayload((byte) st.grade, st.active));
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(literal("nuit")
                        .requires(gg.echelon.harbor.game.perms.Perms.req(gg.echelon.harbor.game.perms.PermNodes.NIGHT))
                        .then(literal("claire").executes(c -> force(c.getSource().getWorld(), CLEAR)))
                        .then(literal("normale").executes(c -> force(c.getSource().getWorld(), NORMAL)))
                        .then(literal("noire").executes(c -> force(c.getSource().getWorld(), DARK)))
                        .then(literal("encre").executes(c -> force(c.getSource().getWorld(), INK)))));
    }

    // ── lecture par le reste du jeu ───────────────────────────────────
    /** grade courant ; NORMAL de jour (l'effet ne s'applique qu'en nuit active). */
    public static int grade(World world) {
        State st = STATES.get(world.getRegistryKey());
        return st != null && st.active ? st.grade : NORMAL;
    }

    /** 1 = normal ; > 1 = la mer est plus hostile (fréquence des événements, requins). */
    public static float dangerMul(World world) {
        return switch (grade(world)) {
            case DARK -> 1.35f;
            case INK  -> 1.85f;
            default   -> 1f;
        };
    }

    /** la contrepartie : les nuits sombres sont les meilleures pour pêcher. */
    public static float fishingMultiplier(World world) {
        return switch (grade(world)) {
            case DARK -> 1.35f;
            case INK  -> 1.8f;
            case CLEAR -> 1.1f;
            default   -> 1f;
        };
    }

    // ── boucle (gate 1 s) ─────────────────────────────────────────────
    private static void tick(MinecraftServer srv) {
        if (srv.getTicks() % 20 != 0) return;
        for (ServerWorld world : srv.getWorlds()) {
            if (world.getPlayers().isEmpty()) continue;
            // la Haute Mer (hub de spawn) est en jour permanent (fixed_time) :
            // pas de nuits variables ni de voile sombre par-dessus le ciel cyan
            if (world.getRegistryKey().getValue().getPath().equals("hautemer")) continue;
            State st = STATES.computeIfAbsent(world.getRegistryKey(), k -> new State());

            long tod = world.getTimeOfDay() % 24000L;
            boolean night = tod >= 13000L && tod < 23000L;

            if (night != st.active) {
                st.active = night;
                if (night) {
                    if (!st.forced) st.grade = roll(world);
                    st.forced = false;
                    announce(world, st.grade);
                }
                broadcast(world, st);
                save();
            }

            if (st.active && st.grade >= DARK) ambience(world, st);
        }
    }

    /** tirage pondéré : les nuits extrêmes restent des événements. */
    private static int roll(ServerWorld world) {
        int r = world.random.nextInt(100);
        if (r < 25) return CLEAR;    // 25 %
        if (r < 75) return NORMAL;   // 50 %
        if (r < 96) return DARK;     // 21 %
        return INK;                  //  4 %
    }

    private static int force(ServerWorld world, int grade) {
        State st = STATES.computeIfAbsent(world.getRegistryKey(), k -> new State());
        st.grade = grade;
        st.forced = true;                       // survit au prochain crépuscule
        long tod = world.getTimeOfDay() % 24000L;
        st.active = tod >= 13000L && tod < 23000L;
        if (st.active) announce(world, grade);
        broadcast(world, st);
        save();
        return 1;
    }

    private static void broadcast(ServerWorld world, State st) {
        NightPayload payload = new NightPayload((byte) st.grade, st.active);
        for (ServerPlayerEntity pl : world.getPlayers()) ServerPlayNetworking.send(pl, payload);
    }

    private static void announce(ServerWorld world, int grade) {
        if (grade == NORMAL) return;            // discrétion : la nuit banale ne s'annonce pas
        Text msg = switch (grade) {
            case CLEAR -> Text.literal("§b🌕 §fPleine lune : la mer est d'argent, la nuit sera douce.");
            case DARK  -> Text.literal("§8🌑 §fNuit sans lune… sortez une lampe.");
            case INK   -> Text.literal("§0⬛ §4NUIT D'ENCRE §f— les abysses remontent. Restez près du radeau.");
            default    -> Text.empty();
        };
        for (ServerPlayerEntity pl : world.getPlayers()) {
            pl.sendMessage(msg, true);
            switch (grade) {
                case CLEAR -> world.playSound(null, pl.getBlockPos(), SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME,
                        SoundCategory.AMBIENT, 0.7f, 0.8f);
                case DARK -> world.playSound(null, pl.getBlockPos(), SoundEvents.AMBIENT_UNDERWATER_LOOP_ADDITIONS_RARE,
                        SoundCategory.AMBIENT, 0.8f, 0.6f);
                case INK -> {
                    world.playSound(null, pl.getBlockPos(), SoundEvents.AMBIENT_CAVE.value(),
                            SoundCategory.AMBIENT, 1f, 0.4f);
                    world.playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_ELDER_GUARDIAN_CURSE,
                            SoundCategory.AMBIENT, 0.6f, 0.5f);
                }
                default -> { }
            }
        }
    }

    // ── ambiance & récompense des nuits sombres (1 passe / s) ─────────
    private static void ambience(ServerWorld world, State st) {
        boolean ink = st.grade == INK;
        for (ServerPlayerEntity pl : world.getPlayers()) {
            if (pl.isSpectator() || !pl.isAlive()) continue;
            BlockPos p = pl.getBlockPos();
            if (!world.isChunkLoaded(p.getX() >> 4, p.getZ() >> 4)) continue;

            // pêche nocturne : Chance visible (les loots lisent fishingMultiplier)
            // BUG : ambience() n'est appelée que tous les 20 ticks SERVEUR, alors que
            // world.getTime() est l'horloge DU MONDE (offset arbitraire pour les
            // dimensions Fantasy créées en cours de partie) → « % 100 == 0 » pouvait
            // ne JAMAIS tomber juste. Fenêtre de 20 ticks = exactement 1 fois sur 5.
            if (world.getTime() % 100 < 20) {
                pl.addStatusEffect(new StatusEffectInstance(
                        StatusEffects.LUCK, 160, ink ? 1 : 0, true, false, true));
            }

            // BIOLUMINESCENCE : le plancton s'allume autour du joueur (budget 8 pts/s)
            int seaY = world.getTopY(Heightmap.Type.MOTION_BLOCKING, p.getX(), p.getZ()) - 1;
            for (int i = 0; i < (ink ? 8 : 5); i++) {
                double x = p.getX() + (world.random.nextDouble() - 0.5) * 26;
                double z = p.getZ() + (world.random.nextDouble() - 0.5) * 26;
                BlockPos s = new BlockPos((int) x, seaY, (int) z);
                if (!world.isChunkLoaded(s.getX() >> 4, s.getZ() >> 4)) continue;
                if (!world.getFluidState(s).isIn(FluidTags.WATER)) continue;
                world.spawnParticles(ParticleTypes.GLOW, x, seaY + 0.9, z,
                        1, 0.25, 0.05, 0.25, 0.0);
            }

            // NUIT D'ENCRE : bancs de poissons-lanternes qui remontent (rare, cappé)
            // idem : fenêtre de 20 ticks (ambience tourne 1×/s), pas une égalité exacte
            if (ink && world.getTime() % 200 < 20 && world.random.nextFloat() < 0.30f) {
                surfaceLanternSchool(world, pl, seaY);
            }
        }
    }

    private static void surfaceLanternSchool(ServerWorld world, ServerPlayerEntity pl, int seaY) {
        // cap : pas plus de 12 lanternes déjà présentes autour du joueur
        int near = world.getEntitiesByClass(gg.echelon.harbor.entity.LanternfishEntity.class,
                pl.getBoundingBox().expand(32), e -> true).size();
        if (near >= 12) return;
        double bx = pl.getX() + (world.random.nextDouble() - 0.5) * 22;
        double bz = pl.getZ() + (world.random.nextDouble() - 0.5) * 22;
        BlockPos base = new BlockPos((int) bx, seaY - 1, (int) bz);
        if (!world.isChunkLoaded(base.getX() >> 4, base.getZ() >> 4)) return;
        if (!world.getFluidState(base).isIn(FluidTags.WATER)) return;
        int n = 4 + world.random.nextInt(3);
        for (int i = 0; i < n; i++) {
            var fish = gg.echelon.harbor.Harbor.LANTERNFISH.create(world);
            if (fish == null) return;
            fish.refreshPositionAndAngles(
                    bx + (world.random.nextDouble() - 0.5) * 3,
                    seaY - 1 - world.random.nextDouble() * 1.5,
                    bz + (world.random.nextDouble() - 0.5) * 3,
                    world.random.nextFloat() * 360f, 0f);
            world.spawnEntity(fish);
        }
        world.spawnParticles(ParticleTypes.GLOW, bx, seaY + 0.6, bz, 20, 1.6, 0.2, 1.6, 0.0);
        pl.sendMessage(Text.literal("§b✦ §fUn banc de poissons-lanternes remonte des abysses…"), true);
    }

    // ── persistance (JSON dans le dossier du monde) ───────────────────
    private static Path file() {
        return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_nights.json");
    }

    private static void save() {
        if (server == null) return;
        try {
            JsonObject root = new JsonObject();
            for (Map.Entry<RegistryKey<World>, State> e : STATES.entrySet()) {
                JsonObject o = new JsonObject();
                o.addProperty("grade", e.getValue().grade);
                o.addProperty("active", e.getValue().active);
                root.add(e.getKey().getValue().toString(), o);
            }
            SafeIO.writeString(file(), root.toString());
        } catch (Exception ignored) { }
    }

    private static void load() {
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(
                    Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            for (String key : root.keySet()) {
                JsonObject o = root.getAsJsonObject(key);
                RegistryKey<World> wk = RegistryKey.of(net.minecraft.registry.RegistryKeys.WORLD,
                        net.minecraft.util.Identifier.of(key));
                State st = new State();
                st.grade = o.get("grade").getAsInt();
                st.active = o.get("active").getAsBoolean();
                // active persiste : aucune transition au chargement → pas de re-tirage
                STATES.put(wk, st);
            }
        } catch (Exception ignored) { }
    }
}
