package gg.echelon.harbor.game;

import com.mojang.brigadier.arguments.StringArgumentType;
import gg.echelon.harbor.game.perms.PermNodes;
import gg.echelon.harbor.game.perms.Perms;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;

/**
 * AUTO-MODÉRATION du chat Harbor. Se branche sur le {@link Chat} (point unique
 * {@link #process}) et délègue TOUTES les sanctions au grand système
 * {@link Moderation} (mute/warn/ban auto) — il ne réimplémente rien.
 *
 * <p>Modules (activables à chaud via {@code /automod}) :
 * <ol>
 *   <li>ANTI-SPAM : &gt; {@link #SPAM_MAX} messages / {@link #SPAM_WINDOW_MS} ms
 *       → auto-mute ESCALADANT (60s → 5m → 30m).</li>
 *   <li>ANTI-DOUBLON : même message {@link #DUP_MAX}× d'affilée → bloqué + warn.</li>
 *   <li>ANTI-CAPS : &gt; {@link #CAPS_MIN_LEN} chars et &gt; 70 % de majuscules
 *       → repassé en minuscules (doux, message conservé).</li>
 *   <li>ANTI-FLOOD caractères : longue répétition d'un même caractère → nettoyée.</li>
 *   <li>FILTRE DE MOTS : {@link #BAD_WORDS} → censure {@code ***} + warn ;
 *       répétition ({@link #BADWORD_MUTE_AT}) → mute.</li>
 *   <li>ANTI-PUB : IP / URL / {@code discord.gg} → bloqué + warn (domaine
 *       {@code playechelon} en liste blanche).</li>
 *   <li>ESCALADE GLOBALE : {@link #ESCALATE_WARNS} warns auto sur
 *       {@link #ESCALATE_WINDOW_MS} → auto temp-ban {@link #ESCALATE_BAN_DUR}.</li>
 * </ol>
 *
 * <p>Le STAFF ({@link PermNodes#MOD_STAFF}) est EXEMPT de tous les modules.
 * Toute sanction auto notifie le staff via {@link Moderation} (« [AUTO] … »).
 */
public final class AutoMod {

    private AutoMod() {}

    // ════════════════════════════════════════════════════════════════════
    //  CONFIG — seuils & interrupteurs par module (éditables + /automod)
    // ════════════════════════════════════════════════════════════════════

    private static boolean master   = true;   // coupe-circuit général
    private static boolean spamOn    = true;
    private static boolean dupOn     = true;
    private static boolean capsOn    = true;
    private static boolean floodOn   = true;
    private static boolean filterOn  = true;
    private static boolean adOn      = true;   // anti-pub
    private static boolean escalateOn = true;

    // anti-spam : fenêtre glissante + paliers de mute
    private static final int  SPAM_MAX        = 5;         // messages max…
    private static final long SPAM_WINDOW_MS  = 3_000L;    // …par 3 secondes
    private static final String[] SPAM_MUTE_DURS = {"60s", "5m", "30m"};   // escalade

    // anti-doublon
    private static final int DUP_MAX = 3;                  // 3 fois d'affilée → bloqué

    // anti-caps
    private static final int    CAPS_MIN_LEN = 8;
    private static final double CAPS_RATIO   = 0.70;       // > 70 % de majuscules

    // anti-flood caractères : réduit toute répétition ≥ FLOOD_RUN+1 à FLOOD_RUN copies
    private static final int FLOOD_RUN = 3;

    // filtre de mots
    private static final int    BADWORD_MUTE_AT = 3;       // au 3e écart → mute
    private static final String BADWORD_MUTE_DUR = "10m";

    // escalade globale (warns auto → temp-ban)
    private static final int    ESCALATE_WARNS     = 3;
    private static final long   ESCALATE_WINDOW_MS = 10 * 60_000L;   // 10 min
    private static final String ESCALATE_BAN_DUR   = "1h";

    /**
     * LISTE D'INSULTES (FR/EN) — facilement éditable. Comparaison insensible à
     * la casse, sur mot entier ({@code \b…\b}). Ajoute/retire librement.
     */
    private static final String[] BAD_WORDS = {
            // français
            "connard", "connasse", "enculé", "encule", "salope", "pute", "putain",
            "batard", "bâtard", "pd", "tapette", "ntm", "fdp", "ta gueule", "tg",
            "merde", "bouffon", "abruti", "débile", "clochard",
            // anglais
            "fuck", "fucker", "fucking", "shit", "bitch", "asshole", "dick",
            "cunt", "bastard", "retard", "nigger", "faggot", "whore", "slut"
    };

    // ── regex ────────────────────────────────────────────────────────────
    private static final Pattern BAD_PATTERN =
            Pattern.compile("(?iu)\\b(" + String.join("|", escape(BAD_WORDS)) + ")\\b");
    private static final Pattern IP =
            Pattern.compile("\\b\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\b");
    private static final Pattern URL =
            Pattern.compile("(?i)\\b[\\w.-]+\\.(com|net|fr|gg|io|org|eu|tv|xyz)\\b");
    private static final Pattern DISCORD = Pattern.compile("(?i)discord\\.gg/");
    private static final Pattern FLOOD =
            Pattern.compile("(.)\\1{" + FLOOD_RUN + ",}", Pattern.DOTALL);
    /** URLs du domaine du serveur → tolérées (liste blanche). */
    private static final Pattern WHITELIST = Pattern.compile("(?i)\\b(www\\.)?playechelon\\.[a-z]{2,}\\b");

    // ── état par joueur (mémoire seule, suffisant) ─────────────────────────
    private static final class State {
        final Deque<Long> recent = new ArrayDeque<>();   // horodatage des messages (anti-spam)
        int spamStrikes = 0;                             // palier de mute atteint
        String lastMsg = "";                             // dernier message (anti-doublon)
        int dupCount = 0;
        int badStrikes = 0;                              // écarts de langage
        final Deque<Long> warnTimes = new ArrayDeque<>(); // warns auto (escalade globale)
    }
    private static final Map<java.util.UUID, State> STATE = new ConcurrentHashMap<>();

    public static void init() {
        registerCommand();
    }

    // ════════════════════════════════════════════════════════════════════
    //  POINT D'INTERCEPTION (appelé par Chat.java AVANT diffusion)
    // ════════════════════════════════════════════════════════════════════

    /**
     * Traite un message entrant. Renvoie :
     * <ul>
     *   <li>{@code null} → message BLOQUÉ (ne pas diffuser) ;</li>
     *   <li>une chaîne → message à diffuser (éventuellement nettoyé/censuré).</li>
     * </ul>
     */
    public static String process(ServerPlayerEntity player, String message) {
        if (!master || player == null || message == null) return message;
        // STAFF EXEMPT de tous les modules.
        if (Perms.has(player, PermNodes.MOD_STAFF)) return message;

        String name = player.getGameProfile().getName();
        State st = STATE.computeIfAbsent(player.getUuid(), k -> new State());
        long now = System.currentTimeMillis();
        String msg = message;

        // 1) ANTI-SPAM ─────────────────────────────────────────────────────
        if (spamOn) {
            st.recent.addLast(now);
            while (!st.recent.isEmpty() && now - st.recent.peekFirst() > SPAM_WINDOW_MS) st.recent.pollFirst();
            if (st.recent.size() > SPAM_MAX) {
                st.recent.clear();
                st.spamStrikes++;
                String dur = SPAM_MUTE_DURS[Math.min(st.spamStrikes - 1, SPAM_MUTE_DURS.length - 1)];
                Moderation.autoMute(name, dur, "spam (messages trop rapides)");
                return null;   // ce message aussi est avalé
            }
        }

        // 2) ANTI-DOUBLON ──────────────────────────────────────────────────
        if (dupOn) {
            if (msg.equalsIgnoreCase(st.lastMsg)) {
                st.dupCount++;
                if (st.dupCount >= DUP_MAX) {
                    warnGlobal(player, name, st, "message répété en boucle");
                    notify(player, "harbor.automod.blocked.dup");
                    return null;
                }
            } else {
                st.dupCount = 1;
                st.lastMsg = msg;
            }
        }

        // 3) ANTI-PUB ───────────────────────────────────────────────────────
        if (adOn) {
            String probe = WHITELIST.matcher(msg).replaceAll(" ");   // ignore le domaine du serveur
            if (IP.matcher(probe).find() || URL.matcher(probe).find() || DISCORD.matcher(probe).find()) {
                warnGlobal(player, name, st, "publicité / lien interdit");
                notify(player, "harbor.automod.blocked.ad");
                return null;
            }
        }

        // 4) FILTRE DE MOTS ─────────────────────────────────────────────────
        if (filterOn) {
            String censored = BAD_PATTERN.matcher(msg).replaceAll("***");
            if (!censored.equals(msg)) {
                msg = censored;
                st.badStrikes++;
                if (st.badStrikes >= BADWORD_MUTE_AT) {
                    st.badStrikes = 0;
                    Moderation.autoMute(name, BADWORD_MUTE_DUR, "propos insultants (répétés)");
                } else {
                    warnGlobal(player, name, st, "propos insultants");
                }
                notify(player, "harbor.automod.censored");
            }
        }

        // 5) ANTI-FLOOD caractères (nettoyage doux) ─────────────────────────
        if (floodOn) {
            String cleaned = FLOOD.matcher(msg).replaceAll(repeat(FLOOD_RUN));
            if (!cleaned.equals(msg)) msg = cleaned;
        }

        // 6) ANTI-CAPS (repassage en minuscules, doux) ──────────────────────
        if (capsOn && msg.length() > CAPS_MIN_LEN && tooManyCaps(msg)) {
            msg = msg.toLowerCase(Locale.ROOT);
        }

        return msg;
    }

    // ── helpers de logique ─────────────────────────────────────────────────

    /** avertit + alimente l'escalade globale ; temp-ban si trop de warns auto. */
    private static void warnGlobal(ServerPlayerEntity player, String name, State st, String reason) {
        Moderation.autoWarn(name, reason);
        if (!escalateOn) return;
        long now = System.currentTimeMillis();
        st.warnTimes.addLast(now);
        while (!st.warnTimes.isEmpty() && now - st.warnTimes.peekFirst() > ESCALATE_WINDOW_MS) st.warnTimes.pollFirst();
        if (st.warnTimes.size() >= ESCALATE_WARNS) {
            st.warnTimes.clear();
            Moderation.autoBan(name, ESCALATE_BAN_DUR, "trop d'avertissements automatiques");
        }
    }

    private static boolean tooManyCaps(String s) {
        int letters = 0, uppers = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isLetter(c)) { letters++; if (Character.isUpperCase(c)) uppers++; }
        }
        return letters > 0 && (double) uppers / letters > CAPS_RATIO;
    }

    /** message court en overlay (actionbar) pour le joueur — clé i18n client. */
    private static void notify(ServerPlayerEntity player, String key) {
        player.sendMessage(Text.translatable(key).setStyle(Chat.style(0xE0645A)), true);
    }

    private static String repeat(int n) {
        return "$1".repeat(n);   // "(.)\1{n,}" → n copies du groupe capturé
    }

    private static String[] escape(String[] words) {
        String[] out = new String[words.length];
        for (int i = 0; i < words.length; i++) out[i] = Pattern.quote(words[i]);
        return out;
    }

    // ════════════════════════════════════════════════════════════════════
    //  COMMANDE /automod (staff) — activer/désactiver un module à chaud
    // ════════════════════════════════════════════════════════════════════

    private static final String[] MODULES =
            {"master", "spam", "doublon", "caps", "flood", "filtre", "pub", "escalade"};

    private static void registerCommand() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(literal("automod").requires(Perms.req(PermNodes.MOD_STAFF))
                        .executes(ctx -> { status(ctx.getSource()); return 1; })
                        .then(argument("module", StringArgumentType.word())
                                .suggests((c, b) -> { for (String m : MODULES) b.suggest(m); return b.buildFuture(); })
                                .then(argument("etat", StringArgumentType.word())
                                        .suggests((c, b) -> { b.suggest("on"); b.suggest("off"); return b.buildFuture(); })
                                        .executes(ctx -> {
                                            String mod = StringArgumentType.getString(ctx, "module").toLowerCase(Locale.ROOT);
                                            String et = StringArgumentType.getString(ctx, "etat").toLowerCase(Locale.ROOT);
                                            boolean on = et.equals("on") || et.equals("true") || et.equals("1");
                                            if (!toggle(mod, on)) {
                                                ctx.getSource().sendError(Text.literal("Module inconnu. Options : "
                                                        + String.join(", ", MODULES)));
                                                return 0;
                                            }
                                            ctx.getSource().sendFeedback(() -> Text.literal("§a⚓ AutoMod « " + mod
                                                    + " » → " + (on ? "§aactivé" : "§cdésactivé")), true);
                                            return 1;
                                        })))));
    }

    /** applique l'état à un module ; false si le nom est inconnu. */
    private static boolean toggle(String module, boolean on) {
        switch (module) {
            case "master" -> master = on;
            case "spam" -> spamOn = on;
            case "doublon" -> dupOn = on;
            case "caps" -> capsOn = on;
            case "flood" -> floodOn = on;
            case "filtre" -> filterOn = on;
            case "pub" -> adOn = on;
            case "escalade" -> escalateOn = on;
            default -> { return false; }
        }
        return true;
    }

    private static void status(net.minecraft.server.command.ServerCommandSource src) {
        src.sendFeedback(() -> Text.literal("§b⚓ AutoMod — état des modules"), false);
        line(src, "master", master);
        line(src, "spam", spamOn);
        line(src, "doublon", dupOn);
        line(src, "caps", capsOn);
        line(src, "flood", floodOn);
        line(src, "filtre", filterOn);
        line(src, "pub", adOn);
        line(src, "escalade", escalateOn);
    }

    private static void line(net.minecraft.server.command.ServerCommandSource src, String name, boolean on) {
        src.sendFeedback(() -> Text.literal("§7 • " + name + " : " + (on ? "§aON" : "§cOFF")), false);
    }
}
