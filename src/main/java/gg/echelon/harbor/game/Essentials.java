package gg.echelon.harbor.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.arguments.StringArgumentType;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.network.AfkPayload;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.ItemStack;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.SimpleNamedScreenHandlerFactory;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.stat.Stats;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameMode;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;
import gg.echelon.harbor.util.SafeIO;

/**
 * CONFORT & INFOS Essentials, sauce Harbor :
 * <ul>
 *   <li>joueur : /afk (statut + indicateur HUD), /near, /playtime, /seen ;</li>
 *   <li>modérateur (op) : /heal, /feed, /god, /fly, /gmc /gms /gmsp /gma,
 *       /invsee.</li>
 * </ul>
 * Toutes les permissions sont vérifiées côté serveur. Les confirmations passent
 * en toast SDF ({@link Notices}). Le statut « vu » est persisté en JSON.
 */
public final class Essentials {

    private static final Set<UUID> AFK = new HashSet<>();
    private static final Map<UUID, Vec3d> AFK_POS = new HashMap<>();
    private static final Set<UUID> GOD = new HashSet<>();
    private static final Map<UUID, Long> LAST_SEEN = new HashMap<>();   // epoch ms
    private static MinecraftServer server;
    /** une modification attend d'être écrite (flush périodique dans le tick). */
    private static boolean dirty;

    private Essentials() {}

    public static void init() {
        PayloadTypeRegistry.playS2C().register(AfkPayload.ID, AfkPayload.CODEC);
        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> save());

        // « god » : on annule les dégâts des joueurs concernés
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) ->
                !(entity instanceof ServerPlayerEntity pl && GOD.contains(pl.getUuid())));

        ServerPlayConnectionEvents.DISCONNECT.register((handler, srv) -> {
            UUID id = handler.player.getUuid();
            LAST_SEEN.put(id, System.currentTimeMillis());
            AFK.remove(id);
            AFK_POS.remove(id);
            GOD.remove(id);
            // PERF : réécrire tout le fichier pour un simple LAST_SEEN, à chaque
            // déconnexion (donc en rafale sur un restart). SERVER_STOPPING sauve
            // déjà tout ; on se contente de marquer dirty.
            dirty = true;
        });

        // sortie automatique de l'AFK au mouvement — tick gaté (aucun scan à vide)
        Perf.tick("essentials", srv -> {
            if (dirty && srv.getTicks() % 6000 == 0) { save(); dirty = false; }
            if (AFK.isEmpty() || srv.getTicks() % 10 != 0) return;
            for (UUID id : new HashSet<>(AFK)) {
                ServerPlayerEntity pl = srv.getPlayerManager().getPlayer(id);
                if (pl == null) { AFK.remove(id); AFK_POS.remove(id); continue; }
                Vec3d at = AFK_POS.get(id);
                if (at != null && pl.getPos().squaredDistanceTo(at) > 0.04) setAfk(pl, false);
            }
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> {
            dispatcher.register(literal("afk").executes(ctx -> {
                ServerPlayerEntity pl = ctx.getSource().getPlayer();
                if (pl == null) return 0;
                setAfk(pl, !AFK.contains(pl.getUuid()));
                return 1;
            }));
            dispatcher.register(literal("near").executes(ctx -> near(ctx.getSource().getPlayer())));
            dispatcher.register(literal("playtime")
                    .executes(ctx -> playtime(ctx.getSource().getPlayer(), ctx.getSource().getPlayer()))
                    .then(argument("joueur", StringArgumentType.word()).suggests(Suggest.PLAYERS)
                            .executes(ctx -> playtime(ctx.getSource().getPlayer(),
                                    server.getPlayerManager().getPlayer(StringArgumentType.getString(ctx, "joueur"))))));
            dispatcher.register(literal("seen").then(argument("joueur", StringArgumentType.word()).suggests(Suggest.PLAYERS)
                    .executes(ctx -> seen(ctx.getSource().getPlayer(),
                            StringArgumentType.getString(ctx, "joueur")))));

            // ── modérateur ──
            dispatcher.register(literal("heal").requires(gg.echelon.harbor.game.perms.Perms.req(gg.echelon.harbor.game.perms.PermNodes.HEAL))
                    .executes(ctx -> heal(ctx.getSource().getPlayer())));
            dispatcher.register(literal("feed").requires(gg.echelon.harbor.game.perms.Perms.req(gg.echelon.harbor.game.perms.PermNodes.FEED))
                    .executes(ctx -> feed(ctx.getSource().getPlayer())));
            dispatcher.register(literal("god").requires(gg.echelon.harbor.game.perms.Perms.req(gg.echelon.harbor.game.perms.PermNodes.GOD))
                    .executes(ctx -> god(ctx.getSource().getPlayer())));
            dispatcher.register(literal("fly").requires(gg.echelon.harbor.game.perms.Perms.req(gg.echelon.harbor.game.perms.PermNodes.FLY))
                    .executes(ctx -> fly(ctx.getSource().getPlayer())));
            dispatcher.register(literal("gmc").requires(gg.echelon.harbor.game.perms.Perms.req(gg.echelon.harbor.game.perms.PermNodes.GAMEMODE))
                    .executes(ctx -> gm(ctx.getSource().getPlayer(), GameMode.CREATIVE)));
            dispatcher.register(literal("gms").requires(gg.echelon.harbor.game.perms.Perms.req(gg.echelon.harbor.game.perms.PermNodes.GAMEMODE))
                    .executes(ctx -> gm(ctx.getSource().getPlayer(), GameMode.SURVIVAL)));
            dispatcher.register(literal("gmsp").requires(gg.echelon.harbor.game.perms.Perms.req(gg.echelon.harbor.game.perms.PermNodes.GAMEMODE))
                    .executes(ctx -> gm(ctx.getSource().getPlayer(), GameMode.SPECTATOR)));
            dispatcher.register(literal("gma").requires(gg.echelon.harbor.game.perms.Perms.req(gg.echelon.harbor.game.perms.PermNodes.GAMEMODE))
                    .executes(ctx -> gm(ctx.getSource().getPlayer(), GameMode.ADVENTURE)));
            dispatcher.register(literal("invsee").requires(gg.echelon.harbor.game.perms.Perms.req(gg.echelon.harbor.game.perms.PermNodes.INVSEE))
                    .then(argument("joueur", StringArgumentType.word()).suggests(Suggest.PLAYERS)
                            .executes(ctx -> invsee(ctx.getSource().getPlayer(),
                                    StringArgumentType.getString(ctx, "joueur")))));
        });
    }

    // ── AFK ─────────────────────────────────────────────────────────────
    private static void setAfk(ServerPlayerEntity pl, boolean on) {
        if (on) { AFK.add(pl.getUuid()); AFK_POS.put(pl.getUuid(), pl.getPos()); }
        else { AFK.remove(pl.getUuid()); AFK_POS.remove(pl.getUuid()); }
        ServerPlayNetworking.send(pl, new AfkPayload(on));
        MutableText line = Text.literal(on ? "⏾ " : "☀ ").setStyle(Chat.style(on ? 0x8FD8FF : 0xFFD060))
                .append(Text.literal(pl.getGameProfile().getName()).setStyle(Chat.style(0xE8F5EC)))
                .append(Text.literal(on ? " est parti se reposer (AFK)." : " est de retour.")
                        .setStyle(Chat.style(0x9AB0C8)));
        server.getPlayerManager().broadcast(line, false);
    }

    public static boolean isAfk(UUID id) { return AFK.contains(id); }

    // ── infos ───────────────────────────────────────────────────────────
    private static int near(ServerPlayerEntity pl) {
        if (pl == null) return 0;
        // confort : réservé aux membres gradés (grade >= 1) ou staff
        if (!gg.echelon.harbor.game.perms.Perms.comfortGate(pl)) return 0;
        MutableText out = Text.literal("📍 ").setStyle(Chat.style(0xFFD060))
                .append(Text.literal("Proches (100 blocs) : ").setStyle(Chat.style(0xE8F5EC)));
        int n = 0;
        for (ServerPlayerEntity o : server.getPlayerManager().getPlayerList()) {
            if (o == pl || o.getServerWorld() != pl.getServerWorld()) continue;
            double d = Math.sqrt(o.squaredDistanceTo(pl));
            if (d > 100) continue;
            if (n > 0) out.append(Text.literal("§7, "));
            out.append(Text.literal(o.getGameProfile().getName() + " §7(" + (int) d + "m)")
                    .setStyle(Chat.style(0x8FD8FF)));
            n++;
        }
        if (n == 0) out = Text.literal("📍 ").setStyle(Chat.style(0xFFD060))
                .append(Text.literal("Personne à portée — tu es seul sur les flots.")
                        .setStyle(Chat.style(0x9AB0C8)));
        pl.sendMessage(out, false);
        return 1;
    }

    private static int playtime(ServerPlayerEntity asker, ServerPlayerEntity target) {
        if (asker == null) return 0;
        if (target == null) {
            Notices.toast(asker, "⚑", "toast.harbor.tp.offline", "", Notices.RED);
            return 0;
        }
        long ticks = target.getStatHandler().getStat(Stats.CUSTOM.getOrCreateStat(Stats.PLAY_TIME));
        long hours = ticks / 72000, mins = (ticks % 72000) / 1200;
        asker.sendMessage(Text.literal("⏱ ").setStyle(Chat.style(0x54C8E6))
                .append(Text.literal(target.getGameProfile().getName() + " : ").setStyle(Chat.style(0xE8F5EC)))
                .append(Text.literal(hours + " h " + mins + " min à bord.").setStyle(Chat.style(0x5AE68C))), false);
        return 1;
    }

    private static int seen(ServerPlayerEntity asker, String name) {
        if (asker == null) return 0;
        ServerPlayerEntity online = server.getPlayerManager().getPlayer(name);
        if (online != null) {
            asker.sendMessage(Text.literal("👁 ").setStyle(Chat.style(0x5AE68C))
                    .append(Text.literal(online.getGameProfile().getName() + " est en ligne.")
                            .setStyle(Chat.style(0xE8F5EC))), false);
            return 1;
        }
        UUID id = server.getUserCache() != null
                ? server.getUserCache().findByName(name).map(p -> p.getId()).orElse(null) : null;
        Long ts = id != null ? LAST_SEEN.get(id) : null;
        if (ts == null) {
            asker.sendMessage(Text.literal("§7Aucune trace de §f" + name + "§7 dans le journal de bord."), false);
            return 0;
        }
        long ago = (System.currentTimeMillis() - ts) / 1000;
        String human = ago < 3600 ? (ago / 60) + " min" : ago < 86400 ? (ago / 3600) + " h" : (ago / 86400) + " j";
        asker.sendMessage(Text.literal("👁 ").setStyle(Chat.style(0x9AB0C8))
                .append(Text.literal(name + " vu il y a " + human + ".").setStyle(Chat.style(0xE8F5EC))), false);
        return 1;
    }

    // ── modérateur ──────────────────────────────────────────────────────
    private static int heal(ServerPlayerEntity pl) {
        if (pl == null) return 0;
        pl.setHealth(pl.getMaxHealth());
        pl.getHungerManager().setFoodLevel(20);
        pl.getHungerManager().setSaturationLevel(20f);
        pl.clearStatusEffects();
        pl.getServerWorld().playSound(null, pl.getBlockPos(), SoundEvents.BLOCK_BEACON_ACTIVATE,
                SoundCategory.PLAYERS, 0.4f, 1.6f);
        Notices.toast(pl, "✚", "toast.harbor.heal", Notices.GREEN);
        return 1;
    }

    private static int feed(ServerPlayerEntity pl) {
        if (pl == null) return 0;
        pl.getHungerManager().setFoodLevel(20);
        pl.getHungerManager().setSaturationLevel(20f);
        Notices.toast(pl, "🍖", "toast.harbor.feed", Notices.GOLD);
        return 1;
    }

    private static int god(ServerPlayerEntity pl) {
        if (pl == null) return 0;
        boolean on;
        if (GOD.remove(pl.getUuid())) on = false;
        else { GOD.add(pl.getUuid()); on = true; }
        Notices.toast(pl, on ? "🛡" : "🛡", on ? "toast.harbor.god.on" : "toast.harbor.god.off",
                on ? Notices.TEAL : Notices.GOLD);
        return 1;
    }

    private static int fly(ServerPlayerEntity pl) {
        if (pl == null) return 0;
        boolean on = !pl.getAbilities().allowFlying;
        pl.getAbilities().allowFlying = on;
        if (!on) pl.getAbilities().flying = false;
        pl.sendAbilitiesUpdate();
        Notices.toast(pl, "🕊", on ? "toast.harbor.fly.on" : "toast.harbor.fly.off",
                on ? Notices.TEAL : Notices.GOLD);
        return 1;
    }

    private static int gm(ServerPlayerEntity pl, GameMode mode) {
        if (pl == null) return 0;
        pl.changeGameMode(mode);
        Notices.toast(pl, "◆", "toast.harbor.gm." + mode.getName(), Notices.LILAC);
        return 1;
    }

    /** vue live de l'inventaire principal d'un joueur (36 slots) pour un op. */
    private static int invsee(ServerPlayerEntity op, String name) {
        if (op == null) return 0;
        ServerPlayerEntity target = server.getPlayerManager().getPlayer(name);
        if (target == null) {
            Notices.toast(op, "⚑", "toast.harbor.tp.offline", name, Notices.RED);
            return 0;
        }
        Inventory view = new Inventory() {
            @Override public int size() { return 36; }
            @Override public boolean isEmpty() {
                for (int i = 0; i < 36; i++) if (!target.getInventory().getStack(i).isEmpty()) return false;
                return true;
            }
            @Override public ItemStack getStack(int slot) { return target.getInventory().getStack(slot); }
            @Override public ItemStack removeStack(int slot, int amount) { return target.getInventory().removeStack(slot, amount); }
            @Override public ItemStack removeStack(int slot) { return target.getInventory().removeStack(slot); }
            @Override public void setStack(int slot, ItemStack stack) { target.getInventory().setStack(slot, stack); }
            @Override public void markDirty() { target.getInventory().markDirty(); }
            @Override public boolean canPlayerUse(PlayerEntity player) { return true; }
            @Override public void clear() { }
        };
        op.openHandledScreen(new SimpleNamedScreenHandlerFactory(
                (syncId, inv, player) -> new GenericContainerScreenHandler(
                        net.minecraft.screen.ScreenHandlerType.GENERIC_9X4, syncId, inv, view, 4),
                Text.literal("§9⚓ Inventaire — " + target.getGameProfile().getName())));
        return 1;
    }

    // ── persistance du « vu » ───────────────────────────────────────────
    private static Path file() { return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_seen.json"); }

    private static void save() {
        if (server == null) return;
        JsonObject root = new JsonObject();
        for (var e : LAST_SEEN.entrySet()) root.addProperty(e.getKey().toString(), e.getValue());
        try {
            SafeIO.writeString(file(), root.toString());
        } catch (Exception ex) {
            Harbor.LOGGER.error("Sauvegarde 'vu' impossible", ex);
        }
    }

    private static void load() {
        LAST_SEEN.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            for (String k : root.keySet()) LAST_SEEN.put(UUID.fromString(k), root.get(k).getAsLong());
        } catch (Exception ex) {
            Harbor.LOGGER.error("Chargement 'vu' impossible", ex);
        }
    }
}
