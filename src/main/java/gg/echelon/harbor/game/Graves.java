package gg.echelon.harbor.game;

import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.entity.GraveEntity;
import gg.echelon.harbor.network.GraveMarkerPayload;
import gg.echelon.harbor.util.SafeIO;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.block.Blocks;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.ExperienceOrbEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtList;
import net.minecraft.nbt.NbtSizeTracker;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameRules;
import net.minecraft.world.Heightmap;
import net.minecraft.world.World;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.literal;

/**
 * SYSTÈME DE TOMBE — en Harbor, mourir ne SÈME PLUS ton stuff aux quatre vents
 * (coulé, brûlé, avalé par les abysses). À la mort, tout le barda (inventaire +
 * armure + main gauche + XP) est scellé dans une TOMBE-BARIL posée là où tu es
 * tombé :
 * <ul>
 *   <li>mort sur un sol solide → un <b>baril POSÉ</b> (bloc vanilla) sur le
 *       sol : clic droit dessus pour tout récupérer ;</li>
 *   <li>mort en pleine mer, aucun sol proche → un <b>baril FLOTTANT</b>
 *       ({@link GraveEntity}) qui bobe sur la houle : clic droit / coup pour
 *       tout récupérer.</li>
 * </ul>
 * Un <b>faisceau</b> visible de n'importe où pointe la tombe (rendu client via
 * {@link gg.echelon.harbor.network.GraveMarkerPayload} +
 * {@link gg.echelon.harbor.client.fx.GraveWaypointFx}). La tombe expire après
 * {@link #EXPIRE_MS} (le loot est alors LÂCHÉ sur place, jamais détruit) ou à
 * la récupération.
 *
 * <p>SOURCE DE VÉRITÉ UNIQUE : le contenu vit ici (record {@link Grave}), pas
 * dans le baril — pas de limite de 27 slots, aucun risque de désync. Le baril
 * posé et l'entité flottante ne sont que la « façade » physique.</p>
 *
 * <p>Ce handler de mort passe AVANT {@link Salvage} (enregistré en premier
 * dans {@code Harbor}) : il vide l'inventaire dans la tombe, donc Salvage ne
 * trouve plus rien à mettre de côté — les deux systèmes coexistent sans
 * doublon.</p>
 */
public final class Graves {

    /** durée de vie d'une tombe (30 min réelles). */
    public static final long EXPIRE_MS = 30 * 60 * 1000L;
    /** profondeur de recherche d'un sol sous les pieds pour un baril posé. */
    private static final int GROUND_SCAN = 3;

    /** durée de vie d'une épave de cargo publique (10 min réelles). */
    public static final long WRECK_EXPIRE_MS = 10 * 60 * 1000L;

    /** une tombe : sa façade physique + son butin (source de vérité). */
    private static final class Grave {
        UUID id;
        UUID owner;
        String ownerName = "";   // pseudo affiché (épave publique)
        String dim;              // identifiant complet de la dimension (ex. "harbor:hautemer")
        double x, y, z;
        boolean floating;
        boolean pub;             // ÉPAVE PUBLIQUE (Phase 3) : pillable par n'importe qui
        int entityId = -1;       // façade flottante (rafraîchi au tick de l'entité)
        long deadline;           // instant d'expiration (epoch ms)
        int xp;
        final List<ItemStack> items = new ArrayList<>();
    }

    private static final List<Grave> GRAVES = new ArrayList<>();
    private static MinecraftServer server;
    /** la liste des tombes a changé depuis le dernier envoi de waypoints (dédup réseau). */
    private static boolean batchChanged;

    private Graves() {}

    public static void init() {
        PayloadTypeRegistry.playS2C().register(GraveMarkerPayload.ID, GraveMarkerPayload.CODEC);

        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> save());

        // ── MORT : on scelle le barda dans une tombe (rien ne tombe à l'eau) ──
        ServerLivingEntityEvents.ALLOW_DEATH.register((entity, source, amount) -> {
            if (!(entity instanceof ServerPlayerEntity pl)) return true;
            ServerWorld world = pl.getServerWorld();
            if (world.getGameRules().getBoolean(GameRules.KEEP_INVENTORY)) return true;
            onDeath(pl, world);
            return true;   // on ne bloque pas la mort, on la « meuble »
        });

        // à la connexion : renvoyer les waypoints (les tombes ont survécu au redémarrage)
        ServerPlayConnectionEvents.JOIN.register((handler, sender, srv) ->
                srv.execute(() -> sendMarkers(handler.player)));
        ServerPlayerEvents.AFTER_RESPAWN.register((oldPl, newPl, alive) -> {
            long n = countFor(newPl.getUuid());
            if (n > 0) Notices.toast(newPl, "⚰", "toast.harbor.grave.died", Notices.TEAL);
            sendMarkers(newPl);
        });

        // ── entretien : expiration des barils posés + resync des waypoints ──
        Perf.tick("tombes", srv -> {
            if (GRAVES.isEmpty() || srv.getTicks() % 40 != 0) return;
            long now = System.currentTimeMillis();
            batching = true;
            batchDirty = false;
            for (Grave g : new ArrayList<>(GRAVES)) {
                if (g.floating) continue;   // les tombes flottantes s'auto-gèrent (cf. GraveEntity)
                ServerWorld w = worldOf(g);
                if (w == null || !w.isChunkLoaded(((int) g.x) >> 4, ((int) g.z) >> 4)) continue;
                BlockPos pos = BlockPos.ofFloored(g.x, g.y, g.z);
                if (!w.getBlockState(pos).isOf(Blocks.BARREL)) {   // baril cassé / remplacé : on rend le loot sur place
                    dropLoot(w, g); removeAndResend(g); continue;
                }
                if (now > g.deadline) {   // expirée : le baril s'ouvre au vent, le loot tombe
                    w.setBlockState(pos, Blocks.AIR.getDefaultState());
                    dropLoot(w, g); removeAndResend(g);
                }
            }
            batching = false;
            if (batchDirty) { save(); batchDirty = false; }

            // les waypoints suivent la dérive des tombes flottantes ET des épaves
            // de cargo publiques (visibles par tous les marins proches).
            // PERF : les tombes POSÉES ne bougent pas — inutile de resynchroniser
            // 2×/s. On ne réémet que si au moins une tombe dérive (flottante) ou
            // si la liste a changé depuis le dernier envoi.
            boolean hasPublic = false;
            boolean hasFloating = false;
            for (Grave g : GRAVES) {
                if (g.pub) hasPublic = true;
                if (g.floating) hasFloating = true;
            }
            if (!hasFloating && !batchChanged && srv.getTicks() % 200 != 0) return;
            batchChanged = false;
            for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
                if (hasPublic || countFor(pl.getUuid()) > 0) sendMarkers(pl);
            }
        });

        // ── OUVRIR le baril posé = tout récupérer (propriétaire uniquement) ──
        UseBlockCallback.EVENT.register((player, world, hand, hit) -> {
            if (world.isClient || hand != Hand.MAIN_HAND
                    || !(player instanceof ServerPlayerEntity pl)) return ActionResult.PASS;
            String dim = world.getRegistryKey().getValue().toString();
            BlockPos pos = hit.getBlockPos();
            for (Grave g : GRAVES) {
                if (g.floating || !g.owner.equals(pl.getUuid())) continue;
                if (g.dim.equals(dim) && BlockPos.ofFloored(g.x, g.y, g.z).equals(pos)) {
                    claim(pl, g.id);
                    return ActionResult.SUCCESS;   // on court-circuite l'ouverture vanilla
                }
            }
            return ActionResult.PASS;
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(literal("tombe").executes(ctx -> {
                    ServerPlayerEntity pl = ctx.getSource().getPlayer();
                    if (pl == null) return 0;
                    List<Grave> mine = new ArrayList<>();
                    for (Grave g : GRAVES) if (g.owner.equals(pl.getUuid())) mine.add(g);
                    if (mine.isEmpty()) {
                        pl.sendMessage(net.minecraft.text.Text.literal("✔ Aucune tombe — ton barda est sur toi.")
                                .setStyle(Chat.style(0x5AE68C)), false);
                        return 0;
                    }
                    for (Grave g : mine) {
                        int dist = (int) Math.sqrt(pl.squaredDistanceTo(g.x, g.y, g.z));
                        String where = g.floating ? "en mer" : "sur la côte";
                        pl.sendMessage(net.minecraft.text.Text.literal("⚰ Tombe (" + where + ") — ")
                                .setStyle(Chat.style(0x8FD8FF))
                                .append(net.minecraft.text.Text.literal(g.items.size() + " objet(s)")
                                        .setStyle(Chat.style(0xE8F5EC)))
                                .append(net.minecraft.text.Text.literal("  ▸ " + (int) g.x + ", " + (int) g.y + ", " + (int) g.z)
                                        .setStyle(Chat.style(0xF2B33D)))
                                .append(net.minecraft.text.Text.literal("  (" + dist + " m)")
                                        .setStyle(Chat.style(0x9AB0C8))), false);
                    }
                    return 1;
                })));
    }

    // ── création de la tombe à la mort ─────────────────────────────────
    private static void onDeath(ServerPlayerEntity pl, ServerWorld world) {
        Grave g = new Grave();
        g.id = UUID.randomUUID();
        g.owner = pl.getUuid();
        g.dim = world.getRegistryKey().getValue().toString();
        g.deadline = System.currentTimeMillis() + EXPIRE_MS;

        // XP embarquée dans la tombe (on remet à zéro pour éviter le drop vanilla)
        g.xp = pl.totalExperience;
        pl.experienceLevel = 0;
        pl.experienceProgress = 0f;
        pl.totalExperience = 0;

        // tout l'inventaire (hotbar + sac + armure + main gauche)
        var inv = pl.getInventory();
        for (int i = 0; i < inv.size(); i++) {
            ItemStack st = inv.getStack(i);
            if (st.isEmpty()) continue;
            // Poigne du Kraken : ces objets sont gardés par leur propre système (parité Salvage)
            if (EmeraldEnchants.level(st, EmeraldEnchants.POIGNE_KRAKEN, world) > 0) continue;
            g.items.add(st.copy());
            inv.setStack(i, ItemStack.EMPTY);
        }
        if (g.items.isEmpty() && g.xp == 0) return;   // rien à sceller

        // POSÉ vs FLOTTANT : y a-t-il un sol solide sous les pieds ?
        BlockPos ground = findGround(world, pl.getBlockPos());
        boolean placed = false;
        if (ground != null) {
            BlockPos at = ground.up();
            for (int up = 0; up < 3 && !placed; up++, at = at.up()) {
                if (world.getBlockState(at).isReplaceable()) {
                    world.setBlockState(at, Blocks.BARREL.getDefaultState());
                    g.floating = false;
                    g.x = at.getX() + 0.5; g.y = at.getY(); g.z = at.getZ() + 0.5;
                    placed = true;
                }
            }
        }
        if (!placed) {   // pleine mer : baril flottant qui bobe sur la houle
            g.floating = true;
            double sx = pl.getX(), sz = pl.getZ();
            int surf = world.getTopY(Heightmap.Type.MOTION_BLOCKING, (int) sx, (int) sz);
            double sy = surf - 0.3 + Waves.height(world, sx, sz) * 0.6;
            g.x = sx; g.y = sy; g.z = sz;
            GraveEntity e = Harbor.GRAVE.create(world);
            if (e != null) {
                e.setGraveId(g.id);
                e.refreshPositionAndAngles(sx, sy, sz, world.random.nextFloat() * 360f, 0);
                world.spawnEntity(e);
                g.entityId = e.getId();
            }
        }

        GRAVES.add(g); batchChanged = true;
        save();

        world.playSound(null, BlockPos.ofFloored(g.x, g.y, g.z),
                SoundEvents.ENTITY_PLAYER_DEATH, SoundCategory.PLAYERS, 0.8f, 0.7f);
        String key = g.floating ? "toast.harbor.grave.sea" : "toast.harbor.grave.coast";
        Notices.toast(pl, "⚰", key, Notices.TEAL);
    }

    /**
     * ÉPAVE DE CARGO PUBLIQUE (Phase 3) : un joueur est mort en portant un cargo.
     * Son loot ne coule pas au fond — il flotte en épave PILLABLE PAR N'IMPORTE
     * QUI ({@code pub = true}), avec faisceau visible de tous les marins proches.
     * Réutilise la façade {@link GraveEntity} + le registre {@link Graves}
     * (source de vérité unique, persistée, transferts atomiques anti-dupe).
     */
    public static void spawnPublicWreck(ServerWorld world, double x, double y, double z,
                                        List<ItemStack> items, String ownerName) {
        if (items == null || items.isEmpty() || server == null) return;
        Grave g = new Grave();
        g.id = UUID.randomUUID();
        g.owner = UUID.randomUUID();   // aucun propriétaire réel : personne n'a la priorité
        g.ownerName = ownerName == null ? "?" : ownerName;
        g.dim = world.getRegistryKey().getValue().toString();
        g.pub = true;
        g.floating = true;
        g.deadline = System.currentTimeMillis() + WRECK_EXPIRE_MS;
        for (ItemStack st : items) if (!st.isEmpty()) g.items.add(st.copy());

        int surf = world.getTopY(Heightmap.Type.MOTION_BLOCKING, (int) x, (int) z);
        double sy = surf - 0.3 + Waves.height(world, x, z) * 0.6;
        g.x = x; g.y = sy; g.z = z;
        GraveEntity e = Harbor.GRAVE.create(world);
        if (e != null) {
            e.setGraveId(g.id);
            e.refreshPositionAndAngles(x, sy, z, world.random.nextFloat() * 360f, 0);
            world.spawnEntity(e);
            g.entityId = e.getId();
        }
        GRAVES.add(g); batchChanged = true;
        save();

        world.playSound(null, BlockPos.ofFloored(x, sy, z),
                SoundEvents.ENTITY_PLAYER_SPLASH, SoundCategory.PLAYERS, 1f, 0.6f);
        // télégraphe à tous les marins proches : une cargaison coule, à l'abordage !
        for (ServerPlayerEntity pl : server.getPlayerManager().getPlayerList()) {
            if (!pl.getServerWorld().getRegistryKey().getValue().toString().equals(g.dim)) continue;
            if (pl.squaredDistanceTo(x, sy, z) < 160 * 160) {
                Notices.toast(pl, "⚓", "toast.harbor.wreck.cargo", Notices.GOLD);
            }
            sendMarkers(pl);
        }
    }

    // ── récupération d'une tombe (baril posé OU entité flottante) ──────
    public static boolean claim(ServerPlayerEntity pl, UUID graveId) {
        Grave g = null;
        for (Grave x : GRAVES) if (x.id.equals(graveId)) { g = x; break; }
        if (g == null) return false;
        // les épaves publiques (cargo) se raflent SANS condition de propriété
        if (!g.pub && !g.owner.equals(pl.getUuid())) {
            Notices.toast(pl, "⚠", "toast.harbor.grave.notyours", Notices.RED);
            return false;
        }
        for (ItemStack st : g.items) pl.getInventory().offerOrDrop(st);
        if (g.xp > 0) pl.addExperience(g.xp);

        // effacer la façade physique
        if (!g.floating) {
            ServerWorld w = worldOf(g);
            if (w != null) {
                BlockPos pos = BlockPos.ofFloored(g.x, g.y, g.z);
                if (w.getBlockState(pos).isOf(Blocks.BARREL)) w.setBlockState(pos, Blocks.AIR.getDefaultState());
            }
        }
        // (l'entité flottante s'auto-détruit dès qu'elle voit que sa tombe a disparu)

        GRAVES.remove(g); batchChanged = true;
        save();
        sendMarkers(pl);
        pl.getServerWorld().playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_PLAYER_LEVELUP,
                SoundCategory.PLAYERS, 0.7f, 1.3f);
        pl.getServerWorld().spawnParticles(net.minecraft.particle.ParticleTypes.HAPPY_VILLAGER,
                pl.getX(), pl.getY() + 1, pl.getZ(), 24, 0.5, 0.8, 0.5, 0.02);
        Notices.toast(pl, "⚓", g.pub ? "toast.harbor.wreck.looted" : "toast.harbor.grave.claim", Notices.GREEN);
        return true;
    }

    /** appelé par {@link GraveEntity} à son tick : synchronise sa position dans
     *  le registre et gère son expiration/orphelinage. Retourne {@code false}
     *  si l'entité doit se détruire (tombe récupérée, expirée ou disparue). */
    public static boolean refreshFloating(GraveEntity e) {
        Grave g = null;
        for (Grave x : GRAVES) if (x.id.equals(e.graveId())) { g = x; break; }
        if (g == null) return false;                       // tombe récupérée ailleurs → l'entité s'en va
        g.x = e.getX(); g.y = e.getY(); g.z = e.getZ();
        g.entityId = e.getId();
        if (System.currentTimeMillis() > g.deadline) {     // expirée : loot lâché sur place
            if (e.getWorld() instanceof ServerWorld w) dropLoot(w, g);
            removeAndResend(g);
            return false;
        }
        return true;
    }

    // ── utilitaires ────────────────────────────────────────────────────
    private static long countFor(UUID owner) {
        return GRAVES.stream().filter(x -> x.owner.equals(owner)).count();
    }

    /** premier bloc « sol » (non-air, non-fluide) sous les pieds, ou null. */
    private static BlockPos findGround(World world, BlockPos feet) {
        for (int dy = 0; dy <= GROUND_SCAN; dy++) {
            BlockPos p = feet.down(dy);
            if (!world.getBlockState(p).isAir() && world.getFluidState(p).isEmpty()) return p;
        }
        return null;
    }

    private static ServerWorld worldOf(Grave g) {
        if (server == null) return null;
        return server.getWorld(RegistryKey.of(RegistryKeys.WORLD, Identifier.of(g.dim)));
    }

    private static void dropLoot(ServerWorld w, Grave g) {
        for (ItemStack st : g.items) {
            if (st.isEmpty()) continue;
            w.spawnEntity(new ItemEntity(w, g.x, g.y + 0.3, g.z, st.copy()));
        }
        if (g.xp > 0) ExperienceOrbEntity.spawn(w, new Vec3d(g.x, g.y + 0.3, g.z), g.xp);
    }

    /** vrai pendant la passe d'entretien : les save() sont coalescés en un seul. */
    private static boolean batching;
    /** au moins un removeAndResend() a eu lieu pendant la passe courante. */
    private static boolean batchDirty;

    private static void removeAndResend(Grave g) {
        GRAVES.remove(g); batchChanged = true;
        // PERF : save() ré-encode TOUS les ItemStacks de TOUTES les tombes puis
        // gzip le tout — le save() le plus cher du mod. Appelé en boucle depuis le
        // tick d'entretien, il faisait K écritures pour K tombes expirées dans le
        // même tick. En mode batch, on écrit UNE fois en fin de passe.
        if (batching) batchDirty = true;
        else save();
        if (server != null) {
            ServerPlayerEntity owner = server.getPlayerManager().getPlayer(g.owner);
            if (owner != null) sendMarkers(owner);
        }
    }

    private static void sendMarkers(ServerPlayerEntity pl) {
        List<GraveMarkerPayload.Grave> out = new ArrayList<>();
        String plDim = pl.getServerWorld().getRegistryKey().getValue().toString();
        for (Grave g : GRAVES) {
            if (g.owner.equals(pl.getUuid())) {   // mes propres tombes : partout
                out.add(new GraveMarkerPayload.Grave(g.x, g.y, g.z, g.dim, g.floating));
            } else if (g.pub && g.dim.equals(plDim)
                    && pl.squaredDistanceTo(g.x, g.y, g.z) < 220 * 220) {
                // épave de cargo publique proche : faisceau « à l'abordage » pour tous
                out.add(new GraveMarkerPayload.Grave(g.x, g.y, g.z, g.dim, g.floating));
            }
        }
        ServerPlayNetworking.send(pl, new GraveMarkerPayload(out));
    }

    // ── persistance NBT (le loot garde ses composants) ─────────────────
    private static Path file() {
        return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_graves.nbt");
    }

    private static void save() {
        if (server == null) return;
        RegistryWrapper.WrapperLookup lookup = server.getRegistryManager();
        NbtList list = new NbtList();
        for (Grave g : GRAVES) {
            NbtCompound o = new NbtCompound();
            o.putUuid("id", g.id);
            o.putUuid("owner", g.owner);
            o.putString("ownerName", g.ownerName);
            o.putString("dim", g.dim);
            o.putDouble("x", g.x);
            o.putDouble("y", g.y);
            o.putDouble("z", g.z);
            o.putBoolean("floating", g.floating);
            o.putBoolean("pub", g.pub);
            o.putLong("deadline", g.deadline);
            o.putInt("xp", g.xp);
            NbtList items = new NbtList();
            for (ItemStack st : g.items) if (!st.isEmpty()) items.add(st.encode(lookup));
            o.put("items", items);
            list.add(o);
        }
        NbtCompound root = new NbtCompound();
        root.put("graves", list);
        try {
            SafeIO.write(file(), out -> NbtIo.writeCompressed(root, out));
        } catch (Exception ex) {
            Harbor.LOGGER.error("Sauvegarde des tombes impossible", ex);
        }
    }

    private static void load() {
        GRAVES.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            RegistryWrapper.WrapperLookup lookup = server.getRegistryManager();
            NbtCompound root = NbtIo.readCompressed(f, NbtSizeTracker.ofUnlimitedBytes());
            NbtList list = root.getList("graves", NbtCompound.COMPOUND_TYPE);
            for (int i = 0; i < list.size(); i++) {
                NbtCompound o = list.getCompound(i);
                Grave g = new Grave();
                g.id = o.getUuid("id");
                g.owner = o.getUuid("owner");
                g.ownerName = o.contains("ownerName") ? o.getString("ownerName") : "";
                g.dim = o.getString("dim");
                g.x = o.getDouble("x");
                g.y = o.getDouble("y");
                g.z = o.getDouble("z");
                g.floating = o.getBoolean("floating");
                g.pub = o.getBoolean("pub");
                g.deadline = o.getLong("deadline");
                g.xp = o.getInt("xp");
                NbtList items = o.getList("items", NbtCompound.COMPOUND_TYPE);
                for (int j = 0; j < items.size(); j++) {
                    ItemStack.fromNbt(lookup, items.getCompound(j)).ifPresent(g.items::add);
                }
                GRAVES.add(g); batchChanged = true;
            }
        } catch (Exception ex) {
            Harbor.LOGGER.error("Chargement des tombes impossible", ex);
        }
    }
}
