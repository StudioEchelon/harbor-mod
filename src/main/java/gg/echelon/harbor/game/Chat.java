package gg.echelon.harbor.game;

import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.ClickEvent;
import net.minecraft.text.HoverEvent;
import net.minecraft.text.MutableText;
import net.minecraft.text.Style;
import net.minecraft.text.Text;
import net.minecraft.text.TextColor;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;

/**
 * CHAT MODERNE à canaux : 🌐 GLOBAL / ⚔ CLAN / 📍 PROCHE (60 blocs).
 * /canal <global|clan|proche> pour basculer, ou préfixes rapides :
 * "!" force global, "@" force clan. Tag de clan cliquable, format épuré.
 */
public final class Chat {

    private static final Map<UUID, Integer> CHANNEL = new HashMap<>();   // 0 global, 1 clan, 2 proche, 3 mp
    private static final Map<UUID, UUID> LAST_MP = new HashMap<>();      // pour /r et le canal MP
    /** intervalles colorés reçus juste avant le prochain message de ce joueur. */
    private static final Map<UUID, int[]> PENDING_RUNS = new HashMap<>();
    private static final Map<UUID, Boolean> LAST_PERM = new HashMap<>();
    private static final net.minecraft.util.Identifier SMOOTH = net.minecraft.util.Identifier.of("harbor", "smooth");
    // Fontes MARQUEURS : rendu identique à smooth (mêmes providers), mais leur
    // identifiant sert au client à repérer sans ambiguïté le segment « rang »
    // (préfixe de grade + badge) et le segment « clan » pour les dessiner dans
    // une pilule SDF. Sans le mod, elles retombent sur la fonte par défaut : le
    // texte reste parfaitement lisible.
    private static final net.minecraft.util.Identifier PILL_RANK = net.minecraft.util.Identifier.of("harbor", "pill_rank");
    private static final net.minecraft.util.Identifier PILL_CLAN = net.minecraft.util.Identifier.of("harbor", "pill_clan");

    private static Style font(Style s) { return s.withFont(SMOOTH); }
    private static Style fontRank(Style s) { return s.withFont(PILL_RANK); }
    private static Style fontClan(Style s) { return s.withFont(PILL_CLAN); }

    private Chat() {}

    /** style de base du chat Harbor (font smooth) — pour les annonces système. */
    public static Style style(int rgb) { return font(Style.EMPTY).withColor(TextColor.fromRgb(rgb)); }

    /** annonce système stylée (votes, events…) diffusée à tout le serveur. */
    public static void broadcast(net.minecraft.server.MinecraftServer srv, Text msg) {
        srv.getPlayerManager().broadcast(msg, false);
    }

    /**
     * DIFFUSE un message GLOBAL au nom d'un faux joueur (bot) : format
     * strictement identique à celui d'un vrai joueur (canal 🌐, badge de rang,
     * pseudo cliquable). Utilisé par {@code Bots} pour les réponses canned.
     */
    public static void broadcastAsBot(net.minecraft.server.MinecraftServer srv,
                                      String botName, int rankIdx, String msg) {
        Ranks.Rank rank = Ranks.RANKS[Math.max(0, Math.min(Ranks.RANKS.length - 1, rankIdx))];
        MutableText badge = Text.literal(rank.icon() + " ‹" + rank.name() + "› ")
                .styled(st -> fontRank(st).withColor(TextColor.fromRgb(rank.color())));
        MutableText name = Text.literal(botName)
                .setStyle(font(Style.EMPTY).withColor(TextColor.fromRgb(0xE8F5EC))
                        .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                                Text.literal("§7Cliquer : message privé")))
                        .withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND,
                                "/mp " + botName + " ")));
        MutableText body = Text.literal(msg).styled(s -> font(s).withColor(TextColor.fromRgb(0xF2F7F4)));
        MutableText out = Text.literal("🌐 ").styled(s -> font(s).withColor(TextColor.fromRgb(0x54C8E6)))
                .append(badge)
                .append(name)
                .append(Text.literal(" ▸ ").styled(s -> font(s).withColor(TextColor.fromRgb(0x445E66))))
                .append(body);
        srv.getPlayerManager().broadcast(out, false);
    }

    public static void init() {
        net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry.playC2S().register(
                gg.echelon.harbor.network.ChatRunsPayload.ID, gg.echelon.harbor.network.ChatRunsPayload.CODEC);
        net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry.playS2C().register(
                gg.echelon.harbor.network.ChatPermPayload.ID, gg.echelon.harbor.network.ChatPermPayload.CODEC);
        net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry.playS2C().register(
                gg.echelon.harbor.network.ChatSpeakerPayload.ID, gg.echelon.harbor.network.ChatSpeakerPayload.CODEC);

        // SÉCURITÉ : les intervalles ne sont retenus QUE si le joueur a la permission.
        net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.registerGlobalReceiver(
                gg.echelon.harbor.network.ChatRunsPayload.ID, (payload, ctx) -> {
                    ServerPlayerEntity pl = ctx.player();
                    ctx.server().execute(() -> {
                        if (!canHexChat(pl)) { PENDING_RUNS.remove(pl.getUuid()); return; }
                        int[] runs = parseRuns(payload.runs());
                        if (runs.length == 0) PENDING_RUNS.remove(pl.getUuid());
                        else PENDING_RUNS.put(pl.getUuid(), runs);
                    });
                });

        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.JOIN.register(
                (handler, sender, srv) -> sendPerm(handler.player));

        // le rang peut monter en cours de session → on rafraîchit la permission
        Perf.tick("chat", srv -> {
            if (srv.getTicks() % 200 != 0) return;
            for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
                boolean can = canHexChat(pl);
                if (!Boolean.valueOf(can).equals(LAST_PERM.get(pl.getUuid()))) sendPerm(pl);
            }
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(literal("canal")
                        .then(argument("nom", StringArgumentType.word())
                                .executes(ctx -> {
                                    ServerPlayerEntity pl = ctx.getSource().getPlayer();
                                    if (pl == null) return 0;
                                    String n = StringArgumentType.getString(ctx, "nom").toLowerCase();
                                    int ch = switch (n) {
                                        case "clan" -> 1;
                                        case "proche", "local" -> 2;
                                        case "mp", "prive", "privé" -> 3;
                                        default -> 0;
                                    };
                                    CHANNEL.put(pl.getUuid(), ch);
                                    sendPerm(pl);
                                    Notify.action(pl, Text.literal("§7Canal actif : "
                                            + switch (ch) {
                                                case 1 -> "§b⚔ CLAN";
                                                case 2 -> "§e📍 PROCHE";
                                                case 3 -> "§d✉ MP";
                                                default -> "§a🌐 GLOBAL";
                                            }));
                                    if (ch == 3) {
                                        var to = target(pl);
                                        pl.sendMessage(to != null
                                                ? Text.literal("§7Tes messages partent à §f" + to.getGameProfile().getName())
                                                : Text.literal("§7Aucun interlocuteur — utilise §f/mp <joueur> <message>§7 une fois."), false);
                                    }
                                    return 1;
                                }))));

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> {
            dispatcher.register(literal("mp")
                    .then(argument("joueur", StringArgumentType.word()).suggests(Suggest.PLAYERS)
                            .then(argument("message", StringArgumentType.greedyString())
                                    .executes(ctx -> {
                                        ServerPlayerEntity from = ctx.getSource().getPlayer();
                                        if (from == null) return 0;
                                        var to = ctx.getSource().getServer().getPlayerManager()
                                                .getPlayer(StringArgumentType.getString(ctx, "joueur"));
                                        if (to == null) {
                                            Notify.action(from, Text.literal("§cJoueur introuvable."));
                                            return 0;
                                        }
                                        mp(from, to, StringArgumentType.getString(ctx, "message"));
                                        return 1;
                                    }))));
            dispatcher.register(literal("r")
                    .then(argument("message", StringArgumentType.greedyString())
                            .executes(ctx -> {
                                ServerPlayerEntity from = ctx.getSource().getPlayer();
                                if (from == null) return 0;
                                UUID lastId = LAST_MP.get(from.getUuid());
                                var to = lastId != null
                                        ? ctx.getSource().getServer().getPlayerManager().getPlayer(lastId) : null;
                                if (to == null) {
                                    Notify.action(from, Text.literal("§cPersonne à qui répondre."));
                                    return 0;
                                }
                                mp(from, to, StringArgumentType.getString(ctx, "message"));
                                return 1;
                            })));
            // alias familiers Essentials → même messagerie privée que /mp.
            for (String alias : new String[]{"msg", "tell", "w"}) {
                dispatcher.register(literal(alias)
                        .then(argument("joueur", StringArgumentType.word()).suggests(Suggest.PLAYERS)
                                .then(argument("message", StringArgumentType.greedyString())
                                        .executes(ctx -> {
                                            ServerPlayerEntity from = ctx.getSource().getPlayer();
                                            if (from == null) return 0;
                                            var to = ctx.getSource().getServer().getPlayerManager()
                                                    .getPlayer(StringArgumentType.getString(ctx, "joueur"));
                                            if (to == null) {
                                                Notify.action(from, Text.literal("§cJoueur introuvable."));
                                                return 0;
                                            }
                                            mp(from, to, StringArgumentType.getString(ctx, "message"));
                                            return 1;
                                        }))));
            }
        });

        ServerMessageEvents.ALLOW_CHAT_MESSAGE.register((message, sender, params) -> {
            // SANCTION : un joueur réduit au silence ne peut rien diffuser.
            if (Moderation.muteBlocks(sender)) return false;
            String raw = message.getContent().getString();
            // AUTO-MODÉRATION : filtre/anti-spam AVANT diffusion. null = bloqué ;
            // sinon on repart du texte (éventuellement nettoyé/censuré) renvoyé.
            String moderated = AutoMod.process(sender, raw);
            if (moderated == null) return false;   // message avalé par l'auto-mod
            boolean altered = !moderated.equals(raw);
            raw = moderated;
            int[] runs = PENDING_RUNS.remove(sender.getUuid());   // consommé une seule fois
            // le texte a changé de longueur → les intervalles de couleur ne sont
            // plus alignés : on les abandonne pour éviter tout décalage.
            if (altered) runs = null;
            int ch = CHANNEL.getOrDefault(sender.getUuid(), 0);
            int cut = 0;
            // "!" force GLOBAL. "@" force CLAN, mais SEULEMENT s'il n'est pas
            // collé à un pseudo : "@Bob salut" est une mention, pas un canal.
            boolean clanPrefix = raw.startsWith("@")
                    && (raw.length() == 1 || !Character.isLetterOrDigit(raw.charAt(1)));
            if (raw.startsWith("!") || clanPrefix) {
                ch = raw.charAt(0) == '!' ? 0 : 1;
                cut = 1;
                while (cut < raw.length() && Character.isWhitespace(raw.charAt(cut))) cut++;
                raw = raw.substring(cut);
                int end = raw.length();
                while (end > 0 && Character.isWhitespace(raw.charAt(end - 1))) end--;
                raw = raw.substring(0, end);
            }
            if (raw.isEmpty()) return false;
            route(sender, ch, raw, shift(runs, cut, raw.length()));
            return false;   // on remplace complètement le chat vanilla
        });
    }

    // ── COULEURS PAR INTERVALLE ──────────────────────────────────────────────

    /** "start:end:rgb;…" → tableau plat [s,e,rgb, s,e,rgb, …], trié et validé. */
    private static int[] parseRuns(String s) {
        if (s == null || s.isBlank()) return new int[0];
        String[] parts = s.split(";");
        int[] out = new int[Math.min(parts.length, 64) * 3];
        int n = 0;
        for (String p : parts) {
            if (n / 3 >= 64) break;
            String[] f = p.split(":");
            if (f.length != 3) continue;
            try {
                int a = Integer.parseInt(f[0]), b = Integer.parseInt(f[1]), c = Integer.parseInt(f[2]);
                if (a < 0 || b <= a) continue;
                out[n++] = a; out[n++] = b; out[n++] = c & 0xFFFFFF;
            } catch (NumberFormatException ignored) { }
        }
        return n == out.length ? out : java.util.Arrays.copyOf(out, n);
    }

    /** décale/clampe les intervalles après suppression d'un préfixe (!, @). */
    private static int[] shift(int[] runs, int cut, int len) {
        if (runs == null || runs.length == 0) return null;
        int[] out = new int[runs.length];
        int n = 0;
        for (int i = 0; i < runs.length; i += 3) {
            int a = Math.max(0, Math.min(len, runs[i] - cut));
            int b = Math.max(0, Math.min(len, runs[i + 1] - cut));
            if (b <= a) continue;
            out[n++] = a; out[n++] = b; out[n++] = runs[i + 2];
        }
        return n == 0 ? null : java.util.Arrays.copyOf(out, n);
    }

    /** jaune vif lisible sur le navy du chat : la mention @Pseudo, pour tous. */
    private static final int MENTION_RGB = 0xFFE24A;

    /** motif d'une mention : @ suivi d'un pseudo Minecraft (1-16 word chars). */
    private static final java.util.regex.Pattern MENTION =
            java.util.regex.Pattern.compile("@(\\w{1,16})");

    /**
     * Corps du message rendu en segments colorés. Priorité :
     * mention (@Pseudo) jaune > couleur choisie par le joueur (runs) > couleur de canal.
     * Les mentions valides (joueur en ligne) sont ajoutées à {@code mentioned}.
     * Robuste à tout chevauchement : peinture caractère par caractère puis fusion.
     */
    private static MutableText body(ServerPlayerEntity sender, String msg, int[] runs, int base,
                                    java.util.Set<ServerPlayerEntity> mentioned) {
        int len = msg.length();
        int[] col = new int[len];
        java.util.Arrays.fill(col, base);
        // 1) couleurs choisies par le joueur
        if (runs != null) {
            for (int i = 0; i + 2 < runs.length; i += 3) {
                int a = Math.max(0, runs[i]), b = Math.min(len, runs[i + 1]), c = runs[i + 2];
                for (int k = a; k < b; k++) col[k] = c;
            }
        }
        // 2) mentions @Pseudo → jaune (override) + collecte des cibles en ligne
        var mm = MENTION.matcher(msg);
        while (mm.find()) {
            String nick = mm.group(1);
            ServerPlayerEntity tgt = sender.getServer().getPlayerManager().getPlayer(nick);
            if (tgt == null) continue;              // pas un joueur en ligne : pas de surbrillance
            for (int k = mm.start(); k < mm.end(); k++) col[k] = MENTION_RGB;
            mentioned.add(tgt);
        }
        // 3) fusion des runs de couleur identique → Text minimal
        MutableText out = Text.empty().setStyle(font(Style.EMPTY));
        int i = 0;
        while (i < len) {
            int c = col[i];
            int j = i + 1;
            while (j < len && col[j] == c) j++;
            final String seg = msg.substring(i, j);
            final int rgb = c;
            out.append(Text.literal(seg).styled(s -> font(s).withColor(TextColor.fromRgb(rgb))));
            i = j;
        }
        return out;
    }

    /** notifie les joueurs mentionnés : contour du parleur s'il est proche. */
    private static void pingMentions(ServerPlayerEntity sender, java.util.Set<ServerPlayerEntity> mentioned) {
        for (ServerPlayerEntity tgt : mentioned) {
            if (tgt == sender) continue;
            // contour du parleur si mentionné à portée de vue
            if (tgt.getServerWorld() == sender.getServerWorld()
                    && tgt.squaredDistanceTo(sender) < 64 * 64) {
                net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(tgt,
                        new gg.echelon.harbor.network.ChatSpeakerPayload(sender.getUuid()));
            }
        }
    }

    /** contour du parleur pour tous les auditeurs proches (canal 📍). */
    private static void pingSpeaker(ServerPlayerEntity sender) {
        for (ServerPlayerEntity pl : sender.getServer().getPlayerManager().getPlayerList()) {
            if (pl == sender) continue;
            if (pl.getServerWorld() == sender.getServerWorld()
                    && pl.squaredDistanceTo(sender) < 60 * 60) {
                net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(pl,
                        new gg.echelon.harbor.network.ChatSpeakerPayload(sender.getUuid()));
            }
        }
    }

    private static void sendPerm(ServerPlayerEntity pl) {
        boolean can = canHexChat(pl);
        LAST_PERM.put(pl.getUuid(), can);
        net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(pl,
                new gg.echelon.harbor.network.ChatPermPayload(can));
    }

    /** dernier interlocuteur MP encore connecté, ou null. */
    private static ServerPlayerEntity target(ServerPlayerEntity pl) {
        UUID id = LAST_MP.get(pl.getUuid());
        return id == null ? null : pl.getServer().getPlayerManager().getPlayer(id);
    }

    private static void mp(ServerPlayerEntity from, ServerPlayerEntity to, String msg) {
        mp(from, to, msg, null);
    }

    /** message privé (canal ✉ MP côté client). Supporte couleurs + mentions. */
    private static void mp(ServerPlayerEntity from, ServerPlayerEntity to, String msg, int[] runs) {
        // MP refusés par le destinataire (sauf op qui passent outre)
        if (Social.mpDisabled(to.getUuid()) && !from.hasPermissionLevel(2)) {
            from.sendMessage(Text.literal("§7" + to.getGameProfile().getName()
                    + " a désactivé les MP (/msgtoggle)."), false);
            return;
        }
        LAST_MP.put(from.getUuid(), to.getUuid());
        LAST_MP.put(to.getUuid(), from.getUuid());
        var mentioned = new java.util.HashSet<ServerPlayerEntity>();
        MutableText m1 = Text.literal("✉ ").styled(s -> font(s).withColor(TextColor.fromRgb(0xC88AFF)))
                .append(Text.literal("Toi → " + Nicks.display(to))
                        .styled(s -> font(s).withColor(TextColor.fromRgb(0x9AB0C8))))
                .append(Text.literal(" ▸ ").styled(s -> font(s).withColor(TextColor.fromRgb(0x5A4E72))))
                .append(body(from, msg, runs, 0xEAE2FF, mentioned));
        MutableText m2 = Text.literal("✉ ").styled(s -> font(s).withColor(TextColor.fromRgb(0xC88AFF)))
                .append(Text.literal(Nicks.display(from) + " → Toi")
                        .styled(s -> font(s).withColor(TextColor.fromRgb(0x9AB0C8))
                                .withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, "/r "))))
                .append(Text.literal(" ▸ ").styled(s -> font(s).withColor(TextColor.fromRgb(0x5A4E72))))
                .append(body(from, msg, runs, 0xEAE2FF, mentioned));
        from.sendMessage(m1, false);
        // destinataire qui ignore l'expéditeur : le message a l'air parti mais n'arrive pas
        if (Social.ignores(to.getUuid(), from.getUuid())) return;
        to.sendMessage(m2, false);
        to.getWorld().playSound(null, to.getBlockPos(),
                net.minecraft.sound.SoundEvents.BLOCK_NOTE_BLOCK_CHIME.value(),
                net.minecraft.sound.SoundCategory.PLAYERS, 0.5f, 1.8f);
        pingMentions(from, mentioned);
    }

    private static final java.util.regex.Pattern HEX_PREFIX =
            java.util.regex.Pattern.compile("^#([0-9a-fA-F]{6})\\s+(.+)$", java.util.regex.Pattern.DOTALL);

    /** hex chat autorisé pour les OP (niveau 2+) et les 3 derniers rangs pirates. */
    private static boolean canHexChat(ServerPlayerEntity pl) {
        return pl.hasPermissionLevel(2) || Ranks.rankIdx(pl.getUuid()) >= Ranks.RANKS.length - 3;
    }

    private static void route(ServerPlayerEntity sender, int channel, String msg, int[] runs) {
        // SÉCURITÉ : un joueur sans permission ne colore JAMAIS (on ignore ses runs).
        if (!canHexChat(sender)) runs = null;

        // rétro-compat : #RRGGBB en tête colore tout le message (si autorisé).
        var hm = HEX_PREFIX.matcher(msg);
        if ((runs == null || runs.length == 0) && hm.matches() && canHexChat(sender)) {
            int c = Integer.parseInt(hm.group(1), 16);
            msg = hm.group(2);
            runs = new int[]{0, msg.length(), c};
        }
        final int[] fRuns = runs;
        final java.util.Set<ServerPlayerEntity> mentioned = new java.util.HashSet<>();

        // canal ✉ MP : le message part au dernier interlocuteur.
        if (channel == 3) {
            ServerPlayerEntity to = target(sender);
            if (to == null) {
                Notify.action(sender, Text.literal("§7Aucun interlocuteur MP — §f/mp <joueur> <message>§7."));
                return;
            }
            mp(sender, to, msg, fRuns);
            return;
        }

        Clans.Clan clan = Clans.of(sender.getUuid());
        var rank = Ranks.rank(sender.getUuid());
        // préfixe du grade (système de permissions) — s'affiche avant le badge de
        // rang. Change en direct quand on édite le préfixe du groupe.
        String gpfx = gg.echelon.harbor.game.perms.Perms.prefix(sender);
        // IDENTITÉ : « ▌GRADE ⚓ Pseudo ▸ message ».
        //
        // L'ancienne forme empilait DEUX encadrements — « ▏GRADE▏ » en menthe
        // puis « ⚓ ‹Corsaire› » — soit quatre signes de ponctuation avant même
        // le pseudo. À dix messages d'affilée, la ligne devenait illisible.
        //
        // Ici : une seule barre d'accent en tête (repère du bloc identité), le
        // grade dans SES couleurs (elles viennent de Perms, les tubes menthe se
        // battaient avec), et le rang réduit à son ICÔNE colorée. Le nom du
        // rang part au survol : il est identique sur toutes les lignes d'un
        // même joueur, donc le répéter coûte de la largeur sans rien apprendre.
        MutableText prefix = gpfx.isEmpty() ? Text.literal("")
                : Text.literal("▌").setStyle(fontRank(Style.EMPTY)
                        .withColor(TextColor.fromRgb(0x5AE68C)))
                    .append(Text.literal(gpfx + " ").setStyle(fontRank(Style.EMPTY)
                        .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                                Text.literal("§aGrade§7 — boutique / staff")))));
        MutableText badge = Text.literal(rank.icon() + " ")
                .styled(st -> fontRank(st).withColor(TextColor.fromRgb(rank.color()))
                        .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                                Text.literal("§7Rang pirate : §f" + rank.name()
                                        + "\n§8Progression : /rang"))));

        // tag de clan cliquable (hover = info)
        MutableText tag = Text.literal("");
        if (clan != null) {
            tag = Text.literal("[" + clan.tag() + "] ").setStyle(fontClan(Style.EMPTY)
                    .withColor(TextColor.fromRgb(0x5AE68C))
                    .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                            Text.literal("§b⚔ " + clan.name + "§7 — " + clan.points + " pts — "
                                    + clan.members.size() + " membres")))
                    .withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, "/clan classement")));
        }

        MutableText name = Text.literal(Nicks.display(sender))
                .setStyle(font(Style.EMPTY).withColor(TextColor.fromRgb(0xE8F5EC))
                        .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                                Text.literal("§7Cliquer : message privé")))
                        .withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND,
                                "/mp " + sender.getGameProfile().getName() + " ")));

        switch (channel) {
            case 1 -> {   // CLAN
                if (clan == null) {
                    Notify.action(sender, Text.literal("§cPas de clan — canal remis sur GLOBAL."));
                    CHANNEL.put(sender.getUuid(), 0);
                    route(sender, 0, msg, fRuns);
                    return;
                }
                MutableText out = Text.literal("⚔ ").styled(s -> font(s).withColor(TextColor.fromRgb(0x5AE68C)))
                        .append(prefix)
                        .append(badge)
                        .append(name.copy().styled(s -> font(s).withColor(TextColor.fromRgb(0x8FD8FF))))
                        .append(Text.literal(" ▸ ").styled(s -> font(s).withColor(TextColor.fromRgb(0x3E6E52))))
                        .append(body(sender, msg, fRuns, 0xCFF5DC, mentioned));
                Clans.broadcastToClan(clan, out);
                pingMentions(sender, mentioned);
            }
            case 2 -> {   // PROCHE
                MutableText out = Text.literal("📍 ").styled(s -> font(s).withColor(TextColor.fromRgb(0xFFD060)))
                        .append(prefix)
                        .append(badge)
                        .append(name)
                        .append(Text.literal(" ▸ ").styled(s -> font(s).withColor(TextColor.fromRgb(0x6E6142))))
                        .append(body(sender, msg, fRuns, 0xF0EAD8, mentioned));
                for (ServerPlayerEntity pl : sender.getServer().getPlayerManager().getPlayerList()) {
                    if (pl != sender && Social.ignores(pl.getUuid(), sender.getUuid())) continue;
                    if (pl.getServerWorld() == sender.getServerWorld()
                            && pl.squaredDistanceTo(sender) < 60 * 60) {
                        pl.sendMessage(out, false);
                    }
                }
                Emotes.chatBubble(sender, msg);
                pingSpeaker(sender);   // 📍 : contour du parleur pour les auditeurs proches
            }
            default -> {  // GLOBAL
                MutableText out = Text.literal("🌐 ").styled(s -> font(s).withColor(TextColor.fromRgb(0x54C8E6)))
                        .append(prefix)
                        .append(badge)
                        .append(tag)
                        .append(name)
                        .append(Text.literal(" ▸ ").styled(s -> font(s).withColor(TextColor.fromRgb(0x445E66))))
                        .append(body(sender, msg, fRuns, 0xF2F7F4, mentioned));
                for (ServerPlayerEntity pl : sender.getServer().getPlayerManager().getPlayerList()) {
                    if (pl != sender && Social.ignores(pl.getUuid(), sender.getUuid())) continue;
                    pl.sendMessage(out, false);
                }
                Emotes.chatBubble(sender, msg);   // pas en canal CLAN : privé
                pingMentions(sender, mentioned);
                Bots.onPlayerChat(sender, msg);   // les faux joueurs peuvent réagir
            }
        }
    }
}
