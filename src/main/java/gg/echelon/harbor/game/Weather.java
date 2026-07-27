package gg.echelon.harbor.game;

import gg.echelon.harbor.network.WeatherPayload;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.LightningEntity;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.vehicle.BoatEntity;
import net.minecraft.registry.RegistryKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.Heightmap;
import net.minecraft.world.World;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static net.minecraft.server.command.CommandManager.literal;

/**
 * Cycle météo custom par monde océan :
 * CALME (15-30 min) → un événement parmi :
 *  — GRAIN     : pluie fine, 3-5 min.
 *  — TEMPÊTE   : pluie + orage vanilla, vent qui fait dériver rafts/bateaux,
 *                éclairs cosmétiques au loin, 4-6 min.
 *  — BRUME     : fog dense côté client (payload → WeatherFx), 3-4 min.
 *  — MER D'HUILE : mer plate, bonus pêche (Chance + multiplicateur exposé), 5 min.
 * Pluie/orage vanilla pilotés via world.setWeather ; états custom via WeatherPayload.
 * Test : /meteo calme|grain|tempete|brume|huile (perm 2).
 */
public final class Weather {

    public static final int CALM = 0, SQUALL = 1, STORM = 2, MIST = 3, GLASS_SEA = 4,
            LEAD_SKY = 5, HURRICANE = 6, AURORA = 7;

    private static final class State {
        int type = CALM;
        int ticksLeft;
        double windX, windZ;   // direction du vent (tempête)
    }

    private static final Map<RegistryKey<World>, State> STATES = new HashMap<>();

    private Weather() {}

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTING.register(srv -> STATES.clear());
        ServerTickEvents.END_SERVER_TICK.register(srv -> Perf.time("meteo", () -> tick(srv)));
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(literal("meteo")
                        .requires(gg.echelon.harbor.game.perms.Perms.req(gg.echelon.harbor.game.perms.PermNodes.METEO))
                        .then(literal("calme").executes(ctx -> force(ctx.getSource().getWorld(), CALM)))
                        .then(literal("grain").executes(ctx -> force(ctx.getSource().getWorld(), SQUALL)))
                        .then(literal("tempete").executes(ctx -> force(ctx.getSource().getWorld(), STORM)))
                        .then(literal("brume").executes(ctx -> force(ctx.getSource().getWorld(), MIST)))
                        .then(literal("huile").executes(ctx -> force(ctx.getSource().getWorld(), GLASS_SEA)))
                        .then(literal("plomb").executes(ctx -> force(ctx.getSource().getWorld(), LEAD_SKY)))
                        .then(literal("ouragan").executes(ctx -> force(ctx.getSource().getWorld(), HURRICANE)))
                        .then(literal("aurore").executes(ctx -> force(ctx.getSource().getWorld(), AURORA)))));
    }

    // ── accès pour le reste du jeu ────────────────────────────────────
    public static int type(ServerWorld world) {
        State st = STATES.get(world.getRegistryKey());
        return st == null ? CALM : st.type;
    }

    /** MER D'HUILE : +50 % de pêche (filets, cannes… à brancher côté loot). */
    public static float fishingMultiplier(ServerWorld world) {
        return type(world) == GLASS_SEA ? 1.5f : 1f;
    }

    // ── boucle ────────────────────────────────────────────────────────
    private static void tick(MinecraftServer srv) {
        for (ServerWorld world : srv.getWorlds()) {
            if (world.getPlayers().isEmpty()) continue;   // monde vide : horloge figée
            // hub de spawn : jour fixe + mer calme permanente, aucun événement météo
            if (world.getRegistryKey().getValue().getPath().equals("hautemer")) continue;
            // mondes-radeau privés : beau temps PERMANENT. La pluie vanilla sur un
            // océan infini spawne ~1 400 éclaboussures en continu autour de la
            // caméra (mesuré : 72-84 % du temps de frame client) — et le ciel
            // custom la rend quasi invisible, donc coût pur sans bénéfice visuel.
            // Les tempêtes restent dans l'océan partagé.
            if (world.getRegistryKey().getValue().getPath().startsWith("raft/")) {
                if (world.getTime() % 100 == 0 && (world.isRaining() || world.isThundering())) {
                    world.setWeather(Integer.MAX_VALUE / 2, 0, false, false);
                }
                continue;
            }
            // PERF : computeIfAbsent avec une lambda CAPTURANTE allouait un objet
            // par monde ET par tick (20/s/monde) juste pour un cas qui n'arrive
            // qu'une fois. get() puis put() sur le miss : zéro allocation en régime.
            State st = STATES.get(world.getRegistryKey());
            if (st == null) {
                st = new State();
                st.ticksLeft = calmDuration(world);
                STATES.put(world.getRegistryKey(), st);
            }

            st.ticksLeft--;
            if (st.ticksLeft <= 0) {
                advance(world, st);
            } else {
                tickEffects(world, st);
            }
            // BASELINE : entre deux événements (CALME), la pluie/orage vanilla suit
            // l'humeur lissée du cycle météo (Waves.weatherMood) → le ciel se couvre
            // et se dégage GRADUELLEMENT, en boucle, cohérent avec la hauteur de mer.
            if (st.type == CALM && world.getTime() % 60 == 0) manageBaseline(world);
            SkyBolts.tick(world, st.type);   // éclairs custom (tempête/ouragan)

            // sync HUD + joueurs arrivés en cours de route (toutes les 2 s)
            if (world.getTime() % 40 == 0) broadcast(world, st);
            // la météo vanilla ne doit pas dériver toute seule (cycle naturel)
            if (world.getTime() % 100 == 0) assertVanilla(world, st);
        }
    }

    private static int calmDuration(ServerWorld w) {
        return 18000 + w.random.nextInt(18001);           // 15-30 min
    }

    private static void advance(ServerWorld world, State st) {
        if (st.type == LEAD_SKY) {          // le ciel de plomb annonce la tempête
            enter(world, st, STORM);
            return;
        }
        if (st.type != CALM) {
            enter(world, st, CALM);
            return;
        }
        int roll = world.random.nextInt(100);
        int next;
        if (roll < 4) next = HURRICANE;                                       // rare, violent
        else if (roll < 10 && world.isNight()) next = AURORA;                 // nuit seulement
        else if (roll < 34) next = SQUALL;
        else if (roll < 58) next = STORM;
        else if (roll < 82) next = MIST;
        else next = GLASS_SEA;
        // COHÉRENCE avec le cycle : au pic d'humeur, le beau temps bascule en gros
        // temps ; au creux, le gros temps se calme. Les événements « collent » donc
        // à la respiration lente de la mer au lieu de tomber au hasard.
        float mood = Waves.weatherMood(world);
        if (mood > 0.6f && (next == GLASS_SEA || next == MIST) && world.random.nextFloat() < mood)
            next = STORM;
        else if (mood < 0.25f && (next == STORM || next == HURRICANE))
            next = MIST;
        // 1 tempête sur 2 est précédée d'un CIEL DE PLOMB
        if (next == STORM && world.random.nextBoolean()) next = LEAD_SKY;
        enter(world, st, next);
    }

    private static int force(ServerWorld world, int type) {
        State st = STATES.computeIfAbsent(world.getRegistryKey(), k -> new State());
        enter(world, st, type);
        return 1;
    }

    private static void enter(ServerWorld world, State st, int type) {
        st.type = type;
        st.ticksLeft = switch (type) {
            case SQUALL    -> 3600 + world.random.nextInt(2401);   // 3-5 min
            case STORM     -> 4800 + world.random.nextInt(2401);   // 4-6 min
            case MIST      -> 3600 + world.random.nextInt(1201);   // 3-4 min
            case GLASS_SEA -> 6000;                                // 5 min
            case LEAD_SKY  -> 1800 + world.random.nextInt(1201);   // 1.5-2.5 min de tension
            case HURRICANE -> 3600 + world.random.nextInt(2401);   // 3-5 min
            case AURORA    -> 4800 + world.random.nextInt(2401);   // 4-6 min
            default        -> calmDuration(world);
        };
        if (type == STORM || type == HURRICANE) {
            double ang = world.random.nextDouble() * Math.PI * 2;
            st.windX = Math.cos(ang);
            st.windZ = Math.sin(ang);
        }
        applyVanilla(world, st);
        broadcast(world, st);
        announce(world, type);
    }

    private static void applyVanilla(ServerWorld world, State st) {
        // CALME : on ne force PAS le grand beau — la baseline (humeur du cycle)
        // décide de la pluie/orage. Évite le flash « ciel dégagé → repluie » à la
        // fin d'une tempête si on est encore au pic du cycle : ça reste graduel.
        if (st.type == CALM) { manageBaseline(world); return; }
        boolean rain = st.type == SQUALL || st.type == STORM || st.type == HURRICANE;
        if (rain) world.setWeather(0, st.ticksLeft, true, st.type == STORM || st.type == HURRICANE);
        else world.setWeather(st.ticksLeft, 0, false, false);
    }

    private static void assertVanilla(ServerWorld world, State st) {
        if (st.type == CALM) { manageBaseline(world); return; }   // baseline propriétaire du vanilla en CALME
        boolean rain = st.type == SQUALL || st.type == STORM || st.type == HURRICANE;
        boolean thunder = st.type == STORM || st.type == HURRICANE;
        if (world.isRaining() != rain || world.isThundering() != thunder) applyVanilla(world, st);
    }

    /** Pilote la pluie/orage vanilla depuis l'humeur lissée du cycle (uniquement
     *  hors événement). On ne (re)déclenche setWeather QUE sur changement d'état :
     *  le fondu du gradient vanilla fait alors une transition douce, sans à-coup.
     *  Seuils : mer qui se couvre ~0.55, orage au pic ~0.80. */
    private static void manageBaseline(ServerWorld world) {
        float mood = Waves.weatherMood(world);
        boolean wantRain = mood > 0.55f;
        boolean wantThunder = mood > 0.80f;
        if (world.isRaining() != wantRain || world.isThundering() != wantThunder) {
            if (wantRain) world.setWeather(0, 24000, true, wantThunder);
            else world.setWeather(24000, 0, false, false);
        }
    }

    private static void broadcast(ServerWorld world, State st) {
        WeatherPayload payload = new WeatherPayload((byte) st.type,
                st.type == CALM ? 0 : Math.max(0, st.ticksLeft / 20));
        for (ServerPlayerEntity pl : world.getPlayers()) {
            ServerPlayNetworking.send(pl, payload);
        }
    }

    private static void announce(ServerWorld world, int type) {
        Text msg = switch (type) {
            case SQUALL    -> Text.literal("§9🌧 §fUn grain s'abat sur la zone…");
            case STORM     -> Text.literal("§1⛈ §fTEMPÊTE ! Le vent pousse les bateaux !");
            case MIST      -> Text.literal("§7🌫 §fLa brume avale l'horizon…");
            case GLASS_SEA -> Text.literal("§b🪞 §fMer d'huile : les poissons mordent !");
            case LEAD_SKY  -> Text.literal("§8☁ §fCiel de plomb… quelque chose se prépare.");
            case HURRICANE -> Text.literal("§4🌀 §fOURAGAN ! Mettez-vous à l'abri !");
            case AURORA    -> Text.literal("§a✨ §fUne aurore illumine la nuit…");
            default        -> Text.literal("§e☀ §fLe ciel se dégage.");
        };
        for (ServerPlayerEntity pl : world.getPlayers()) {
            pl.sendMessage(msg, true);
            if (type == STORM) {
                world.playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_LIGHTNING_BOLT_THUNDER,
                        SoundCategory.WEATHER, 0.7f, 0.7f);
            } else if (type == MIST) {
                world.playSound(null, pl.getBlockPos(), SoundEvents.AMBIENT_UNDERWATER_LOOP_ADDITIONS_RARE,
                        SoundCategory.AMBIENT, 0.8f, 0.5f);
            }
        }
    }

    // ── effets pendant l'événement ────────────────────────────────────
    private static void tickEffects(ServerWorld world, State st) {
        switch (st.type) {
            case STORM -> {
                // vent : les bateaux dérivent dans la direction de la tempête
                // (le radeau ne bouge plus : structure statique en blocs réels).
                // PERF : le scan d'entités expand(72) par joueur est cher ; on le
                // fait 1 tick sur 4 (au lieu de 1 sur 2) avec une impulsion ×2 →
                // la dérive nette par seconde est IDENTIQUE, moitié moins de scans.
                if (world.getTime() % 4 == 0) {
                    Set<Integer> pushed = new HashSet<>();
                    for (ServerPlayerEntity pl : world.getPlayers()) {
                        for (Entity e : world.getEntitiesByClass(Entity.class,
                                pl.getBoundingBox().expand(72),
                                en -> en instanceof BoatEntity)) {
                            if (!pushed.add(e.getId())) continue;
                            if (!e.isTouchingWater()) continue;
                            e.addVelocity(st.windX * 0.024, 0, st.windZ * 0.024);
                            e.velocityModified = true;
                        }
                    }
                }
                // éclairs : désormais 100 % custom via SkyBolts (LightningPayload)
            }
            case HURRICANE -> {
                // vent violent : TOUTES les entités en surface dérivent (joueurs compris).
                // PERF : idem STORM — scan 1 tick sur 4, impulsion ×2 (dérive nette
                // par seconde inchangée), pour diviser par 2 le coût des scans.
                if (world.getTime() % 4 == 0) {
                    Set<Integer> pushed = new HashSet<>();
                    for (ServerPlayerEntity pl : world.getPlayers()) {
                        for (Entity e : world.getEntitiesByClass(Entity.class,
                                pl.getBoundingBox().expand(72), Entity::isTouchingWater)) {
                            if (!pushed.add(e.getId())) continue;
                            if (e.isSubmergedInWater()) continue;   // à l'abri sous l'eau
                            double k = e instanceof ServerPlayerEntity ? 0.020 : 0.060;
                            e.addVelocity(st.windX * k, 0, st.windZ * k);
                            e.velocityModified = true;
                        }
                    }
                }
            }
            case GLASS_SEA -> {
                // bonus pêche : Chance affichée + Weather.fishingMultiplier pour les loots
                if (world.getTime() % 100 == 0) {
                    for (ServerPlayerEntity pl : world.getPlayers()) {
                        pl.addStatusEffect(new StatusEffectInstance(
                                StatusEffects.LUCK, 160, 0, true, false, true));
                    }
                }
            }
            default -> { }
        }
    }

    /** point d'impact météo utilitaire (éclair de test, debug…). */
    @SuppressWarnings("unused")
    private static BlockPos surface(ServerWorld world, double x, double z) {
        return new BlockPos((int) x,
                world.getTopY(Heightmap.Type.MOTION_BLOCKING, (int) x, (int) z), (int) z);
    }
}
