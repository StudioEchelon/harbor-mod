package gg.echelon.harbor.game;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.arguments.StringArgumentType;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.game.perms.PermNodes;
import gg.echelon.harbor.game.perms.Perms;
import gg.echelon.harbor.network.StaffActionPayload;
import gg.echelon.harbor.network.StaffUiPayload;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameMode;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;
import gg.echelon.harbor.util.SafeIO;

/**
 * GRAND SYSTÈME DE MODÉRATION Harbor — tout ce qu'il faut pour tenir un serveur
 * public, avec un panneau /staff en DA Harbor.
 *
 * <p>Sanctions couvertes : clearchat, mute/unmute (temp+perm, raison, hook du
 * {@link Chat}), kick, ban/unban (temp+perm+HORS-LIGNE, refus à la connexion),
 * freeze/unfreeze (immobilisation serveur chaque tick), warn (+historique).
 * Bonus historiques : vanish (/discret), file de signalements /report.
 *
 * <p>Aussi conservé de l'ancien outil d'équipage : /annonce.
 *
 * <p>SÉCURITÉ : le serveur revérifie TOUJOURS la permission ET la hiérarchie
 * (un staff ne peut sanctionner que quelqu'un de poids de grade STRICTEMENT
 * inférieur au sien, cf. {@link Perms#weight}). Raison obligatoire pour
 * ban/kick/mute/warn.
 *
 * <p>Persistance JSON dans le dossier du monde ({@code harbor_moderation.json})
 * + journal d'audit append-only ({@code harbor_admin.log}).
 */
public final class Moderation {

    /** PERF : un Gson reconstruit à chaque save() = fabriques d'adaptateurs + réflexion.
     *  save() est appelé depuis 16 sites, dont chaque action staff. */
    private static final com.google.gson.Gson GSON =
            new GsonBuilder().setPrettyPrinting().create();

    // ── état vivant ────────────────────────────────────────────────────
    private static final Set<UUID> FROZEN = new HashSet<>();
    private static final Map<UUID, Vec3d> FROZEN_AT = new HashMap<>();
    private static final Map<UUID, GameMode> STEALTH = new HashMap<>();

    // ── état persistant (clés = pseudo en minuscules, pour couvrir le hors-ligne) ──
    private record Sanction(String reason, String by, long start, long expiry) {   // expiry 0 = permanent
        boolean expired(long now) { return expiry != 0 && now >= expiry; }
    }
    private record Warn(String reason, String by, long time) {}
    /** un signalement joueur en attente de traitement par le staff. */
    private record Report(int id, long time, String reporter, String target, String reason) {}
    /** une ligne d'historique de sanction (récent en tête). */
    private record Entry(long time, String staff, String action, String target, String detail) {}

    private static final Map<String, Sanction> MUTES = new HashMap<>();
    private static final Map<String, Sanction> BANS = new HashMap<>();
    private static final Map<String, List<Warn>> WARNS = new HashMap<>();
    private static final List<Report> REPORTS = new ArrayList<>();
    private static final List<Entry> HISTORY = new ArrayList<>();
    private static int reportSeq = 1;

    private static final int HISTORY_CAP = 400;   // on ne garde que les dernières
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter SHORT = DateTimeFormatter.ofPattern("dd/MM HH:mm");
    private static MinecraftServer server;

    private Moderation() {}

    // accents DA (repris de Notices)
    private static final int GREEN = 0x5AE68C, TEAL = 0x54C8E6, GOLD = 0xFFD060,
            RED = 0xE0645A, LILAC = 0xC88AFF, ICE = 0x8FD8FF;

    public static void init() {
        PayloadTypeRegistry.playS2C().register(StaffUiPayload.ID, StaffUiPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(StaffActionPayload.ID, StaffActionPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(StaffActionPayload.ID,
                (payload, ctx) -> ctx.server().execute(() -> handle(ctx.player(), payload)));

        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> save());

        // REFUS À LA CONNEXION : un joueur banni (temp non expiré ou perm) est
        // déconnecté dès l'entrée, avec la raison et la date d'expiration.
        ServerPlayConnectionEvents.JOIN.register((handler, sender, srv) -> {
            String key = handler.player.getGameProfile().getName().toLowerCase(Locale.ROOT);
            Sanction b = BANS.get(key);
            if (b == null) return;
            if (b.expired(System.currentTimeMillis())) { BANS.remove(key); save(); return; }
            handler.disconnect(banScreen(b));
        });

        // TICK DE GEL : ne tourne que s'il existe au moins un joueur gelé.
        Perf.tick("moderation", srv -> {
            if (FROZEN.isEmpty()) return;
            for (UUID id : FROZEN) {
                ServerPlayerEntity pl = srv.getPlayerManager().getPlayer(id);
                if (pl == null) continue;
                Vec3d at = FROZEN_AT.get(id);
                if (at != null && pl.squaredDistanceTo(at) > 0.01) {
                    pl.teleport(pl.getServerWorld(), at.x, at.y, at.z, pl.getYaw(), pl.getPitch());
                    pl.setVelocity(Vec3d.ZERO);
                    pl.velocityModified = true;
                }
                if (srv.getTicks() % 40 == 0) {
                    pl.addStatusEffect(new StatusEffectInstance(StatusEffects.BLINDNESS, 80, 0, false, false));
                    pl.sendMessage(Text.literal("❄ Tu es gelé par l'équipage — reste connecté.")
                            .setStyle(Chat.style(ICE)), true);
                }
            }
        });

        registerCommands();
    }

    // ════════════════════════════════════════════════════════════════════
    //  API PUBLIQUE consommée ailleurs (Chat mute, gel)
    // ════════════════════════════════════════════════════════════════════

    /**
     * HOOK CHAT : le joueur est-il réduit au silence ? Si oui, envoie le message
     * « tu es réduit au silence jusqu'à X » et renvoie {@code true} (annuler
     * l'envoi). Purge au passage un mute expiré.
     */
    public static boolean muteBlocks(ServerPlayerEntity pl) {
        if (pl == null) return false;
        String key = pl.getGameProfile().getName().toLowerCase(Locale.ROOT);
        Sanction m = MUTES.get(key);
        if (m == null) return false;
        long now = System.currentTimeMillis();
        if (m.expired(now)) { MUTES.remove(key); save(); return false; }
        String until = m.expiry() == 0 ? "définitivement" : "jusqu'à " + fmt(m.expiry());
        pl.sendMessage(Text.literal("🔇 Tu es réduit au silence " + until + ".")
                .setStyle(Chat.style(RED)), false);
        if (!m.reason().isBlank())
            pl.sendMessage(Text.literal("   Raison : " + m.reason()).setStyle(Chat.style(0xC0A8B0)), false);
        return true;
    }

    public static boolean isFrozen(UUID id) { return FROZEN.contains(id); }

    // ════════════════════════════════════════════════════════════════════
    //  ACTIONS DE SANCTION (source unique : commandes ET panneau /staff)
    //  Chacune renvoie null si OK, sinon un message d'erreur (déjà lisible).
    // ════════════════════════════════════════════════════════════════════

    private static String key(String name) { return name.toLowerCase(Locale.ROOT); }

    /** vérifie la hiérarchie : le staff peut-il agir sur cette cible (par poids) ? */
    private static boolean outranks(ServerPlayerEntity staff, String targetName) {
        return Perms.weight(staff) > Perms.weightByName(targetName);
    }

    public static String mute(ServerPlayerEntity staff, String target, String durStr, String reason) {
        if (reason == null || reason.isBlank()) return "Raison obligatoire.";
        if (!outranks(staff, target)) return "Tu ne peux pas sanctionner ce joueur (grade ≥ au tien).";
        long dur = parseDur(durStr);
        if (dur < 0) return "Durée invalide (ex. 10m, 2h, 7d, perm).";
        long exp = dur == 0 ? 0 : System.currentTimeMillis() + dur;
        MUTES.put(key(target), new Sanction(reason, staff.getGameProfile().getName(), System.currentTimeMillis(), exp));
        save();
        ServerPlayerEntity t = online(target);
        if (t != null) {
            t.sendMessage(Text.literal("🔇 Tu es réduit au silence "
                    + (exp == 0 ? "définitivement" : "jusqu'à " + fmt(exp)) + ".").setStyle(Chat.style(RED)), false);
            t.sendMessage(Text.literal("   Raison : " + reason).setStyle(Chat.style(0xC0A8B0)), false);
        }
        record(staff, "mute", target, (exp == 0 ? "perm" : durStr) + " · " + reason);
        alert("🔇", staff, "a réduit au silence", target, reason);
        return null;
    }

    public static String unmute(ServerPlayerEntity staff, String target) {
        if (MUTES.remove(key(target)) == null) return "Ce joueur n'est pas muet.";
        save();
        ServerPlayerEntity t = online(target);
        if (t != null) t.sendMessage(Text.literal("🔊 Tu peux de nouveau parler.").setStyle(Chat.style(GREEN)), false);
        record(staff, "unmute", target, "");
        alert("🔊", staff, "a rendu la parole à", target, "");
        return null;
    }

    public static String kick(ServerPlayerEntity staff, String target, String reason) {
        if (reason == null || reason.isBlank()) return "Raison obligatoire.";
        ServerPlayerEntity t = online(target);
        if (t == null) return "Joueur introuvable (hors-ligne).";
        if (!outranks(staff, target)) return "Tu ne peux pas sanctionner ce joueur (grade ≥ au tien).";
        t.networkHandler.disconnect(Text.literal("§c⚓ Tu as été expulsé\n\n§f" + reason
                + "\n\n§7par " + staff.getGameProfile().getName()));
        record(staff, "kick", target, reason);
        alert("👢", staff, "a expulsé", target, reason);
        return null;
    }

    public static String ban(ServerPlayerEntity staff, String target, String durStr, String reason) {
        if (reason == null || reason.isBlank()) return "Raison obligatoire.";
        if (!outranks(staff, target)) return "Tu ne peux pas sanctionner ce joueur (grade ≥ au tien).";
        long dur = parseDur(durStr);
        if (dur < 0) return "Durée invalide (ex. 1d, 7d, 30d, perm).";
        long exp = dur == 0 ? 0 : System.currentTimeMillis() + dur;
        Sanction b = new Sanction(reason, staff.getGameProfile().getName(), System.currentTimeMillis(), exp);
        BANS.put(key(target), b);
        save();
        ServerPlayerEntity t = online(target);   // ban par pseudo même hors-ligne
        if (t != null) t.networkHandler.disconnect(banScreen(b));
        record(staff, "ban", target, (exp == 0 ? "perm" : durStr) + " · " + reason);
        alert("🔨", staff, "a banni", target, reason);
        return null;
    }

    public static String unban(ServerPlayerEntity staff, String target) {
        if (BANS.remove(key(target)) == null) return "Ce joueur n'est pas banni.";
        save();
        record(staff, "unban", target, "");
        alert("♻", staff, "a débanni", target, "");
        return null;
    }

    public static String warn(ServerPlayerEntity staff, String target, String reason) {
        if (reason == null || reason.isBlank()) return "Raison obligatoire.";
        if (!outranks(staff, target)) return "Tu ne peux pas sanctionner ce joueur (grade ≥ au tien).";
        WARNS.computeIfAbsent(key(target), k -> new ArrayList<>())
                .add(new Warn(reason, staff.getGameProfile().getName(), System.currentTimeMillis()));
        save();
        int count = WARNS.get(key(target)).size();
        ServerPlayerEntity t = online(target);
        if (t != null) {
            t.networkHandler.sendPacket(new net.minecraft.network.packet.s2c.play.TitleFadeS2CPacket(4, 40, 8));
            t.networkHandler.sendPacket(new net.minecraft.network.packet.s2c.play.SubtitleS2CPacket(
                    Text.literal(reason).setStyle(Chat.style(0xF0EAD8))));
            t.networkHandler.sendPacket(new net.minecraft.network.packet.s2c.play.TitleS2CPacket(
                    Text.literal("⚠ AVERTISSEMENT").setStyle(Chat.style(GOLD))));
            t.sendMessage(Text.literal("⚠ Avertissement (" + count + ") : " + reason).setStyle(Chat.style(GOLD)), false);
            t.getServerWorld().playSound(null, t.getBlockPos(), SoundEvents.BLOCK_NOTE_BLOCK_BASS.value(),
                    SoundCategory.PLAYERS, 0.8f, 0.7f);
        }
        record(staff, "warn", target, "#" + count + " · " + reason);
        alert("⚠", staff, "a averti", target, reason);
        return null;
    }

    // ════════════════════════════════════════════════════════════════════
    //  HOOKS AUTO-MODÉRATION ({@link AutoMod})
    //  Sanctions déclenchées par la machine (pas de staff humain, donc PAS de
    //  contrôle de hiérarchie) : on réutilise le MÊME stockage/journal/alertes
    //  que les sanctions manuelles ci-dessus. « auteur » = AUTO.
    // ════════════════════════════════════════════════════════════════════

    /** nombre d'avertissements enregistrés pour ce joueur (manuels + auto). */
    public static int warnCount(String target) {
        List<Warn> l = WARNS.get(key(target));
        return l == null ? 0 : l.size();
    }

    /** mute automatique : réutilise le stockage {@code MUTES} et le journal. */
    public static void autoMute(String target, String durStr, String reason) {
        long dur = parseDur(durStr);
        if (dur < 0) dur = 60_000L;   // garde-fou : 1 min par défaut
        long exp = dur == 0 ? 0 : System.currentTimeMillis() + dur;
        MUTES.put(key(target), new Sanction(reason, "AUTO", System.currentTimeMillis(), exp));
        save();
        ServerPlayerEntity t = online(target);
        if (t != null) {
            t.sendMessage(Text.literal("🔇 Tu es réduit au silence "
                    + (exp == 0 ? "définitivement" : "jusqu'à " + fmt(exp)) + ".").setStyle(Chat.style(RED)), false);
            t.sendMessage(Text.literal("   Raison : " + reason).setStyle(Chat.style(0xC0A8B0)), false);
        }
        recordAuto("mute", target, durStr + " · " + reason);
        autoAlert("🔇", "a réduit au silence " + durStr, target, reason);
    }

    /** avertissement automatique : réutilise le compteur {@code WARNS}. Renvoie le total. */
    public static int autoWarn(String target, String reason) {
        WARNS.computeIfAbsent(key(target), k -> new ArrayList<>())
                .add(new Warn(reason, "AUTO", System.currentTimeMillis()));
        save();
        int count = WARNS.get(key(target)).size();
        ServerPlayerEntity t = online(target);
        if (t != null) {
            t.sendMessage(Text.literal("⚠ Avertissement auto (" + count + ") : " + reason).setStyle(Chat.style(GOLD)), false);
            t.getServerWorld().playSound(null, t.getBlockPos(), SoundEvents.BLOCK_NOTE_BLOCK_BASS.value(),
                    SoundCategory.PLAYERS, 0.8f, 0.7f);
        }
        recordAuto("warn", target, "#" + count + " · " + reason);
        autoAlert("⚠", "a averti", target, reason);
        return count;
    }

    /** bannissement temporaire automatique : réutilise le stockage {@code BANS}. */
    public static void autoBan(String target, String durStr, String reason) {
        long dur = parseDur(durStr);
        if (dur < 0) dur = 3_600_000L;   // garde-fou : 1 h
        long exp = dur == 0 ? 0 : System.currentTimeMillis() + dur;
        Sanction b = new Sanction(reason, "AUTO", System.currentTimeMillis(), exp);
        BANS.put(key(target), b);
        save();
        ServerPlayerEntity t = online(target);
        if (t != null) t.networkHandler.disconnect(banScreen(b));
        recordAuto("ban", target, durStr + " · " + reason);
        autoAlert("🔨", "a banni " + durStr, target, reason);
    }

    /** entrée d'historique + journal disque pour une action automatique. */
    private static void recordAuto(String action, String target, String detail) {
        HISTORY.add(new Entry(System.currentTimeMillis(), "AUTO", action, target, detail));
        while (HISTORY.size() > HISTORY_CAP) HISTORY.remove(0);
        save();
        log("AUTO", action, target + (detail.isBlank() ? "" : " : " + detail));
    }

    /** alerte staff préfixée « [AUTO] » (cf. point 9 du cahier des charges). */
    private static void autoAlert(String icon, String verb, String target, String reason) {
        if (server == null) return;
        Text msg = Text.literal(icon + " ").setStyle(Chat.style(GOLD))
                .append(Text.literal("[AUTO] ").setStyle(Chat.style(LILAC)))
                .append(Text.literal(target).setStyle(Chat.style(RED)))
                .append(Text.literal(" — " + verb).setStyle(Chat.style(0xE8F5EC)))
                .append(reason == null || reason.isBlank() ? Text.literal("")
                        : Text.literal(" · " + reason).setStyle(Chat.style(0xC0C8D0)));
        toStaff(msg, null);
    }

    /** GEL : bascule l'immobilisation. Renvoie l'état résultant via le message. */
    public static String freeze(ServerPlayerEntity staff, String target, boolean wantFrozen) {
        ServerPlayerEntity t = online(target);
        if (t == null) return "Joueur introuvable (hors-ligne).";
        if (!outranks(staff, target)) return "Tu ne peux pas sanctionner ce joueur (grade ≥ au tien).";
        UUID id = t.getUuid();
        boolean already = FROZEN.contains(id);
        if (wantFrozen == already)
            return already ? "Ce joueur est déjà gelé." : "Ce joueur n'est pas gelé.";
        if (wantFrozen) {
            FROZEN.add(id);
            FROZEN_AT.put(id, t.getPos());
            t.getServerWorld().spawnParticles(ParticleTypes.SNOWFLAKE, t.getX(), t.getY() + 1, t.getZ(),
                    24, 0.4, 0.8, 0.4, 0.02);
            t.sendMessage(Text.literal("❄ Tu es gelé par l'équipage — reste connecté.").setStyle(Chat.style(ICE)), false);
        } else {
            FROZEN.remove(id);
            FROZEN_AT.remove(id);
            t.sendMessage(Text.literal("✔ Tu es libéré.").setStyle(Chat.style(GREEN)), false);
        }
        record(staff, wantFrozen ? "freeze" : "unfreeze", target, "");
        alert("❄", staff, wantFrozen ? "a gelé" : "a libéré", target, "");
        return null;
    }

    /** VIDER LE CHAT : pour tous, ou pour un seul joueur (envoi de lignes vides). */
    public static void clearChat(ServerPlayerEntity staff, String targetOrNull) {
        if (server == null) return;
        ServerPlayerEntity one = targetOrNull == null ? null : online(targetOrNull);
        List<ServerPlayerEntity> targets = one != null ? List.of(one)
                : server.getPlayerManager().getPlayerList();
        for (ServerPlayerEntity p : targets) {
            for (int i = 0; i < 100; i++) p.sendMessage(Text.literal(""), false);
            p.sendMessage(Text.literal("🧹 Le chat a été vidé par l'équipage.").setStyle(Chat.style(TEAL)), false);
        }
        record(staff, "clearchat", one != null ? one.getGameProfile().getName() : "*", "");
        alert("🧹", staff, "a vidé le chat de", one != null ? one.getGameProfile().getName() : "tous", "");
    }

    /** SIGNALEMENT : ouvert à tous. Empile un report + alerte le staff en ligne. */
    public static void report(ServerPlayerEntity from, String target, String reason) {
        REPORTS.add(new Report(reportSeq++, System.currentTimeMillis(),
                from.getGameProfile().getName(), target, reason));
        save();
        from.sendMessage(Text.literal("📨 Signalement envoyé à l'équipage. Merci.").setStyle(Chat.style(GREEN)), false);
        // alerte staff (message stylé cliquable vers /staff)
        Text msg = Text.literal("📨 ").setStyle(Chat.style(GOLD))
                .append(Text.literal(from.getGameProfile().getName()).setStyle(Chat.style(TEAL)))
                .append(Text.literal(" a signalé ").setStyle(Chat.style(0xE8F5EC)))
                .append(Text.literal(target).setStyle(Chat.style(RED)))
                .append(Text.literal(" : " + reason).setStyle(Chat.style(0xC0C8D0)));
        toStaff(msg, from);
    }

    // ════════════════════════════════════════════════════════════════════
    //  PANNEAU /staff (réseau)
    // ════════════════════════════════════════════════════════════════════

    private static void handle(ServerPlayerEntity pl, StaffActionPayload p) {
        if (pl == null) return;
        if (!Perms.has(pl, PermNodes.MOD_STAFF)) {
            pl.sendMessage(Text.literal("§c⚓ Tu n'as pas accès au panneau staff."), true);
            return;
        }
        String err = null;
        switch (p.op()) {
            case 0 -> { sendUi(pl, true); return; }   // ouvrir / rafraîchir
            case 1 -> err = require(pl, PermNodes.MOD_MUTE) ? mute(pl, p.target(), p.dur(), p.reason()) : denied();
            case 2 -> err = require(pl, PermNodes.MOD_MUTE) ? unmute(pl, p.target()) : denied();
            case 3 -> err = require(pl, PermNodes.MOD_KICK) ? kick(pl, p.target(), p.reason()) : denied();
            case 4 -> err = require(pl, PermNodes.MOD_BAN) ? ban(pl, p.target(), p.dur(), p.reason()) : denied();
            case 5 -> err = require(pl, PermNodes.MOD_BAN) ? unban(pl, p.target()) : denied();
            case 6 -> err = require(pl, PermNodes.MOD_FREEZE)
                    ? freeze(pl, p.target(), !FROZEN.contains(idOf(p.target()))) : denied();
            case 7 -> err = require(pl, PermNodes.MOD_WARN) ? warn(pl, p.target(), p.reason()) : denied();
            case 8 -> { if (require(pl, PermNodes.MOD_CLEARCHAT)) clearChat(pl, null); else err = denied(); }
            case 9 -> { if (require(pl, PermNodes.MOD_CLEARCHAT)) clearChat(pl, p.target()); else err = denied(); }
            case 10 -> {   // signalement traité
                if (require(pl, PermNodes.MOD_REPORTS)) { REPORTS.removeIf(r -> r.id() == p.id()); save(); }
                else err = denied();
            }
            case 11 -> {   // spectate : se téléporter à la cible en observation
                // SÉCURITÉ : se téléporter sur n'importe quel joueur est une
                // téléportation — elle doit porter son propre nœud, pas se
                // contenter de MOD_STAFF (sinon tout porteur du panneau peut se
                // rendre partout où un joueur se trouve).
                if (!require(pl, PermNodes.TP)) { err = denied(); break; }
                ServerPlayerEntity t = online(p.target());
                if (t == null) { err = "Joueur introuvable (hors-ligne)."; break; }
                if (!outranks(pl, p.target())) { err = "Tu ne peux pas observer ce joueur (grade ≥ au tien)."; break; }
                pl.changeGameMode(GameMode.SPECTATOR);
                pl.teleport(t.getServerWorld(), t.getX(), t.getY(), t.getZ(), t.getYaw(), t.getPitch());
            }
            default -> { }
        }
        if (err != null) pl.sendMessage(Text.literal("§c⚓ " + err), true);
        sendUi(pl, false);
    }

    private static boolean require(ServerPlayerEntity pl, String node) { return Perms.has(pl, node); }
    private static String denied() { return "Permission insuffisante pour cette action."; }

    private static UUID idOf(String name) {
        ServerPlayerEntity t = online(name);
        return t == null ? new UUID(0, 0) : t.getUuid();
    }

    /** masque des nœuds portés par ce staff — SERT UNIQUEMENT à griser les
     *  boutons côté client. Chaque action est revérifiée dans {@link #handle}. */
    private static int permMask(ServerPlayerEntity pl) {
        int m = 0;
        if (Perms.has(pl, PermNodes.MOD_REPORTS)) m |= StaffUiPayload.P_REPORTS;
        if (Perms.has(pl, PermNodes.MOD_MUTE)) m |= StaffUiPayload.P_MUTE;
        if (Perms.has(pl, PermNodes.MOD_KICK)) m |= StaffUiPayload.P_KICK;
        if (Perms.has(pl, PermNodes.MOD_BAN)) m |= StaffUiPayload.P_BAN;
        if (Perms.has(pl, PermNodes.MOD_FREEZE)) m |= StaffUiPayload.P_FREEZE;
        if (Perms.has(pl, PermNodes.MOD_WARN)) m |= StaffUiPayload.P_WARN;
        if (Perms.has(pl, PermNodes.MOD_CLEARCHAT)) m |= StaffUiPayload.P_CLEARCHAT;
        if (Perms.has(pl, PermNodes.TP)) m |= StaffUiPayload.P_TP;
        return m;
    }

    /** préfixe de grade débarrassé de ses codes § (le panneau a sa propre palette). */
    private static String rankLabel(ServerPlayerEntity pl) {
        String p = Perms.prefix(pl);
        if (p == null || p.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(p.length());
        for (int i = 0; i < p.length(); i++) {
            char c = p.charAt(i);
            if (c == '§' && i + 1 < p.length()) { i++; continue; }
            sb.append(c);
        }
        String s = sb.toString().trim();
        return s.length() > 20 ? s.substring(0, 20) : s;
    }

    /** Les sanctions sont indexées par pseudo EN MINUSCULES (pour couvrir le
     *  hors-ligne). Pour l'affichage on rétablit la casse réelle si le joueur est
     *  connecté ; sinon la clé fait l'affaire — {@code unmute}/{@code unban}
     *  reminuscule de toute façon. */
    private static String display(String lowerKey) {
        ServerPlayerEntity t = online(lowerKey);
        return t == null ? lowerKey : t.getGameProfile().getName();
    }

    /** état complet du panneau → client. */
    public static void sendUi(ServerPlayerEntity pl, boolean open) {
        long now = System.currentTimeMillis();
        List<StaffUiPayload.Player> players = new ArrayList<>();
        if (server != null) for (ServerPlayerEntity o : server.getPlayerManager().getPlayerList()) {
            String k = key(o.getGameProfile().getName());
            Sanction m = MUTES.get(k);
            boolean muted = m != null && !m.expired(now);
            String info = !muted ? "" : (m.expiry() == 0 ? "perm" : Perms.humanRemaining(m.expiry()));
            int w = WARNS.containsKey(k) ? WARNS.get(k).size() : 0;
            int ping = 0;
            try { ping = Math.max(0, o.networkHandler.getLatency()); } catch (Exception ignored) { }
            String world = o.getServerWorld().getRegistryKey().getValue().getPath();
            players.add(new StaffUiPayload.Player(o.getUuid(), o.getGameProfile().getName(),
                    rankLabel(o), ping, world, muted, FROZEN.contains(o.getUuid()), w, info));
        }
        players.sort((a, b) -> a.name().compareToIgnoreCase(b.name()));

        // SANCTIONS EN COURS : mutes + bans non expirés, expiration ABSOLUE
        // (le client fait s'écouler le compteur sans nouveau paquet).
        List<StaffUiPayload.Sanc> sancs = new ArrayList<>();
        for (var e : MUTES.entrySet()) {
            Sanction s = e.getValue();
            if (s.expired(now)) continue;
            sancs.add(new StaffUiPayload.Sanc("mute", display(e.getKey()), s.by(), s.reason(), s.expiry()));
        }
        for (var e : BANS.entrySet()) {
            Sanction s = e.getValue();
            if (s.expired(now)) continue;
            sancs.add(new StaffUiPayload.Sanc("ban", display(e.getKey()), s.by(), s.reason(), s.expiry()));
        }
        // permanents en tête, puis la fin la plus proche d'abord
        sancs.sort((a, b) -> {
            if ((a.expiry() == 0) != (b.expiry() == 0)) return a.expiry() == 0 ? -1 : 1;
            return Long.compare(a.expiry(), b.expiry());
        });

        List<StaffUiPayload.Hist> hist = new ArrayList<>();
        for (int i = HISTORY.size() - 1; i >= 0 && hist.size() < 80; i--) {
            Entry e = HISTORY.get(i);
            hist.add(new StaffUiPayload.Hist(
                    java.time.Instant.ofEpochMilli(e.time()).atZone(java.time.ZoneId.systemDefault()).format(SHORT),
                    e.staff(), e.action(), e.target(), e.detail()));
        }

        List<StaffUiPayload.Report> reps = new ArrayList<>();
        for (Report r : REPORTS)
            reps.add(new StaffUiPayload.Report(r.id(),
                    java.time.Instant.ofEpochMilli(r.time()).atZone(java.time.ZoneId.systemDefault()).format(SHORT),
                    r.reporter(), r.target(), r.reason()));

        // la file des signalements n'est LUE que par les porteurs du nœud : on
        // n'envoie même pas les données à qui n'y a pas droit.
        if (!Perms.has(pl, PermNodes.MOD_REPORTS)) reps.clear();

        ServerPlayNetworking.send(pl, new StaffUiPayload(open, permMask(pl), players, sancs, hist, reps));
    }

    // ════════════════════════════════════════════════════════════════════
    //  COMMANDES
    // ════════════════════════════════════════════════════════════════════

    private static void registerCommands() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> {

            // ── /annonce (conservé de l'outil d'équipage) ─────────────
            dispatcher.register(literal("annonce")
                    .requires(Perms.req(PermNodes.ANNONCE))
                    .then(argument("texte", StringArgumentType.greedyString())
                            .executes(ctx -> {
                                String msg = StringArgumentType.getString(ctx, "texte");
                                MinecraftServer srv = ctx.getSource().getServer();
                                for (ServerPlayerEntity p : srv.getPlayerManager().getPlayerList()) {
                                    p.networkHandler.sendPacket(new net.minecraft.network.packet.s2c.play
                                            .TitleFadeS2CPacket(6, 55, 12));
                                    p.networkHandler.sendPacket(new net.minecraft.network.packet.s2c.play
                                            .SubtitleS2CPacket(Text.literal(msg).setStyle(Chat.style(0xE8F5EC))));
                                    p.networkHandler.sendPacket(new net.minecraft.network.packet.s2c.play
                                            .TitleS2CPacket(Text.literal("⚓ ANNONCE").setStyle(Chat.style(GREEN))));
                                    p.getServerWorld().playSound(null, p.getBlockPos(),
                                            SoundEvents.BLOCK_NOTE_BLOCK_BELL.value(),
                                            SoundCategory.PLAYERS, 0.6f, 1.2f);
                                }
                                Chat.broadcast(srv, Text.literal("📣 ").setStyle(Chat.style(GREEN))
                                        .append(Text.literal(msg).setStyle(Chat.style(0xE8F5EC))));
                                ServerPlayerEntity self = ctx.getSource().getPlayer();
                                if (self != null) Notices.toast(self, "📣", "toast.harbor.mod.annonce", Notices.LILAC);
                                log(ctx.getSource().getName(), "annonce", msg);
                                return 1;
                            })));

            // ── /discret : vanish staff (conservé) ────────────────────
            dispatcher.register(literal("discret")
                    .requires(Perms.req(PermNodes.DISCRET))
                    .executes(ctx -> {
                        ServerPlayerEntity pl = ctx.getSource().getPlayer();
                        if (pl == null) return 0;
                        GameMode back = STEALTH.remove(pl.getUuid());
                        if (back != null) {
                            pl.changeGameMode(back);
                            pl.sendMessage(Text.literal("✔ Retour en jeu.").setStyle(Chat.style(GREEN)), true);
                            Notices.toast(pl, "👁", "toast.harbor.mod.stealth.off", Notices.LILAC);
                        } else {
                            STEALTH.put(pl.getUuid(), pl.interactionManager.getGameMode());
                            pl.changeGameMode(GameMode.SPECTATOR);
                            pl.getServerWorld().spawnParticles(ParticleTypes.SMOKE,
                                    pl.getX(), pl.getY() + 1, pl.getZ(), 12, 0.3, 0.5, 0.3, 0.01);
                            pl.sendMessage(Text.literal("👁 Mode observation — /discret pour revenir.")
                                    .setStyle(Chat.style(ICE)), true);
                            Notices.toast(pl, "👁", "toast.harbor.mod.stealth.on", Notices.LILAC);
                        }
                        log(ctx.getSource().getName(), "discret", back != null ? "off" : "on");
                        return 1;
                    }));

            // ── /staff (+ /mod) : ouvre le panneau ─────────────────────
            for (String open : new String[]{"staff", "mod"}) {
                dispatcher.register(literal(open).requires(Perms.req(PermNodes.MOD_STAFF))
                        .executes(ctx -> {
                            ServerPlayerEntity pl = ctx.getSource().getPlayer();
                            if (pl == null) return 0;
                            sendUi(pl, true);
                            return 1;
                        }));
            }

            // ── /clearchat [joueur] ────────────────────────────────────
            dispatcher.register(literal("clearchat").requires(Perms.req(PermNodes.MOD_CLEARCHAT))
                    .executes(ctx -> { feedback(ctx, clearAll(ctx.getSource().getPlayer())); return 1; })
                    .then(argument("joueur", StringArgumentType.word()).suggests(Suggest.PLAYERS)
                            .executes(ctx -> {
                                ServerPlayerEntity pl = ctx.getSource().getPlayer();
                                if (pl == null) return 0;
                                clearChat(pl, StringArgumentType.getString(ctx, "joueur"));
                                ctx.getSource().sendFeedback(() -> Text.literal("§a⚓ Chat vidé."), true);
                                return 1;
                            })));

            // ── /mute <joueur> <durée> <raison> ───────────────────────
            dispatcher.register(literal("mute").requires(Perms.req(PermNodes.MOD_MUTE))
                    .then(argument("joueur", StringArgumentType.word()).suggests(Suggest.PLAYERS)
                            .then(argument("duree", StringArgumentType.word())
                                    .then(argument("raison", StringArgumentType.greedyString())
                                            .executes(ctx -> apply(ctx, mute(ctx.getSource().getPlayer(),
                                                    str(ctx, "joueur"), str(ctx, "duree"), str(ctx, "raison")))))) ));
            dispatcher.register(literal("unmute").requires(Perms.req(PermNodes.MOD_MUTE))
                    .then(argument("joueur", StringArgumentType.word()).suggests(Suggest.PLAYERS)
                            .executes(ctx -> apply(ctx, unmute(ctx.getSource().getPlayer(), str(ctx, "joueur"))))));

            // ── /kick <joueur> <raison> ───────────────────────────────
            dispatcher.register(literal("kick").requires(Perms.req(PermNodes.MOD_KICK))
                    .then(argument("joueur", StringArgumentType.word()).suggests(Suggest.PLAYERS)
                            .then(argument("raison", StringArgumentType.greedyString())
                                    .executes(ctx -> apply(ctx, kick(ctx.getSource().getPlayer(),
                                            str(ctx, "joueur"), str(ctx, "raison")))))));

            // ── /ban <joueur> <durée> <raison> (hors-ligne OK) ────────
            dispatcher.register(literal("ban").requires(Perms.req(PermNodes.MOD_BAN))
                    .then(argument("joueur", StringArgumentType.word()).suggests(Suggest.PLAYERS)
                            .then(argument("duree", StringArgumentType.word())
                                    .then(argument("raison", StringArgumentType.greedyString())
                                            .executes(ctx -> apply(ctx, ban(ctx.getSource().getPlayer(),
                                                    str(ctx, "joueur"), str(ctx, "duree"), str(ctx, "raison")))))) ));
            dispatcher.register(literal("unban").requires(Perms.req(PermNodes.MOD_BAN))
                    .then(argument("joueur", StringArgumentType.word())
                            .executes(ctx -> apply(ctx, unban(ctx.getSource().getPlayer(), str(ctx, "joueur"))))));

            // ── /freeze /unfreeze <joueur> ────────────────────────────
            dispatcher.register(literal("freeze").requires(Perms.req(PermNodes.MOD_FREEZE))
                    .then(argument("joueur", StringArgumentType.word()).suggests(Suggest.PLAYERS)
                            .executes(ctx -> apply(ctx, freeze(ctx.getSource().getPlayer(), str(ctx, "joueur"), true)))));
            dispatcher.register(literal("unfreeze").requires(Perms.req(PermNodes.MOD_FREEZE))
                    .then(argument("joueur", StringArgumentType.word()).suggests(Suggest.PLAYERS)
                            .executes(ctx -> apply(ctx, freeze(ctx.getSource().getPlayer(), str(ctx, "joueur"), false)))));
            // alias : /gel /degel (rétro-compat de l'ancien outil d'équipage)
            dispatcher.register(literal("gel").requires(Perms.req(PermNodes.GEL))
                    .then(argument("joueur", StringArgumentType.word()).suggests(Suggest.PLAYERS)
                            .executes(ctx -> {
                                ServerPlayerEntity pl = ctx.getSource().getPlayer();
                                String t = str(ctx, "joueur");
                                return apply(ctx, freeze(pl, t, !FROZEN.contains(idOf(t))));
                            })));

            // ── /warn <joueur> <raison> ───────────────────────────────
            dispatcher.register(literal("warn").requires(Perms.req(PermNodes.MOD_WARN))
                    .then(argument("joueur", StringArgumentType.word()).suggests(Suggest.PLAYERS)
                            .then(argument("raison", StringArgumentType.greedyString())
                                    .executes(ctx -> apply(ctx, warn(ctx.getSource().getPlayer(),
                                            str(ctx, "joueur"), str(ctx, "raison")))))));

            // ── /report <joueur> <raison> : OUVERT À TOUS ─────────────
            dispatcher.register(literal("report")
                    .then(argument("joueur", StringArgumentType.word()).suggests(Suggest.PLAYERS)
                            .then(argument("raison", StringArgumentType.greedyString())
                                    .executes(ctx -> {
                                        ServerPlayerEntity pl = ctx.getSource().getPlayer();
                                        if (pl == null) return 0;
                                        String r = str(ctx, "raison");
                                        if (r.isBlank()) { ctx.getSource().sendError(Text.literal("Raison obligatoire.")); return 0; }
                                        report(pl, str(ctx, "joueur"), r);
                                        return 1;
                                    }))));
        });
    }

    // ── helpers de commande ────────────────────────────────────────────
    private static String str(com.mojang.brigadier.context.CommandContext<net.minecraft.server.command.ServerCommandSource> ctx, String n) {
        return StringArgumentType.getString(ctx, n);
    }

    private static int apply(com.mojang.brigadier.context.CommandContext<net.minecraft.server.command.ServerCommandSource> ctx, String err) {
        if (err != null) { ctx.getSource().sendError(Text.literal(err)); return 0; }
        ctx.getSource().sendFeedback(() -> Text.literal("§a⚓ Fait."), true);
        return 1;
    }

    private static void feedback(com.mojang.brigadier.context.CommandContext<net.minecraft.server.command.ServerCommandSource> ctx, boolean ok) {
        ctx.getSource().sendFeedback(() -> Text.literal("§a⚓ Chat vidé."), true);
    }

    private static boolean clearAll(ServerPlayerEntity pl) {
        if (pl == null) return false;
        clearChat(pl, null);
        return true;
    }

    // ════════════════════════════════════════════════════════════════════
    //  UTILITAIRES
    // ════════════════════════════════════════════════════════════════════

    private static ServerPlayerEntity online(String name) {
        return server == null ? null : server.getPlayerManager().getPlayer(name);
    }

    /** "10m","2h","7d","perm" → ms (0 = permanent, -1 = invalide). */
    private static long parseDur(String s) {
        if (s == null) return -1;
        s = s.trim().toLowerCase(Locale.ROOT);
        if (s.equals("perm") || s.equals("perma") || s.equals("permanent") || s.equals("perpetuite")) return 0;
        long ms = Perms.parseDuration(s);
        return ms <= 0 ? -1 : ms;
    }

    private static String fmt(long epochMs) {
        return java.time.Instant.ofEpochMilli(epochMs).atZone(java.time.ZoneId.systemDefault()).format(STAMP);
    }

    /** écran de refus de connexion (ban). */
    private static Text banScreen(Sanction b) {
        String head = b.expiry() == 0 ? "§c⚓ Tu es banni de Harbor" : "§c⚓ Tu es banni temporairement";
        String tail = b.expiry() == 0 ? "" : "\n§7Fin : §f" + fmt(b.expiry());
        return Text.literal(head + "\n\n§f" + b.reason() + tail + "\n\n§7par " + b.by());
    }

    /** ajoute une entrée d'historique (capée) + journal disque. */
    private static void record(ServerPlayerEntity staff, String action, String target, String detail) {
        String who = staff == null ? "console" : staff.getGameProfile().getName();
        HISTORY.add(new Entry(System.currentTimeMillis(), who, action, target, detail));
        while (HISTORY.size() > HISTORY_CAP) HISTORY.remove(0);
        save();
        log(who, action, target + (detail.isBlank() ? "" : " : " + detail));
    }

    /** message stylé diffusé à tout le staff en ligne (porteurs du nœud staff). */
    private static void alert(String icon, ServerPlayerEntity staff, String verb, String target, String reason) {
        if (server == null) return;
        Text msg = Text.literal(icon + " ").setStyle(Chat.style(GOLD))
                .append(Text.literal(staff.getGameProfile().getName()).setStyle(Chat.style(TEAL)))
                .append(Text.literal(" " + verb + " ").setStyle(Chat.style(0xE8F5EC)))
                .append(Text.literal(target).setStyle(Chat.style(RED)))
                .append(reason == null || reason.isBlank() ? Text.literal("")
                        : Text.literal(" · " + reason).setStyle(Chat.style(0xC0C8D0)));
        toStaff(msg, null);
    }

    private static void toStaff(Text msg, ServerPlayerEntity except) {
        if (server == null) return;
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            if (p == except) continue;
            if (Perms.has(p, PermNodes.MOD_STAFF)) {
                p.sendMessage(msg, false);
                p.getServerWorld().playSound(null, p.getBlockPos(), SoundEvents.BLOCK_NOTE_BLOCK_HAT.value(),
                        SoundCategory.PLAYERS, 0.4f, 1.6f);
            }
        }
    }

    // ── journal d'audit append-only (une ligne par action sensible) ─────
    public static void log(String who, String action, String detail) {
        if (server == null) return;
        String line = "[" + LocalDateTime.now().format(STAMP) + "] " + who + " » " + action
                + " : " + detail + System.lineSeparator();
        try {
            Files.writeString(server.getSavePath(WorldSavePath.ROOT).resolve("harbor_admin.log"),
                    line, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (Exception e) {
            Harbor.LOGGER.error("Journal admin impossible", e);
        }
    }

    // ── persistance JSON ────────────────────────────────────────────────
    private static Path file() { return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_moderation.json"); }

    private static void save() {
        if (server == null) return;
        try {
            JsonObject root = new JsonObject();
            root.addProperty("reportSeq", reportSeq);

            JsonObject mutes = new JsonObject();
            for (var e : MUTES.entrySet()) mutes.add(e.getKey(), sanctionJson(e.getValue()));
            root.add("mutes", mutes);

            JsonObject bans = new JsonObject();
            for (var e : BANS.entrySet()) bans.add(e.getKey(), sanctionJson(e.getValue()));
            root.add("bans", bans);

            JsonObject warns = new JsonObject();
            for (var e : WARNS.entrySet()) {
                JsonArray arr = new JsonArray();
                for (Warn w : e.getValue()) {
                    JsonObject o = new JsonObject();
                    o.addProperty("reason", w.reason()); o.addProperty("by", w.by()); o.addProperty("time", w.time());
                    arr.add(o);
                }
                warns.add(e.getKey(), arr);
            }
            root.add("warns", warns);

            JsonArray reps = new JsonArray();
            for (Report r : REPORTS) {
                JsonObject o = new JsonObject();
                o.addProperty("id", r.id()); o.addProperty("time", r.time());
                o.addProperty("reporter", r.reporter()); o.addProperty("target", r.target());
                o.addProperty("reason", r.reason());
                reps.add(o);
            }
            root.add("reports", reps);

            JsonArray hist = new JsonArray();
            for (Entry en : HISTORY) {
                JsonObject o = new JsonObject();
                o.addProperty("time", en.time()); o.addProperty("staff", en.staff());
                o.addProperty("action", en.action()); o.addProperty("target", en.target());
                o.addProperty("detail", en.detail());
                hist.add(o);
            }
            root.add("history", hist);

            SafeIO.writeString(file(), GSON.toJson(root));
        } catch (Exception e) {
            Harbor.LOGGER.error("Sauvegarde modération impossible", e);
        }
    }

    private static JsonObject sanctionJson(Sanction s) {
        JsonObject o = new JsonObject();
        o.addProperty("reason", s.reason()); o.addProperty("by", s.by());
        o.addProperty("start", s.start()); o.addProperty("expiry", s.expiry());
        return o;
    }

    private static Sanction readSanction(JsonObject o) {
        return new Sanction(o.has("reason") ? o.get("reason").getAsString() : "",
                o.has("by") ? o.get("by").getAsString() : "?",
                o.has("start") ? o.get("start").getAsLong() : 0,
                o.has("expiry") ? o.get("expiry").getAsLong() : 0);
    }

    private static void load() {
        MUTES.clear(); BANS.clear(); WARNS.clear(); REPORTS.clear(); HISTORY.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            if (root.has("reportSeq")) reportSeq = root.get("reportSeq").getAsInt();
            long now = System.currentTimeMillis();
            if (root.has("mutes")) for (var e : root.getAsJsonObject("mutes").entrySet()) {
                Sanction s = readSanction(e.getValue().getAsJsonObject());
                if (!s.expired(now)) MUTES.put(e.getKey(), s);
            }
            if (root.has("bans")) for (var e : root.getAsJsonObject("bans").entrySet()) {
                Sanction s = readSanction(e.getValue().getAsJsonObject());
                if (!s.expired(now)) BANS.put(e.getKey(), s);
            }
            if (root.has("warns")) for (var e : root.getAsJsonObject("warns").entrySet()) {
                List<Warn> list = new ArrayList<>();
                for (var el : e.getValue().getAsJsonArray()) {
                    JsonObject o = el.getAsJsonObject();
                    list.add(new Warn(o.get("reason").getAsString(), o.get("by").getAsString(), o.get("time").getAsLong()));
                }
                if (!list.isEmpty()) WARNS.put(e.getKey(), list);
            }
            if (root.has("reports")) for (var el : root.getAsJsonArray("reports")) {
                JsonObject o = el.getAsJsonObject();
                REPORTS.add(new Report(o.get("id").getAsInt(), o.get("time").getAsLong(),
                        o.get("reporter").getAsString(), o.get("target").getAsString(), o.get("reason").getAsString()));
            }
            if (root.has("history")) for (var el : root.getAsJsonArray("history")) {
                JsonObject o = el.getAsJsonObject();
                HISTORY.add(new Entry(o.get("time").getAsLong(), o.get("staff").getAsString(),
                        o.get("action").getAsString(), o.get("target").getAsString(), o.get("detail").getAsString()));
            }
            Harbor.LOGGER.info("Harbor — modération chargée : {} mute(s), {} ban(s), {} signalement(s).",
                    MUTES.size(), BANS.size(), REPORTS.size());
        } catch (Exception e) {
            Harbor.LOGGER.error("Chargement modération impossible", e);
        }
    }
}
