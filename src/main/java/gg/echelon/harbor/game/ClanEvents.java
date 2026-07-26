package gg.echelon.harbor.game;

import com.mojang.brigadier.arguments.StringArgumentType;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.network.ClanEventPayload;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.CropBlock;
import net.minecraft.block.NetherWartBlock;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.network.packet.s2c.play.SubtitleS2CPacket;
import net.minecraft.network.packet.s2c.play.TitleS2CPacket;
import net.minecraft.registry.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.Heightmap;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;

/**
 * ÉVÉNEMENTS DE CLAN — 10 mini-jeux compétitifs entre équipages, un toutes
 * les ~45 min (5-8 min chacun). Score par clan = somme des contributions des
 * membres ; à la fin, classement annoncé + récompenses au clan gagnant.
 * HUD scoreboard custom côté client via {@link ClanEventPayload} (sync 2 s).
 * Admin : /clanevent start &lt;id&gt; | stop.
 */
public final class ClanEvents {

    // ── les 10 événements ─────────────────────────────────────────────
    public static final int HUNT = 0, DUEL = 1, PECHE = 2, MOISSON = 3, BUILD = 4,
            MINE = 5, TRESOR = 6, CUISTOT = 7, KRAKEN = 8, RECIF = 9;

    private static final String[] IDS = {
            "chasse", "duel", "peche", "moisson", "batisseurs",
            "mineurs", "tresor", "cuistot", "kraken", "recif"};
    private static final String[] NAMES = {
            "§c⚔ LA CHASSE", "§4🗡 DUEL DES MERS", "§b🎣 LA GRANDE PÊCHE", "§a🌾 LA MOISSON",
            "§e🔨 LES BÂTISSEURS", "§6⛏ MINEURS DES PROFONDEURS", "§6🏴 COURSE AU TRÉSOR",
            "§d🍖 CHEF CUISTOT", "§5🐙 KRAKEN HUNT", "§e✨ RÉCIF D'OR"};
    private static final String[] DESCS = {
            "§7Kills de monstres = pts, joueurs ennemis ×5 !",
            "§7Chaque point de dégât sur un joueur ennemi = 1 pt !",
            "§7Chaque poisson pêché = 1 pt !",
            "§7Chaque culture mature récoltée = 1 pt !",
            "§7Chaque bloc posé = 1 pt (pas de triche, on mémorise) !",
            "§7Minez des minerais — les plus rares valent plus !",
            "§7Premier équipage sur place rafle la mise !",
            "§7Chaque plat cuisiné = 1 pt !",
            "§7Les monstres marins valent double — abattez la bête !",
            "§7Des blocs d'or émergent du fond — minez-les !"};
    private static final int[] WEIGHTS = {10, 8, 10, 9, 10, 10, 8, 8, 8, 9};
    private static final int[] DURATIONS = {360, 300, 420, 360, 360, 420, 480, 420, 360, 360};   // secondes

    // ── état (éphémère, rien n'est sauvegardé) ────────────────────────
    private static int type = -1;
    private static int endTick, startTick;
    private static int nextAtTick = 6 * 60 * 20;              // 1er événement après 6 min
    private static int lastType = -1;
    private static final Random RNG = new Random();

    private static final Map<UUID, Integer> SCORE = new HashMap<>();          // contribution perso
    private static final Set<Long> BUILD_SEEN = new HashSet<>();              // anti-abus bâtisseurs
    private static final Map<UUID, Integer> COOK_LAST = new HashMap<>();      // inventaire cuistot
    private static final Map<String, Double> TREASURE_BEST = new HashMap<>(); // clé clan → meilleure dist
    private static int treasureX, treasureZ;
    private static boolean treasureWon;
    private record Gold(ServerWorld world, BlockPos pos) {}
    private static final ArrayDeque<Gold> GOLD_BLOCKS = new ArrayDeque<>();   // récif d'or (budget)

    private ClanEvents() {}

    // ── lecture publique (écran de clan — pas de duplication de logique) ──
    /** id de l'événement en cours, ou -1. */
    public static int currentType() { return type; }

    /** durée totale en secondes d'un événement. */
    public static int duration(int t) { return t >= 0 && t < DURATIONS.length ? DURATIONS[t] : 0; }

    /** secondes restantes sur l'événement en cours (0 si aucun). */
    public static int secondsLeft(MinecraftServer srv) {
        return type == -1 || srv == null ? 0 : Math.max(0, (endTick - srv.getTicks()) / 20);
    }

    /** nom lisible d'un événement, sans les codes couleur. */
    public static String plainName(int t) {
        if (t < 0 || t >= NAMES.length) return "";
        return NAMES[t].replaceAll("§.", "").trim();
    }

    // ── câblage ───────────────────────────────────────────────────────
    public static void init() {
        PayloadTypeRegistry.playS2C().register(ClanEventPayload.ID, ClanEventPayload.CODEC);

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(literal("clanevent")
                        .requires(gg.echelon.harbor.game.perms.Perms.req(gg.echelon.harbor.game.perms.PermNodes.CLANEVENT))
                        .then(literal("start").then(argument("id", StringArgumentType.word())
                                .suggests((c, b) -> {
                                    for (String s : IDS) b.suggest(s);
                                    return b.buildFuture();
                                })
                                .executes(ctx -> cmdStart(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "id")))))
                        .then(literal("stop").executes(ctx -> {
                            if (type == -1) { ctx.getSource().sendError(Text.literal("Aucun événement en cours.")); return 0; }
                            finish(ctx.getSource().getServer());
                            return 1;
                        }))));

        // ── planificateur + timers ────────────────────────────────────
        ServerTickEvents.END_SERVER_TICK.register(srv -> {
            int t = srv.getTicks();
            if (type == -1) {
                if (t >= nextAtTick) start(srv, pickNext());
                return;
            }
            if (t >= endTick) { finish(srv); return; }
            if (t % 20 == 0) tickSecond(srv);          // trésor + cuistot + récif
            if (t % 40 == 0) sync(srv, (byte) 1);      // HUD toutes les 2 s
        });

        // ── 1 CHASSE + 9 KRAKEN HUNT : morts ──────────────────────────
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (type != HUNT && type != KRAKEN) return;
            if (!(source.getAttacker() instanceof ServerPlayerEntity killer)) return;
            if (entity instanceof ServerPlayerEntity victim) {
                if (type == HUNT && !sameClan(killer, victim)) add(killer, 5);
                return;
            }
            if (type == HUNT && entity instanceof HostileEntity) add(killer, 1);
            if (type == KRAKEN) {
                int pts = seaMobValue(entity.getType());
                if (pts > 0) add(killer, pts);
            }
        });

        // ── 2 DUEL DES MERS : dégâts joueur → joueur ennemi ───────────
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, baseDamage, damageTaken, blocked) -> {
            if (type != DUEL || blocked) return;
            if (!(entity instanceof ServerPlayerEntity victim)) return;
            if (!(source.getAttacker() instanceof ServerPlayerEntity attacker) || attacker == victim) return;
            if (sameClan(attacker, victim)) return;
            add(attacker, Math.max(1, Math.round(damageTaken)));
        });

        // ── 3 GRANDE PÊCHE : item-poisson qui apparaît près d'un pêcheur ─
        ServerEntityEvents.ENTITY_LOAD.register((entity, world) -> {
            if (type != PECHE || !(entity instanceof ItemEntity item)) return;
            if (!isFish(item.getStack().getItem())) return;
            ServerPlayerEntity best = null;
            double bestD = 40 * 40;
            for (ServerPlayerEntity pl : world.getPlayers()) {
                if (pl.fishHook == null) continue;
                double d = pl.fishHook.squaredDistanceTo(entity);
                if (d < 9 && pl.squaredDistanceTo(entity) < bestD) { best = pl; bestD = pl.squaredDistanceTo(entity); }
            }
            if (best != null) add(best, item.getStack().getCount());
        });

        // ── 4 MOISSON + 6 MINEURS + 10 RÉCIF : blocs cassés ───────────
        PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, be) -> {
            if (!(player instanceof ServerPlayerEntity spl)) return;
            switch (type) {
                case MOISSON -> { if (isMatureCrop(state)) add(spl, 1); }
                case MINE -> { int v = oreValue(state.getBlock()); if (v > 0) add(spl, v); }
                case RECIF -> {
                    if (!state.isOf(Blocks.GOLD_BLOCK)) return;
                    if (GOLD_BLOCKS.removeIf(g -> g.pos.equals(pos))) {
                        add(spl, 5);
                        spl.getServerWorld().playSound(null, pos, SoundEvents.ENTITY_PLAYER_LEVELUP,
                                SoundCategory.PLAYERS, 0.7f, 1.6f);
                    }
                }
                case BUILD -> BUILD_SEEN.add(pos.asLong());   // casser marque la position (anti re-pose)
                default -> {}
            }
        });

        // ── 5 BÂTISSEURS : pose de blocs (anti-abus par position) ─────
        UseBlockCallback.EVENT.register((player, world, hand, hit) -> {
            if (type == BUILD && !world.isClient && player instanceof ServerPlayerEntity spl
                    && spl.getStackInHand(hand).getItem() instanceof BlockItem) {
                BlockPos target = world.getBlockState(hit.getBlockPos()).isReplaceable()
                        ? hit.getBlockPos() : hit.getBlockPos().offset(hit.getSide());
                if (world.getBlockState(target).isReplaceable() && BUILD_SEEN.add(target.asLong())) {
                    add(spl, 1);
                }
            }
            return ActionResult.PASS;
        });
    }

    /** appelé par KrakenEntity.onDeath (compat historique). */
    public static void krakenKilled(PlayerEntity killer, MinecraftServer srv) {
        if (killer == null) return;
        Clans.Clan c = Clans.of(killer.getUuid());
        if (c != null) Clans.addPoints(c, 8);
        if (type == KRAKEN && killer instanceof ServerPlayerEntity spl) {
            add(spl, 50);
            announce(srv, "§5🐙 §f" + killer.getGameProfile().getName() + " §5achève le KRAKEN ! §7(+50 pts)");
        }
    }

    // ── démarrage / rotation ──────────────────────────────────────────
    private static int pickNext() {
        int total = 0;
        for (int i = 0; i < WEIGHTS.length; i++) if (i != lastType) total += WEIGHTS[i];
        int r = RNG.nextInt(total);
        for (int i = 0; i < WEIGHTS.length; i++) {
            if (i == lastType) continue;
            r -= WEIGHTS[i];
            if (r < 0) return i;
        }
        return HUNT;
    }

    private static int cmdStart(ServerCommandSource src, String id) {
        for (int i = 0; i < IDS.length; i++) {
            if (IDS[i].equalsIgnoreCase(id)) {
                if (type != -1) finish(src.getServer());
                start(src.getServer(), i);
                return 1;
            }
        }
        src.sendError(Text.literal("Événement inconnu. Ids : " + String.join(", ", IDS)));
        return 0;
    }

    private static void start(MinecraftServer srv, int id) {
        List<ServerPlayerEntity> players = srv.getPlayerManager().getPlayerList();
        if (players.isEmpty()) { nextAtTick = srv.getTicks() + 6000; return; }

        type = id;
        lastType = id;
        startTick = srv.getTicks();
        endTick = startTick + DURATIONS[id] * 20;
        nextAtTick = endTick + 45 * 60 * 20 + RNG.nextInt(10 * 60 * 20);   // ~45-55 min après la fin
        SCORE.clear();
        BUILD_SEEN.clear();
        COOK_LAST.clear();
        TREASURE_BEST.clear();
        GOLD_BLOCKS.clear();
        treasureWon = false;

        String extra = "";
        if (id == TRESOR) {
            ServerPlayerEntity ref = players.get(RNG.nextInt(players.size()));
            double a = RNG.nextDouble() * Math.PI * 2;
            double d = 300 + RNG.nextInt(500);
            treasureX = (int) (ref.getX() + Math.cos(a) * d);
            treasureZ = (int) (ref.getZ() + Math.sin(a) * d);
            extra = " §fCap sur §e" + treasureX + " / " + treasureZ + "§f !";
        }
        if (id == CUISTOT) for (ServerPlayerEntity pl : players) COOK_LAST.put(pl.getUuid(), countCooked(pl));

        announce(srv, "§8§m                                              ");
        announce(srv, NAMES[id] + " §f— ÉVÉNEMENT DE CLAN ! §7(" + DURATIONS[id] / 60 + " min)");
        announce(srv, DESCS[id] + extra);
        announce(srv, "§8§m                                              ");
        for (ServerPlayerEntity pl : players) {
            pl.networkHandler.sendPacket(new TitleS2CPacket(Text.literal(NAMES[id])));
            pl.networkHandler.sendPacket(new SubtitleS2CPacket(Text.literal("§fÉvénement de clan — à vos marques !")));
            pl.getServerWorld().playSound(null, pl.getBlockPos(), SoundEvents.EVENT_RAID_HORN.value(),
                    SoundCategory.AMBIENT, 0.8f, 1f);
        }
        sync(srv, (byte) 0);
    }

    // ── tick 1 s : trésor, cuistot, récif ─────────────────────────────
    private static void tickSecond(MinecraftServer srv) {
        if (type == TRESOR && !treasureWon) {
            for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
                double dx = pl.getX() - treasureX, dz = pl.getZ() - treasureZ;
                double dist = Math.sqrt(dx * dx + dz * dz);
                Clans.Clan c = Clans.of(pl.getUuid());
                if (c != null) TREASURE_BEST.merge(c.name.toLowerCase(), dist, Math::min);
                if (dist < 10) {
                    treasureWon = true;
                    add(pl, 100);
                    announce(srv, "§6🏴 §f" + pl.getGameProfile().getName()
                            + (c != null ? " §7[" + c.tag() + "]" : "") + " §6atteint le trésor ! §7(+100 pts)");
                    pl.getServerWorld().playSound(null, pl.getBlockPos(),
                            SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundCategory.PLAYERS, 1f, 1f);
                    endTick = srv.getTicks() + 60;   // fin dans 3 s
                    return;
                }
            }
        }
        if (type == CUISTOT) {
            for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
                int now = countCooked(pl);
                Integer last = COOK_LAST.put(pl.getUuid(), now);
                if (last != null && now > last) add(pl, Math.min(10, now - last));
            }
        }
        if (type == RECIF && srv.getTicks() % 100 < 20) spawnGold(srv);   // toutes les ~5 s
    }

    /** RÉCIF D'OR : pose jusqu'à 3 blocs d'or sur le fond marin près des joueurs (budget 40 max). */
    private static void spawnGold(MinecraftServer srv) {
        List<ServerPlayerEntity> players = srv.getPlayerManager().getPlayerList();
        if (players.isEmpty() || GOLD_BLOCKS.size() >= 40) return;
        for (int i = 0; i < 3 && GOLD_BLOCKS.size() < 40; i++) {
            ServerPlayerEntity pl = players.get(RNG.nextInt(players.size()));
            ServerWorld world = pl.getServerWorld();
            int x = (int) pl.getX() + RNG.nextInt(49) - 24;
            int z = (int) pl.getZ() + RNG.nextInt(49) - 24;
            if (!world.isChunkLoaded(x >> 4, z >> 4)) continue;
            int y = world.getTopY(Heightmap.Type.OCEAN_FLOOR, x, z);
            BlockPos pos = new BlockPos(x, y, z);
            if (!world.getBlockState(pos).isOf(Blocks.WATER)) continue;   // que sur le fond, sous l'eau
            world.setBlockState(pos, Blocks.GOLD_BLOCK.getDefaultState(), 2 | 16);
            GOLD_BLOCKS.add(new Gold(world, pos));
        }
    }

    // ── fin : classement, récompenses, nettoyage ──────────────────────
    private static void finish(MinecraftServer srv) {
        // trésor : points de proximité pour les clans qui n'ont pas gagné
        if (type == TRESOR) {
            for (var e : TREASURE_BEST.entrySet()) {
                int bonus = (int) Math.max(0, 40 - e.getValue() / 20);
                if (bonus <= 0) continue;
                creditClanProximity(srv, e.getKey(), bonus);
            }
        }
        List<Map.Entry<Clans.Clan, Integer>> ranking = clanRanking();
        announce(srv, "§8§m                                              ");
        announce(srv, NAMES[type] + " §f— TERMINÉ !");
        if (ranking.isEmpty()) {
            announce(srv, "§7Aucun clan n'a marqué… Fondez un équipage : /clan creer <nom>");
        } else {
            String[] medals = {"§6🥇", "§7🥈", "§e🥉"};
            for (int i = 0; i < Math.min(3, ranking.size()); i++) {
                var e = ranking.get(i);
                announce(srv, medals[i] + " §b[" + e.getKey().tag() + "] " + e.getKey().name
                        + " §7— §6" + e.getValue() + " pts");
            }
            reward(srv, ranking);
        }
        announce(srv, "§8§m                                              ");
        sync(srv, (byte) 2);

        // récif : on retire l'or restant (chunks chargés uniquement)
        for (Gold g : GOLD_BLOCKS) {
            if (g.world.isChunkLoaded(g.pos.getX() >> 4, g.pos.getZ() >> 4)
                    && g.world.getBlockState(g.pos).isOf(Blocks.GOLD_BLOCK)) {
                g.world.setBlockState(g.pos, Blocks.WATER.getDefaultState(), 2 | 16);
            }
        }
        GOLD_BLOCKS.clear();
        SCORE.clear();
        BUILD_SEEN.clear();
        COOK_LAST.clear();
        TREASURE_BEST.clear();
        type = -1;
    }

    private static void reward(MinecraftServer srv, List<Map.Entry<Clans.Clan, Integer>> ranking) {
        int[] clanPts = {20, 10, 5};
        for (int i = 0; i < Math.min(3, ranking.size()); i++) {
            Clans.addPoints(ranking.get(i).getKey(), clanPts[i]);
        }
        // contribution personnelle persistée (affichée dans l'écran de clan)
        for (var e : SCORE.entrySet()) Clans.addContribution(e.getKey(), e.getValue());
        Clans.Clan winner = ranking.get(0).getKey();
        Clans.recordWin(winner, plainName(type));
        for (UUID id : winner.members) {
            ServerPlayerEntity pl = srv.getPlayerManager().getPlayer(id);
            if (pl == null) continue;
            pl.getInventory().offerOrDrop(new ItemStack(Items.EMERALD, 16));
            pl.getInventory().offerOrDrop(new ItemStack(Items.GOLDEN_APPLE, 2));
            pl.addExperience(150);
            pl.sendMessage(Text.literal("§6⚓ Victoire de l'équipage ! §f16 émeraudes, 2 pommes d'or, 150 XP."), false);
            pl.getServerWorld().playSound(null, pl.getBlockPos(),
                    SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundCategory.PLAYERS, 1f, 1f);
        }
    }

    private static void creditClanProximity(MinecraftServer srv, String clanKey, int bonus) {
        // crédite le bonus de proximité au 1er membre en ligne trouvé (score de clan = somme)
        for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
            Clans.Clan c = Clans.of(pl.getUuid());
            if (c != null && c.name.toLowerCase().equals(clanKey)) {
                SCORE.merge(pl.getUuid(), bonus, Integer::sum);
                return;
            }
        }
    }

    // ── score & sync HUD ──────────────────────────────────────────────
    private static void add(ServerPlayerEntity pl, int pts) {
        SCORE.merge(pl.getUuid(), pts, Integer::sum);
    }

    public static List<Map.Entry<Clans.Clan, Integer>> clanRanking() {
        Map<Clans.Clan, Integer> totals = new HashMap<>();
        for (var e : SCORE.entrySet()) {
            Clans.Clan c = Clans.of(e.getKey());
            if (c != null) totals.merge(c, e.getValue(), Integer::sum);
        }
        List<Map.Entry<Clans.Clan, Integer>> sorted = new ArrayList<>(totals.entrySet());
        sorted.sort((a, b) -> b.getValue() - a.getValue());
        return sorted;
    }

    private static void sync(MinecraftServer srv, byte phase) {
        if (type == -1) return;
        List<Map.Entry<Clans.Clan, Integer>> ranking = clanRanking();
        List<ClanEventPayload.Entry> top = new ArrayList<>(3);
        for (int i = 0; i < Math.min(3, ranking.size()); i++) {
            var e = ranking.get(i);
            top.add(new ClanEventPayload.Entry("[" + e.getKey().tag() + "] " + e.getKey().name, e.getValue()));
        }
        int secsLeft = Math.max(0, (endTick - srv.getTicks()) / 20);
        for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
            ServerPlayNetworking.send(pl, new ClanEventPayload((byte) type, phase, secsLeft,
                    DURATIONS[type], SCORE.getOrDefault(pl.getUuid(), 0), top));
        }
    }

    // ── helpers ───────────────────────────────────────────────────────
    private static boolean sameClan(ServerPlayerEntity a, ServerPlayerEntity b) {
        Clans.Clan ca = Clans.of(a.getUuid());
        return ca != null && ca == Clans.of(b.getUuid());
    }

    private static boolean isFish(Item item) {
        return item == Items.COD || item == Items.SALMON
                || item == Items.PUFFERFISH || item == Items.TROPICAL_FISH;
    }

    private static boolean isMatureCrop(BlockState state) {
        if (state.getBlock() instanceof CropBlock crop) return crop.isMature(state);
        return state.getBlock() instanceof NetherWartBlock
                && state.get(NetherWartBlock.AGE) == 3;
    }

    /** valeur d'un minerai selon sa rareté (modded : suffixe "_ore" → 2). */
    private static int oreValue(Block b) {
        if (b == Blocks.COAL_ORE || b == Blocks.DEEPSLATE_COAL_ORE
                || b == Blocks.COPPER_ORE || b == Blocks.DEEPSLATE_COPPER_ORE) return 1;
        if (b == Blocks.IRON_ORE || b == Blocks.DEEPSLATE_IRON_ORE
                || b == Blocks.REDSTONE_ORE || b == Blocks.DEEPSLATE_REDSTONE_ORE
                || b == Blocks.NETHER_QUARTZ_ORE) return 2;
        if (b == Blocks.GOLD_ORE || b == Blocks.DEEPSLATE_GOLD_ORE || b == Blocks.NETHER_GOLD_ORE
                || b == Blocks.LAPIS_ORE || b == Blocks.DEEPSLATE_LAPIS_ORE) return 3;
        if (b == Blocks.DIAMOND_ORE || b == Blocks.DEEPSLATE_DIAMOND_ORE
                || b == Blocks.EMERALD_ORE || b == Blocks.DEEPSLATE_EMERALD_ORE) return 6;
        if (b == Blocks.ANCIENT_DEBRIS) return 10;
        return Registries.BLOCK.getId(b).getPath().endsWith("_ore") ? 2 : 0;
    }

    /** KRAKEN HUNT : les monstres marins valent double. */
    private static int seaMobValue(net.minecraft.entity.EntityType<?> t) {
        if (t == Harbor.KRAKEN) return 50;
        if (t == Harbor.SHARK || t == Harbor.SEA_CREEPER
                || t == Harbor.SEA_ARCHER || t == Harbor.SEA_ENDERMAN) return 4;
        if (t == net.minecraft.entity.EntityType.DROWNED
                || t == net.minecraft.entity.EntityType.GUARDIAN
                || t == net.minecraft.entity.EntityType.ELDER_GUARDIAN) return 4;
        return 0;
    }

    private static int countCooked(ServerPlayerEntity pl) {
        int n = 0;
        var inv = pl.getInventory();
        for (int i = 0; i < inv.size(); i++) {
            Item it = inv.getStack(i).getItem();
            if (COOKED.contains(it)) n += inv.getStack(i).getCount();
        }
        return n;
    }

    private static final Set<Item> COOKED = Set.of(
            Items.COOKED_BEEF, Items.COOKED_PORKCHOP, Items.COOKED_CHICKEN, Items.COOKED_MUTTON,
            Items.COOKED_RABBIT, Items.COOKED_COD, Items.COOKED_SALMON, Items.BREAD,
            Items.BAKED_POTATO, Items.CAKE, Items.PUMPKIN_PIE, Items.MUSHROOM_STEW,
            Items.RABBIT_STEW, Items.BEETROOT_SOUP, Items.GOLDEN_CARROT, Items.COOKIE);

    private static void announce(MinecraftServer srv, String msg) {
        srv.getPlayerManager().broadcast(Text.literal(msg), false);
    }
}
