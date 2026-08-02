package gg.echelon.harbor.game.perms;

import gg.echelon.harbor.game.Perf;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.game.PremiumShop;
import gg.echelon.harbor.game.Ranks;
import gg.echelon.harbor.network.PermsActionPayload;
import gg.echelon.harbor.network.PermsUiPayload;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;
import gg.echelon.harbor.util.SafeIO;

/**
 * SYSTÈME DE PERMISSIONS Harbor — un équivalent LuckPerms serveur pur.
 *
 * <p>GROUPES (grades) : préfixe chat, poids/priorité, héritage multiple, nœuds
 * de permission (wildcard {@code harbor.command.*}, négation {@code -node}).
 * JOUEURS : groupes + nœuds individuels + assignations TEMPORAIRES (expiration
 * absolue, survit au redémarrage).
 *
 * <p>API centrale : {@link #has(ServerPlayerEntity, String)} — op = toujours
 * vrai, sinon résolution groupes(héritage, par poids) → nœuds perso → temporaires,
 * en respectant la spécificité (nœud exact &gt; wildcard le plus long &gt; {@code *}).
 *
 * <p>Gating d'une commande en une ligne : {@code .requires(Perms.req("harbor.command.heal"))}.
 * Persistance JSON dans le dossier du monde ({@code harbor_perms.json}), grades
 * par défaut créés au premier lancement (miroir de {@link Ranks} + staff).
 */
public final class Perms {

    private static final Map<String, PermGroup> GROUPS = new LinkedHashMap<>();   // clé = nom minuscule

    /** Noms des groupes de permissions, pour l'autocomplétion. */
    public static java.util.List<String> getGroupNames() {
        return new java.util.ArrayList<>(GROUPS.keySet());
    }
    private static final Map<UUID, PermUser> USERS = new LinkedHashMap<>();
    private static MinecraftServer server;
    private static boolean dirty;
    /** PERF : un Gson reconstruit à chaque save() = fabriques d'adaptateurs + réflexion. */
    private static final com.google.gson.Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private Perms() {}

    // ── init & câblage ────────────────────────────────────────────────
    public static void init() {
        PayloadTypeRegistry.playS2C().register(PermsUiPayload.ID, PermsUiPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(PermsActionPayload.ID, PermsActionPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(PermsActionPayload.ID,
                (payload, ctx) -> ctx.server().execute(() ->
                        handle(ctx.player(), payload.op(), payload.arg(), payload.arg2())));

        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> save());

        // expiration des temporaires : à la connexion + un tick gaté (rien si vide)
        ServerPlayConnectionEvents.JOIN.register((handler, sender, srv) -> {
            PermUser u = USERS.get(handler.player.getUuid());
            if (u != null) { u.name = handler.player.getGameProfile().getName(); if (u.pruneExpired(System.currentTimeMillis())) dirty = true; }
        });
        Perf.tick("perms", srv -> {
            if (srv.getTicks() % 600 != 0 || USERS.isEmpty()) return;   // ~30 s
            long now = System.currentTimeMillis();
            boolean changed = false;
            for (PermUser u : USERS.values()) if (!u.tempGroups.isEmpty() || !u.tempNodes.isEmpty()) changed |= u.pruneExpired(now);
            // le flag `dirty` (posé aussi ligne ~290 et au JOIN) sert enfin à
            // quelque chose : ce tick est le SEUL point d'écriture périodique.
            if (changed) dirty = true;
            if (dirty) save();   // save() remet dirty à false
        });

        registerCommands();
    }

    // ── API de gating ─────────────────────────────────────────────────

    /** op = toujours vrai (joueur op niveau 2+). */
    public static boolean isOp(ServerPlayerEntity pl) {
        return pl != null && pl.hasPermissionLevel(2);
    }

    /** LE point d'entrée : ce joueur a-t-il le nœud ? Résout tout. */
    public static boolean has(ServerPlayerEntity pl, String node) {
        if (pl == null) return false;
        if (isOp(pl)) return true;
        return resolve(user(pl.getUuid(), pl.getGameProfile().getName()), node);
    }

    /**
     * GATING PAR GRADE des commandes de CONFORT (/back, /near, /top, /hat).
     * Autorisé si : op/staff, OU nœud de contournement {@link PermNodes#COMFORT_BYPASS},
     * OU grade &gt;= 1 (petit gradé). Sinon envoie un toast de refus et renvoie {@code false}.
     */
    public static boolean comfortGate(ServerPlayerEntity pl) {
        if (pl == null) return false;
        if (isOp(pl)) return true;
        if (has(pl, PermNodes.COMFORT_BYPASS)) return true;
        if (Ranks.rankIdx(pl.getUuid()) >= 1) return true;
        gg.echelon.harbor.game.Notices.toast(pl, "🔒", "toast.harbor.cmd_locked", 0xFFD060);
        return false;
    }

    /** prédicat de commande prêt à l'emploi : op OU console (niveau 2+) OU nœud. */
    public static Predicate<ServerCommandSource> req(String node) {
        return src -> {
            if (src.hasPermissionLevel(2)) return true;   // op joueur + console
            ServerPlayerEntity pl = src.getPlayer();
            return pl != null && resolve(user(pl.getUuid(), pl.getGameProfile().getName()), node);
        };
    }

    // ── résolution ────────────────────────────────────────────────────
    private static boolean resolve(PermUser u, String node) {
        long now = System.currentTimeMillis();
        Map<String, Boolean> merged = new LinkedHashMap<>();

        // 1) groupes (permanents + temporaires actifs) + fermeture des parents,
        //    fusionnés par poids CROISSANT → le plus lourd écrase.
        List<PermGroup> groups = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (String g : u.groups) collectGroup(g, groups, seen);
        for (var e : u.tempGroups.entrySet()) if (e.getValue() > now) collectGroup(e.getKey(), groups, seen);
        if (groups.isEmpty()) { PermGroup def = defaultGroup(); if (def != null) collectGroup(def.name, groups, seen); }
        groups.sort(Comparator.comparingInt(g -> g.weight));
        for (PermGroup g : groups) merged.putAll(g.nodes);

        // 2) nœuds perso puis temporaires actifs (priorité maximale)
        merged.putAll(u.nodes);
        for (var e : u.tempNodes.entrySet()) if (e.getValue() > now) merged.put(e.getKey(), Boolean.TRUE);

        return match(merged, node);
    }

    private static void collectGroup(String name, List<PermGroup> out, java.util.Set<String> seen) {
        PermGroup g = GROUPS.get(name.toLowerCase());
        if (g == null || !seen.add(g.name)) return;
        for (String p : g.parents) collectGroup(p, out, seen);   // parents d'abord
        out.add(g);
    }

    /** spécificité : nœud exact &gt; wildcard le plus long &gt; {@code *}. */
    private static boolean match(Map<String, Boolean> merged, String node) {
        Boolean exact = merged.get(node);
        if (exact != null) return exact;
        String cur = node;
        int dot;
        while ((dot = cur.lastIndexOf('.')) >= 0) {
            cur = cur.substring(0, dot);
            Boolean w = merged.get(cur + ".*");
            if (w != null) return w;
        }
        Boolean star = merged.get("*");
        return star != null && star;
    }

    // ── préfixe chat (groupe le plus lourd avec un préfixe) ────────────
    public static String prefix(ServerPlayerEntity pl) {
        if (pl == null) return "";
        long now = System.currentTimeMillis();
        PermUser u = user(pl.getUuid(), pl.getGameProfile().getName());
        List<PermGroup> groups = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (String g : u.groups) collectGroup(g, groups, seen);
        for (var e : u.tempGroups.entrySet()) if (e.getValue() > now) collectGroup(e.getKey(), groups, seen);
        if (groups.isEmpty()) { PermGroup def = defaultGroup(); if (def != null) collectGroup(def.name, groups, seen); }
        groups.sort(Comparator.comparingInt(g -> -g.weight));   // plus lourd d'abord
        for (PermGroup g : groups) if (g.prefix != null && !g.prefix.isEmpty()) return g.prefix;
        return "";
    }

    /**
     * POIDS D'AUTORITÉ d'un joueur = poids du groupe le plus lourd qu'il possède.
     * Sert à la hiérarchie de modération : un staff ne peut sanctionner que
     * quelqu'un de poids STRICTEMENT inférieur au sien. Un op console/joueur est
     * considéré au sommet ({@link Integer#MAX_VALUE}).
     */
    public static int weight(ServerPlayerEntity pl) {
        if (pl == null) return 0;
        if (isOp(pl)) return Integer.MAX_VALUE;
        return weightOf(user(pl.getUuid(), pl.getGameProfile().getName()));
    }

    /** poids d'autorité d'un joueur par pseudo (hors-ligne inclus). */
    public static int weightByName(String name) {
        PermUser u = resolveUser(name);
        return u == null ? 0 : weightOf(u);
    }

    private static int weightOf(PermUser u) {
        long now = System.currentTimeMillis();
        List<PermGroup> groups = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (String g : u.groups) collectGroup(g, groups, seen);
        for (var e : u.tempGroups.entrySet()) if (e.getValue() > now) collectGroup(e.getKey(), groups, seen);
        if (groups.isEmpty()) { PermGroup def = defaultGroup(); if (def != null) collectGroup(def.name, groups, seen); }
        int max = 0;
        for (PermGroup g : groups) max = Math.max(max, g.weight);
        return max;
    }

    private static PermUser user(UUID id, String name) {
        PermUser u = USERS.get(id);
        if (u == null) { u = new PermUser(id, name); USERS.put(id, u); }
        else if (name != null && !name.equals("?")) u.name = name;
        return u;
    }

    private static PermGroup defaultGroup() {
        for (PermGroup g : GROUPS.values()) if (g.isDefault) return g;
        return GROUPS.get("moussaillon");
    }

    // ── mutations (utilisées par /perm ET l'écran /perms) ─────────────
    /** applique une action ; renvoie un message d'erreur (rouge) ou null si OK. */
    public static synchronized String apply(byte op, String arg, String arg2) {
        String a = arg == null ? "" : arg.trim();
        String b = arg2 == null ? "" : arg2.trim();
        switch (op) {
            case 1 -> {   // group create
                if (a.isEmpty()) return "Nom de groupe vide.";
                if (GROUPS.containsKey(a.toLowerCase())) return "Le groupe « " + a + " » existe déjà.";
                GROUPS.put(a.toLowerCase(), new PermGroup(a));
            }
            case 2 -> {   // group delete
                PermGroup g = GROUPS.get(a.toLowerCase());
                if (g == null) return "Groupe introuvable.";
                if (g.isDefault) return "Impossible de supprimer le grade par défaut.";
                GROUPS.remove(a.toLowerCase());
                for (PermUser u : USERS.values()) { u.groups.remove(g.name); u.tempGroups.remove(g.name); }
                for (PermGroup o : GROUPS.values()) o.parents.remove(g.name);
            }
            case 3 -> { PermGroup g = need(a); if (g == null) return "Groupe introuvable."; g.prefix = b; }
            case 4 -> {
                PermGroup g = need(a); if (g == null) return "Groupe introuvable.";
                try { g.weight = Integer.parseInt(b); } catch (NumberFormatException e) { return "Poids invalide."; }
            }
            case 5 -> {
                PermGroup g = need(a); if (g == null) return "Groupe introuvable.";
                if (!GROUPS.containsKey(b.toLowerCase())) return "Parent introuvable.";
                if (b.equalsIgnoreCase(a)) return "Un groupe ne peut hériter de lui-même.";
                if (wouldCycle(a.toLowerCase(), b.toLowerCase())) return "Héritage circulaire refusé.";
                g.parents.add(b.toLowerCase());
            }
            case 6 -> { PermGroup g = need(a); if (g == null) return "Groupe introuvable."; g.parents.remove(b.toLowerCase()); }
            case 7 -> { PermGroup g = need(a); if (g == null) return "Groupe introuvable."; g.nodes.put(b, Boolean.TRUE); }
            case 8 -> { PermGroup g = need(a); if (g == null) return "Groupe introuvable."; g.nodes.remove(b); }
            case 9 -> { PermGroup g = need(a); if (g == null) return "Groupe introuvable."; g.nodes.put(b, Boolean.FALSE); }
            case 10, 11, 12 -> {   // user group set/add/remove
                PermUser u = resolveUser(a); if (u == null) return "Joueur inconnu.";
                if (!GROUPS.containsKey(b.toLowerCase())) return "Groupe introuvable.";
                if (op == 10) u.groups.clear();
                if (op == 12) u.groups.remove(b.toLowerCase());
                else u.groups.add(b.toLowerCase());
            }
            case 13 -> {   // user settemp : arg2 = "groupe|durée"
                PermUser u = resolveUser(a); if (u == null) return "Joueur inconnu.";
                int bar = b.indexOf('|');
                if (bar < 0) return "Format : groupe|durée (ex. vip|30d).";
                String grp = b.substring(0, bar).trim().toLowerCase();
                long ms = parseDuration(b.substring(bar + 1).trim());
                if (!GROUPS.containsKey(grp)) return "Groupe introuvable.";
                if (ms <= 0) return "Durée invalide (ex. 30d, 12h, 90m).";
                if (isShopGroup(grp)) {
                    // pavillon boutique (founder/vip/vip_plus, cf. PremiumShop.OFFERS) :
                    // même logique ADDITIVE que shopGrant — ne remplace jamais un
                    // temporaire déjà payé par le joueur.
                    long now = System.currentTimeMillis();
                    long base = Math.max(now, u.tempGroups.getOrDefault(grp, 0L));
                    u.tempGroups.put(grp, base + ms);
                } else {
                    u.tempGroups.put(grp, System.currentTimeMillis() + ms);
                }
            }
            case 14 -> { PermUser u = resolveUser(a); if (u == null) return "Joueur inconnu."; u.nodes.put(b, Boolean.TRUE); }
            case 15 -> { PermUser u = resolveUser(a); if (u == null) return "Joueur inconnu."; u.nodes.remove(b); }
            default -> { return null; }
        }
        dirty = true;
        save();
        return null;
    }

    private static boolean wouldCycle(String group, String newParent) {
        // newParent hérite-t-il déjà (transitivement) de group ?
        java.util.Deque<String> stack = new java.util.ArrayDeque<>();
        stack.push(newParent);
        java.util.Set<String> seen = new java.util.HashSet<>();
        while (!stack.isEmpty()) {
            String cur = stack.pop();
            if (cur.equals(group)) return true;
            if (!seen.add(cur)) continue;
            PermGroup g = GROUPS.get(cur);
            if (g != null) for (String p : g.parents) stack.push(p);
        }
        return false;
    }

    private static PermGroup need(String name) { return GROUPS.get(name.toLowerCase()); }

    /** résout un joueur par pseudo (en ligne, données existantes, ou usercache). */
    private static PermUser resolveUser(String name) {
        if (name.isEmpty()) return null;
        if (server != null) {
            ServerPlayerEntity pl = server.getPlayerManager().getPlayer(name);
            if (pl != null) return user(pl.getUuid(), pl.getGameProfile().getName());
        }
        for (PermUser u : USERS.values()) if (u.name.equalsIgnoreCase(name)) return u;
        if (server != null && server.getUserCache() != null) {
            var opt = server.getUserCache().findByName(name);
            if (opt.isPresent()) return user(opt.get().getId(), opt.get().getName());
        }
        return null;
    }

    // ── API BOUTIQUE PREMIUM (PremiumShop) ─────────────────────────────
    /** état d'un joueur vis-à-vis d'un grade : 0 = aucun, 1 = temporaire actif,
     *  2 = permanent. Lecture seule, aucune création d'entrée. */
    public static int groupState(UUID id, String group) {
        PermUser u = USERS.get(id);
        if (u == null) return 0;
        String g = group.toLowerCase();
        // possession littérale OU un groupe permanent qui hérite (direct/transitif)
        // de `g` (ex. vip_plus hérite de vip) : compte comme déjà possédé, sinon
        // un joueur VIP+ permanent pourrait racheter VIP sans aucun gain.
        for (String owned : u.groups) if (owned.equals(g) || inheritsFrom(owned, g)) return 2;
        Long exp = u.tempGroups.get(g);
        return exp != null && exp > System.currentTimeMillis() ? 1 : 0;
    }

    /** {@code child} hérite-t-il (directement ou transitivement) de {@code ancestor} ? */
    private static boolean inheritsFrom(String child, String ancestor) {
        java.util.Deque<String> stack = new java.util.ArrayDeque<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        stack.push(child);
        while (!stack.isEmpty()) {
            String cur = stack.pop();
            if (!seen.add(cur)) continue;
            PermGroup pg = GROUPS.get(cur);
            if (pg == null) continue;
            for (String p : pg.parents) {
                if (p.equals(ancestor)) return true;
                stack.push(p);
            }
        }
        return false;
    }

    /** expiration (epoch ms) du grade temporaire, 0 si absent. */
    public static long tempGroupExpiry(UUID id, String group) {
        PermUser u = USERS.get(id);
        if (u == null) return 0;
        Long exp = u.tempGroups.get(group.toLowerCase());
        return exp == null ? 0 : exp;
    }

    /**
     * ACHAT BOUTIQUE : accorde un grade acheté en CoinZ. {@code durationMs <= 0}
     * = PERMANENT (op 11, purge aussi un éventuel temporaire du même grade) ;
     * sinon temporaire qui PROLONGE à partir de {@code max(maintenant, expiry
     * actuelle)} — contrairement à l'op 13 de {@link #apply} qui ÉCRASE (chemin
     * séparé exprès : l'existant ne bouge pas). Renvoie null si OK, sinon
     * l'erreur lisible.
     */
    /** {@code group} fait-il partie des pavillons vendus en boutique (founder/vip/
     *  vip_plus) ? Dérivé de {@link PremiumShop#OFFERS} — pas de noms recodés en dur. */
    private static boolean isShopGroup(String group) {
        for (PremiumShop.Offer o : PremiumShop.OFFERS) if (o.group().equalsIgnoreCase(group)) return true;
        return false;
    }

    public static synchronized String shopGrant(String player, String group, long durationMs) {
        PermUser u = resolveUser(player == null ? "" : player.trim());
        if (u == null) return "Joueur inconnu.";
        String g = group.toLowerCase();
        if (!GROUPS.containsKey(g)) return "Groupe introuvable.";
        if (durationMs <= 0) {
            u.groups.add(g);
            u.tempGroups.remove(g);   // le permanent absorbe le temporaire
        } else {
            if (u.groups.contains(g)) return "Grade déjà permanent.";
            long now = System.currentTimeMillis();
            long base = Math.max(now, u.tempGroups.getOrDefault(g, 0L));
            u.tempGroups.put(g, base + durationMs);
        }
        dirty = true;
        save();
        return null;
    }

    /** "30d","12h","90m","45s","2w" → millisecondes (0 si invalide). */
    public static long parseDuration(String s) {
        if (s == null || s.isEmpty()) return 0;
        try {
            char unit = s.charAt(s.length() - 1);
            long n = Long.parseLong(s.substring(0, s.length() - 1).trim());
            return switch (Character.toLowerCase(unit)) {
                case 's' -> n * 1000L;
                case 'm' -> n * 60_000L;
                case 'h' -> n * 3_600_000L;
                case 'd' -> n * 86_400_000L;
                case 'w' -> n * 604_800_000L;
                default -> 0;
            };
        } catch (NumberFormatException e) { return 0; }
    }

    /** durée restante lisible d'un temporaire (ms → "3j 4h"). */
    public static String humanRemaining(long expiryMs) {
        long d = (expiryMs - System.currentTimeMillis()) / 1000L;
        if (d <= 0) return "expiré";
        if (d < 3600) return (d / 60) + "m";
        if (d < 86400) return (d / 3600) + "h " + ((d % 3600) / 60) + "m";
        return (d / 86400) + "j " + ((d % 86400) / 3600) + "h";
    }

    // ── réseau de l'écran ──────────────────────────────────────────────
    private static void handle(ServerPlayerEntity pl, byte op, String arg, String arg2) {
        if (pl == null) return;
        if (!has(pl, PermNodes.PERMS_MANAGE)) {
            pl.sendMessage(Text.literal("§c⚓ Tu n'as pas la permission de gérer les grades."), true);
            return;
        }
        if (op == 16 || op == 0) { sendUi(pl, op == 16); return; }
        String err = apply(op, arg, arg2);
        if (err != null) pl.sendMessage(Text.literal("§c⚓ " + err), true);
        sendUi(pl, false);
    }

    public static void sendUi(ServerPlayerEntity pl, boolean open) {
        List<PermsUiPayload.Group> gs = new ArrayList<>();
        List<PermGroup> sorted = new ArrayList<>(GROUPS.values());
        sorted.sort(Comparator.comparingInt(g -> -g.weight));
        for (PermGroup g : sorted) {
            StringBuilder nodes = new StringBuilder();
            for (var e : g.nodes.entrySet()) {
                if (nodes.length() > 0) nodes.append(';');
                nodes.append(e.getValue() ? "" : "-").append(e.getKey());
            }
            gs.add(new PermsUiPayload.Group(g.name, g.prefix, g.weight, g.isDefault,
                    String.join(",", g.parents), nodes.toString()));
        }

        List<PermsUiPayload.Player> ps = new ArrayList<>();
        java.util.LinkedHashMap<UUID, String> known = new java.util.LinkedHashMap<>();
        if (server != null) for (ServerPlayerEntity o : server.getPlayerManager().getPlayerList())
            known.put(o.getUuid(), o.getGameProfile().getName());
        for (PermUser u : USERS.values()) known.putIfAbsent(u.id, u.name);
        long now = System.currentTimeMillis();
        for (var e : known.entrySet()) {
            PermUser u = USERS.get(e.getKey());
            String groups = u == null || u.groups.isEmpty()
                    ? (defaultGroup() != null ? defaultGroup().name : "") : String.join(",", u.groups);
            StringBuilder temp = new StringBuilder();
            if (u != null) for (var t : u.tempGroups.entrySet()) {
                if (t.getValue() <= now) continue;
                if (temp.length() > 0) temp.append(", ");
                temp.append(t.getKey()).append(" (").append(humanRemaining(t.getValue())).append(')');
            }
            ps.add(new PermsUiPayload.Player(e.getValue(), groups, temp.toString()));
        }
        ServerPlayNetworking.send(pl, new PermsUiPayload(open, gs, ps));
    }

    // ── commandes /perm (miroir des mutations) & /perms (UI) ───────────
    private static void registerCommands() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> {
            dispatcher.register(literal("perms").requires(req(PermNodes.PERMS_MANAGE))
                    .executes(ctx -> { ServerPlayerEntity pl = ctx.getSource().getPlayer();
                        if (pl == null) return 0; sendUi(pl, true); return 1; }));

            var root = literal("perm").requires(req(PermNodes.PERMS_MANAGE));

            // ── groupes ──
            root.then(literal("create").then(argument("groupe", StringArgumentType.word())
                    .executes(ctx -> run(ctx.getSource(), (byte) 1, str(ctx, "groupe"), ""))));
            root.then(literal("delete").then(argument("groupe", StringArgumentType.word()).suggests(gg.echelon.harbor.game.Suggest.GROUPS)
                    .executes(ctx -> run(ctx.getSource(), (byte) 2, str(ctx, "groupe"), ""))));
            root.then(literal("list").executes(ctx -> listGroups(ctx.getSource())));
            root.then(literal("setprefix").then(argument("groupe", StringArgumentType.word()).suggests(gg.echelon.harbor.game.Suggest.GROUPS)
                    .then(argument("prefixe", StringArgumentType.greedyString())
                            .executes(ctx -> run(ctx.getSource(), (byte) 3, str(ctx, "groupe"), str(ctx, "prefixe"))))));
            root.then(literal("setweight").then(argument("groupe", StringArgumentType.word()).suggests(gg.echelon.harbor.game.Suggest.GROUPS)
                    .then(argument("poids", IntegerArgumentType.integer(0, 100000))
                            .executes(ctx -> run(ctx.getSource(), (byte) 4, str(ctx, "groupe"),
                                    String.valueOf(IntegerArgumentType.getInteger(ctx, "poids")))))));
            root.then(literal("parent").then(argument("groupe", StringArgumentType.word()).suggests(gg.echelon.harbor.game.Suggest.GROUPS)
                    .then(literal("add").then(argument("parent", StringArgumentType.word()).suggests(gg.echelon.harbor.game.Suggest.GROUPS)
                            .executes(ctx -> run(ctx.getSource(), (byte) 5, str(ctx, "groupe"), str(ctx, "parent")))))
                    .then(literal("remove").then(argument("parent", StringArgumentType.word()).suggests(gg.echelon.harbor.game.Suggest.GROUPS)
                            .executes(ctx -> run(ctx.getSource(), (byte) 6, str(ctx, "groupe"), str(ctx, "parent")))))));
            root.then(literal("perm").then(argument("groupe", StringArgumentType.word()).suggests(gg.echelon.harbor.game.Suggest.GROUPS)
                    .then(literal("set").then(argument("noeud", StringArgumentType.string())
                            .executes(ctx -> run(ctx.getSource(), (byte) 7, str(ctx, "groupe"), str(ctx, "noeud")))))
                    .then(literal("deny").then(argument("noeud", StringArgumentType.string())
                            .executes(ctx -> run(ctx.getSource(), (byte) 9, str(ctx, "groupe"), str(ctx, "noeud")))))
                    .then(literal("unset").then(argument("noeud", StringArgumentType.string())
                            .executes(ctx -> run(ctx.getSource(), (byte) 8, str(ctx, "groupe"), str(ctx, "noeud")))))));

            // ── joueurs ──
            root.then(literal("user").then(argument("joueur", StringArgumentType.word()).suggests(gg.echelon.harbor.game.Suggest.PLAYERS)
                    .then(literal("info").executes(ctx -> userInfo(ctx.getSource(), str(ctx, "joueur"))))
                    .then(literal("group")
                            .then(literal("set").then(argument("groupe", StringArgumentType.word()).suggests(gg.echelon.harbor.game.Suggest.GROUPS)
                                    .executes(ctx -> run(ctx.getSource(), (byte) 10, str(ctx, "joueur"), str(ctx, "groupe")))))
                            .then(literal("add").then(argument("groupe", StringArgumentType.word()).suggests(gg.echelon.harbor.game.Suggest.GROUPS)
                                    .executes(ctx -> run(ctx.getSource(), (byte) 11, str(ctx, "joueur"), str(ctx, "groupe")))))
                            .then(literal("remove").then(argument("groupe", StringArgumentType.word()).suggests(gg.echelon.harbor.game.Suggest.GROUPS)
                                    .executes(ctx -> run(ctx.getSource(), (byte) 12, str(ctx, "joueur"), str(ctx, "groupe"))))))
                    .then(literal("settemp").then(argument("groupe", StringArgumentType.word()).suggests(gg.echelon.harbor.game.Suggest.GROUPS)
                            .then(argument("duree", StringArgumentType.word())
                                    .executes(ctx -> run(ctx.getSource(), (byte) 13, str(ctx, "joueur"),
                                            str(ctx, "groupe") + "|" + str(ctx, "duree"))))))
                    .then(literal("perm")
                            .then(literal("set").then(argument("noeud", StringArgumentType.string())
                                    .executes(ctx -> run(ctx.getSource(), (byte) 14, str(ctx, "joueur"), str(ctx, "noeud")))))
                            .then(literal("unset").then(argument("noeud", StringArgumentType.string())
                                    .executes(ctx -> run(ctx.getSource(), (byte) 15, str(ctx, "joueur"), str(ctx, "noeud"))))))));

            dispatcher.register(root);
        });
    }

    private static String str(com.mojang.brigadier.context.CommandContext<ServerCommandSource> ctx, String n) {
        return StringArgumentType.getString(ctx, n);
    }

    private static int run(ServerCommandSource src, byte op, String arg, String arg2) {
        String err = apply(op, arg, arg2);
        if (err != null) { src.sendError(Text.literal(err)); return 0; }
        src.sendFeedback(() -> Text.literal("§a⚓ Fait."), false);
        return 1;
    }

    private static int listGroups(ServerCommandSource src) {
        List<PermGroup> sorted = new ArrayList<>(GROUPS.values());
        sorted.sort(Comparator.comparingInt(g -> -g.weight));
        for (PermGroup g : sorted) {
            src.sendFeedback(() -> Text.literal("§b" + g.name + " §7(poids " + g.weight + ")"
                    + (g.isDefault ? " §a[défaut]" : "")
                    + (g.parents.isEmpty() ? "" : " §8⇐ " + String.join(", ", g.parents))
                    + (g.prefix.isEmpty() ? "" : " §7préfixe: " + g.prefix)), false);
        }
        return sorted.size();
    }

    private static int userInfo(ServerCommandSource src, String name) {
        PermUser u = resolveUser(name);
        if (u == null) { src.sendError(Text.literal("Joueur inconnu.")); return 0; }
        src.sendFeedback(() -> Text.literal("§b" + u.name + " §7— groupes: §f"
                + (u.groups.isEmpty() ? (defaultGroup() != null ? defaultGroup().name + " (défaut)" : "aucun")
                : String.join(", ", u.groups))), false);
        long now = System.currentTimeMillis();
        for (var e : u.tempGroups.entrySet()) if (e.getValue() > now)
            src.sendFeedback(() -> Text.literal("§7  ⏳ temp §e" + e.getKey() + " §7reste "
                    + humanRemaining(e.getValue())), false);
        if (!u.nodes.isEmpty())
            src.sendFeedback(() -> Text.literal("§7  nœuds: §f" + u.nodes), false);
        return 1;
    }

    // ── persistance JSON ───────────────────────────────────────────────
    private static Path file() { return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_perms.json"); }

    private static void save() {
        if (server == null) return;
        JsonObject root = new JsonObject();
        JsonArray gArr = new JsonArray();
        for (PermGroup g : GROUPS.values()) {
            JsonObject o = new JsonObject();
            o.addProperty("name", g.name);
            o.addProperty("prefix", g.prefix);
            o.addProperty("weight", g.weight);
            o.addProperty("default", g.isDefault);
            JsonArray par = new JsonArray(); g.parents.forEach(par::add); o.add("parents", par);
            JsonObject nds = new JsonObject(); g.nodes.forEach(nds::addProperty); o.add("nodes", nds);
            gArr.add(o);
        }
        root.add("groups", gArr);
        JsonArray uArr = new JsonArray();
        for (PermUser u : USERS.values()) {
            if (u.isEmpty()) continue;
            JsonObject o = new JsonObject();
            o.addProperty("uuid", u.id.toString());
            o.addProperty("name", u.name);
            JsonArray grp = new JsonArray(); u.groups.forEach(grp::add); o.add("groups", grp);
            JsonObject nds = new JsonObject(); u.nodes.forEach(nds::addProperty); o.add("nodes", nds);
            JsonObject tg = new JsonObject(); u.tempGroups.forEach(tg::addProperty); o.add("tempGroups", tg);
            JsonObject tn = new JsonObject(); u.tempNodes.forEach(tn::addProperty); o.add("tempNodes", tn);
            uArr.add(o);
        }
        root.add("users", uArr);
        try {
            SafeIO.writeString(file(), GSON.toJson(root));
            dirty = false;
        } catch (Exception e) {
            Harbor.LOGGER.error("Sauvegarde permissions impossible", e);
        }
    }

    private static void load() {
        GROUPS.clear();
        USERS.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) { seedDefaults(); save(); return; }
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            // un grade OU un joueur illisible ne doit pas faire perdre TOUS les
            // autres — sans ça, une seule ligne corrompue réinitialise en mémoire
            // les permissions de tout le monde au prochain démarrage.
            if (root.has("groups")) {
                int idx = 0;
                for (var el : root.getAsJsonArray("groups")) {
                    idx++;
                    try {
                        JsonObject o = el.getAsJsonObject();
                        PermGroup g = new PermGroup(o.get("name").getAsString());
                        g.prefix = o.has("prefix") ? o.get("prefix").getAsString() : "";
                        g.weight = o.has("weight") ? o.get("weight").getAsInt() : 0;
                        g.isDefault = o.has("default") && o.get("default").getAsBoolean();
                        if (o.has("parents")) for (var p : o.getAsJsonArray("parents")) g.parents.add(p.getAsString());
                        if (o.has("nodes")) for (var e : o.getAsJsonObject("nodes").entrySet())
                            g.nodes.put(e.getKey(), e.getValue().getAsBoolean());
                        GROUPS.put(g.name, g);
                    } catch (Exception bad) {
                        Harbor.LOGGER.warn("Harbor — permissions : grade #{} illisible ignoré : {}", idx, bad.toString());
                    }
                }
            }
            if (GROUPS.isEmpty()) seedDefaults();
            if (root.has("users")) for (var el : root.getAsJsonArray("users")) {
                try {
                    JsonObject o = el.getAsJsonObject();
                    PermUser u = new PermUser(UUID.fromString(o.get("uuid").getAsString()),
                            o.has("name") ? o.get("name").getAsString() : "?");
                    if (o.has("groups")) for (var g : o.getAsJsonArray("groups")) u.groups.add(g.getAsString());
                    if (o.has("nodes")) for (var e : o.getAsJsonObject("nodes").entrySet())
                        u.nodes.put(e.getKey(), e.getValue().getAsBoolean());
                    if (o.has("tempGroups")) for (var e : o.getAsJsonObject("tempGroups").entrySet())
                        u.tempGroups.put(e.getKey(), e.getValue().getAsLong());
                    if (o.has("tempNodes")) for (var e : o.getAsJsonObject("tempNodes").entrySet())
                        u.tempNodes.put(e.getKey(), e.getValue().getAsLong());
                    u.pruneExpired(System.currentTimeMillis());
                    USERS.put(u.id, u);
                } catch (Exception bad) {
                    Harbor.LOGGER.warn("Harbor — permissions : joueur illisible ignoré : {}", bad.toString());
                }
            }
            // grades boutique : créés aussi sur un monde EXISTANT (seedDefaults ne
            // tourne qu'au premier lancement). APRÈS le parsing des users : save()
            // plus tôt écraserait le fichier avec une liste de joueurs vide.
            if (ensureShopGroups()) save();
            Harbor.LOGGER.info("Harbor — permissions chargées : {} grades, {} joueurs.", GROUPS.size(), USERS.size());
        } catch (Exception e) {
            Harbor.LOGGER.error("Chargement permissions impossible", e);
            if (GROUPS.isEmpty()) seedDefaults();
        }
    }

    /**
     * GRADES PAR DÉFAUT (premier lancement) : miroir des rangs pirates de
     * {@link Ranks} (poids et couleurs repris) + trois grades staff qui cumulent
     * les commandes modo par héritage. Modifiables ensuite en jeu.
     */
    private static void seedDefaults() {
        GROUPS.clear();
        Ranks.Rank[] r = Ranks.RANKS;
        // rangs pirates : le premier est le grade par défaut. Préfixe VIDE — le
        // badge de rang de Chat.java affiche déjà l'icône/couleur ; on évite le
        // doublon. Éditable ensuite (/perm setprefix <grade> <texte>).
        for (int i = 0; i < r.length; i++) {
            String key = slug(r[i].name());
            PermGroup g = new PermGroup(key, "", i * 10, i == 0);
            GROUPS.put(key, g);
        }
        // escalade douce : les hauts rangs cumulent quelques commandes de confort.
        PermGroup corsaire = GROUPS.get(slug("Corsaire"));
        if (corsaire != null) { corsaire.grant(PermNodes.HEAL).grant(PermNodes.FEED)
                .grant(PermNodes.FLY).grant(PermNodes.SPEED); }
        PermGroup legende = GROUPS.get(slug("Légende des Mers"));
        if (legende != null) { legende.inherit(slug("Corsaire"))
                .grant(PermNodes.GOD).grant(PermNodes.NIGHT).grant(PermNodes.METEO); }

        // ── staff ──
        PermGroup modo = new PermGroup("modo", "§8[§bModo§8]§r ", 1000, false);
        modo.grant(PermNodes.HEAL).grant(PermNodes.FEED).grant(PermNodes.GOD).grant(PermNodes.FLY)
                .grant(PermNodes.GAMEMODE).grant(PermNodes.INVSEE).grant(PermNodes.TP).grant(PermNodes.SPEED)
                .grant(PermNodes.GEL).grant(PermNodes.DISCRET).grant(PermNodes.ANNONCE)
                .grant(PermNodes.NIGHT).grant(PermNodes.METEO).grant(PermNodes.SEAEVENT)
                .grant(PermNodes.OCEANEVENT).grant(PermNodes.WARP_MANAGE).grant(PermNodes.KIT_BYPASS)
                .grant(PermNodes.BUILD_USE)
                // sanctions du modo : silence, expulsion, gel, avertissement,
                // nettoyage du chat, panneau staff & file de signalements (PAS le ban).
                .grant(PermNodes.MOD_STAFF).grant(PermNodes.MOD_MUTE).grant(PermNodes.MOD_KICK)
                .grant(PermNodes.MOD_FREEZE).grant(PermNodes.MOD_WARN).grant(PermNodes.MOD_CLEARCHAT)
                .grant(PermNodes.MOD_REPORTS);
        GROUPS.put("modo", modo);

        PermGroup admin = new PermGroup("admin", "§8[§cAdmin§8]§r ", 2000, false);
        admin.inherit("modo").grant(PermNodes.GIVE).grant(PermNodes.MORE).grant(PermNodes.REPAIR)
                .grant(PermNodes.ENCHANT).grant(PermNodes.WORLD).grant(PermNodes.CLANEVENT)
                .grant(PermNodes.PORTAL).grant(PermNodes.VOTEADMIN).grant(PermNodes.BUILD_ADMIN)
                .grant(PermNodes.KIT_MANAGE)   // gestion des kits (création/édition GUI)
                .grant(PermNodes.MOD_BAN);   // le ban est réservé à l'admin
        GROUPS.put("admin", admin);

        PermGroup fondateur = new PermGroup("fondateur", "§8[§6Fondateur§8]§r ", 3000, false);
        fondateur.inherit("admin").grant(PermNodes.ALL).grant(PermNodes.PERMS_MANAGE);
        GROUPS.put("fondateur", fondateur);

        ensureShopGroups();

        Harbor.LOGGER.info("Harbor — {} grades par défaut créés.", GROUPS.size());
    }

    /**
     * PAVILLONS BOUTIQUE (achetés en CoinZ via {@code PremiumShop}) : founder / vip / vip_plus.
     * Perks de CONFORT uniquement — kit dédié, commandes de confort, kits sans
     * cooldown pour le VIP+. AUCUN nœud de modération/admin. Créés s'ils
     * manquent (seed ET mondes existants) ; renvoie true si quelque chose a été créé.
     *
     * <p>Inclut aussi {@code tiktok} : grade PROMOTIONNEL temporaire (octroyé par
     * {@link gg.echelon.harbor.game.Votes} via un site {@code grantGroup} dans
     * {@code config/harbor-votes.json}, pas achetable). Poids VOLONTAIREMENT sous
     * founder : purement cosmétique, aucun perk, pour ne jamais dévaluer les
     * grades payants.</p>
     */
    private static boolean ensureShopGroups() {
        boolean changed = false;
        if (!GROUPS.containsKey("tiktok")) {
            PermGroup tiktok = new PermGroup("tiktok", "§8[§f♪ TikTok§8]§r ", 100, false);
            GROUPS.put("tiktok", tiktok);
            changed = true;
        }
        if (!GROUPS.containsKey("founder")) {
            // FOUNDER : soutien mensuel accessible (PremiumShop, 500 CoinZ / 30j).
            // Poids ENTRE le défaut (0) et vip (500). Avantages LÉGERS et non
            // pay2win : préfixe chat discret + kit purement symbolique (Kits).
            // AUCUN avantage de combat, aucun nœud staff. Distinct du grade
            // staff « fondateur » (poids 3000) — id volontairement différent.
            PermGroup founder = new PermGroup("founder", "§8[§7Founder§8]§r ", 250, false);
            founder.grant("harbor.kit.founder");    // kit symbolique dédié (Kits)
            GROUPS.put("founder", founder);
            changed = true;
        }
        if (!GROUPS.containsKey("vip")) {
            PermGroup vip = new PermGroup("vip", "§8[§dVIP§8]§r ", 500, false);
            vip.grant("harbor.kit.vip")             // kit premium dédié (Kits)
               .grant(PermNodes.COMFORT_BYPASS);    // /back /near /top /hat sans grade
            GROUPS.put("vip", vip);
            changed = true;
        }
        if (!GROUPS.containsKey("vip_plus")) {
            PermGroup vp = new PermGroup("vip_plus", "§8[§dVIP§5+§8]§r ", 600, false);
            vp.inherit("vip")
              .grant("harbor.kit.vip_plus")         // kit premium supérieur
              .grant(PermNodes.KIT_BYPASS);         // kits sans cooldown
            GROUPS.put("vip_plus", vp);
            changed = true;
        }
        if (changed) Harbor.LOGGER.info("Harbor — pavillons founder/vip/vip_plus/tiktok créés.");
        return changed;
    }

    private static String slug(String s) {
        return java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").toLowerCase().replaceAll("[^a-z0-9]+", "_").replaceAll("^_|_$", "");
    }

    /** RGB int → code couleur legacy le plus proche (préfixe chat). */
    private static String hex(int rgb) {
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
        String[] codes = {"0","1","2","3","4","5","6","7","8","9","a","b","c","d","e","f"};
        int[][] pal = {
                {0,0,0},{0,0,170},{0,170,0},{0,170,170},{170,0,0},{170,0,170},{255,170,0},{170,170,170},
                {85,85,85},{85,85,255},{85,255,85},{85,255,255},{255,85,85},{255,85,255},{255,255,85},{255,255,255}};
        int best = 15; long bd = Long.MAX_VALUE;
        for (int i = 0; i < pal.length; i++) {
            long d = (long)(r-pal[i][0])*(r-pal[i][0]) + (long)(g-pal[i][1])*(g-pal[i][1]) + (long)(b-pal[i][2])*(b-pal[i][2]);
            if (d < bd) { bd = d; best = i; }
        }
        return "§" + codes[best];
    }
}
