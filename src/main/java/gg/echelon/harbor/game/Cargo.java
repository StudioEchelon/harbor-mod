package gg.echelon.harbor.game;

import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.HarborRanch;
import gg.echelon.harbor.block.AntennaBlock;
import gg.echelon.harbor.block.ComputerBlock;
import gg.echelon.harbor.network.CargoHudPayload;
import gg.echelon.harbor.network.ComptoirActionPayload;
import gg.echelon.harbor.network.ComptoirDataPayload;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameRules;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.literal;

/**
 * CARGO LOURD — PHASE 3 « Cargo &amp; tension du retour ». Le loot de forte valeur
 * cesse d'être un simple objet : il devient un ENJEU à ramener. Deux sources
 * réutilisées deviennent des cargos :
 * <ul>
 *   <li>le COFFRE D'OR déterré ({@code HarborBlocks.GOLDEN_TREASURE},
 *       {@link gg.echelon.harbor.item.TreasureMapItem}) → faction CARTOGRAPHES ;</li>
 *   <li>l'AQUARIUM PORTABLE PLEIN ({@code HarborRanch.PORTABLE_AQUARIUM} contenant
 *       des bocaux) → faction CHASSEURS DE PRIMES.</li>
 * </ul>
 *
 * <p>Porter un cargo (main OU inventaire) applique des MALUS : blocage des
 * téléportations ({@link #blocksTeleport}, hooké dans Homes/Spawn/Warps/Anchorage/
 * Teleports) — <b>le retour se fait à la voile</b> — et un malus de vitesse
 * (Slowness, léger dans la capacité de coque, aggravé en surcharge). Un HUD
 * actionbar rappelle « cargo lourd — rentre au port ». La VALEUR est scellée
 * SERVEUR (NBT), non modifiable client.</p>
 *
 * <p>Mourir en portant un cargo ne le PERD pas : il coule en ÉPAVE FLOTTANTE
 * PUBLIQUE ({@link Graves#spawnPublicWreck}) que n'importe qui peut rafler — la
 * tension du retour. Enregistré AVANT {@link Graves} pour capter le cargo en
 * premier.</p>
 */
public final class Cargo {

    /** sous-compound NBT scellé serveur : {@code u} = valeur/unité, {@code f} = faction. */
    private static final String TAG = "HarborCargo";
    /** valeur CoinZ par bocal dans un aquarium plein. */
    private static final int AQUARIUM_PER_BOCAL = 60;
    /** valeur CoinZ par défaut d'une unité de Butin doré (si non scellée). */
    private static final long TREASURE_DEFAULT_UNIT = 200L;

    /** dernier état HUD envoyé par joueur (packé {@code count<<32 | cap}) : le HUD
     *  cargo n'est ré-émis QUE sur changement (pas de spam réseau par tick). */
    private static final Map<UUID, Long> LAST_HUD = new HashMap<>();

    private Cargo() {}

    public static void init() {
        // ── écran COMPTOIR : data S2C + action C2S + HUD cargo S2C ──────
        PayloadTypeRegistry.playS2C().register(ComptoirDataPayload.ID, ComptoirDataPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(CargoHudPayload.ID, CargoHudPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(ComptoirActionPayload.ID, ComptoirActionPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(ComptoirActionPayload.ID, (payload, ctx) ->
                ctx.server().execute(() -> handleAction(ctx.player(), payload.op())));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, srv) ->
                LAST_HUD.remove(handler.player.getUuid()));

        // ── MORT EN PORTANT UN CARGO → ÉPAVE PUBLIQUE ───────────────────
        // Enregistré AVANT Graves (cf. Harbor#onInitialize) : on détache le
        // cargo en premier, la tombe personnelle prend le reste. Le loot n'est
        // pas perdu, mais il coule en épave que TOUT LE MONDE peut piller.
        ServerLivingEntityEvents.ALLOW_DEATH.register((entity, source, amount) -> {
            if (!(entity instanceof ServerPlayerEntity pl)) return true;
            ServerWorld world = pl.getServerWorld();
            if (world.getGameRules().getBoolean(GameRules.KEEP_INVENTORY)) return true;
            List<ItemStack> cargo = new ArrayList<>();
            var inv = pl.getInventory();
            for (int i = 0; i < inv.size(); i++) {
                ItemStack st = inv.getStack(i);
                if (st.isEmpty() || !isCargo(st)) continue;
                cargo.add(st.copy());
                inv.setStack(i, ItemStack.EMPTY);   // transfert atomique (pas de dup)
            }
            if (!cargo.isEmpty()) {
                Graves.spawnPublicWreck(world, pl.getX(), pl.getY(), pl.getZ(), cargo,
                        pl.getGameProfile().getName());
            }
            return true;
        });

        // ── TICK 1/s : malus + HUD SDF (sur changement) + menaces ───────
        ServerTickEvents.END_SERVER_TICK.register(srv -> {
            if (srv.getTicks() % 20 != 0) return;
            for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
                int n = countCargo(pl);
                int cap = HullTiers.cargoCapacity(pl.getUuid());
                // HUD cargo : indicateur SDF discret (cf. jauge de soif). Émis
                // UNIQUEMENT quand count OU cap change ; count=0 masque le HUD.
                long packed = ((long) n << 32) | (cap & 0xFFFFFFFFL);
                Long prev = LAST_HUD.get(pl.getUuid());
                if (prev == null || prev != packed) {
                    LAST_HUD.put(pl.getUuid(), packed);
                    ServerPlayNetworking.send(pl, new CargoHudPayload(n, cap));
                }
                if (n <= 0) continue;
                // malus de vitesse : léger dans la capacité, aggravé en surcharge
                int over = Math.max(0, n - cap);
                int amp = Math.min(3, over);   // Lenteur I..IV
                pl.addStatusEffect(new StatusEffectInstance(StatusEffects.SLOWNESS,
                        40, amp, true, false, false));
                // menaces : le poids attire les prédateurs et la colère de la mer
                if (Rafts.isSeaWorld(pl.getServerWorld())
                        && (pl.isTouchingWater() || (pl.hasVehicle() && pl.getVehicle().isTouchingWater()))) {
                    SeaEvents.cargoMenace(pl, n);
                }
            }
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(literal("comptoir").executes(ctx -> {
                    sendComptoir(ctx.getSource().getPlayer(), true, (byte) 0);
                    return 1;
                })));
    }

    // ── identité / valeur scellée ───────────────────────────────────────
    public static boolean isCargo(ItemStack st) {
        if (st == null || st.isEmpty()) return false;
        if (st.isOf(HarborBlocks.GOLDEN_TREASURE)) return true;
        if (st.getItem() == HarborRanch.PORTABLE_AQUARIUM) return aquariumEntries(st) > 0;
        return false;
    }

    /** nombre de bocaux dans un aquarium portable (lecture NBT, sans registre). */
    private static int aquariumEntries(ItemStack st) {
        NbtComponent nc = st.get(DataComponentTypes.CUSTOM_DATA);
        if (nc == null) return 0;
        return nc.copyNbt().getList("Items", NbtElement.COMPOUND_TYPE).size();
    }

    /** le sous-compound scellé (vide si absent). */
    private static NbtCompound seal(ItemStack st) {
        NbtComponent nc = st.get(DataComponentTypes.CUSTOM_DATA);
        return nc == null ? new NbtCompound() : nc.copyNbt().getCompound(TAG);
    }

    /** faction ACHETEUSE (scellée par l'item ; défaut par type de cargo). */
    public static Reputation.Faction faction(ItemStack st) {
        NbtCompound s = seal(st);
        if (s.contains("f")) {
            int f = Math.max(0, Math.min(Reputation.COUNT - 1, s.getInt("f")));
            return Reputation.Faction.values()[f];
        }
        return st.isOf(HarborBlocks.GOLDEN_TREASURE)
                ? Reputation.Faction.CARTOGRAPHERS : Reputation.Faction.BOUNTY;
    }

    /** valeur SCELLÉE serveur (CoinZ). Trésor = unité×count ; aquarium = somme. */
    public static long value(ItemStack st) {
        if (st.isOf(HarborBlocks.GOLDEN_TREASURE)) {
            NbtCompound s = seal(st);
            long unit = s.contains("u") ? s.getLong("u") : TREASURE_DEFAULT_UNIT;
            return unit * st.getCount();
        }
        if (st.getItem() == HarborRanch.PORTABLE_AQUARIUM) {
            return (long) AQUARIUM_PER_BOCAL * aquariumEntries(st);
        }
        return 0;
    }

    /** scelle une pile de Butin doré à la valeur tirée (appelé au déterrage). */
    public static void sealTreasure(ItemStack st, net.minecraft.util.math.random.Random rnd) {
        NbtComponent nc = st.get(DataComponentTypes.CUSTOM_DATA);
        NbtCompound root = nc == null ? new NbtCompound() : nc.copyNbt();
        NbtCompound tag = new NbtCompound();
        tag.putLong("u", 180 + rnd.nextInt(81));   // 180..260 CoinZ / unité
        tag.putInt("f", Reputation.Faction.CARTOGRAPHERS.ordinal());
        root.put(TAG, tag);
        st.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(root));
    }

    // ── malus / no-TP ───────────────────────────────────────────────────
    public static boolean carrying(ServerPlayerEntity pl) { return countCargo(pl) > 0; }

    public static int countCargo(ServerPlayerEntity pl) {
        if (pl == null) return 0;
        int n = 0;
        var inv = pl.getInventory();
        for (int i = 0; i < inv.size(); i++) if (isCargo(inv.getStack(i))) n++;
        return n;
    }

    /** garde no-TP : renvoie {@code true} (+ message actionbar) si un cargo est porté. */
    public static boolean blocksTeleport(ServerPlayerEntity pl) {
        if (pl == null || !carrying(pl)) return false;
        pl.sendMessage(Text.translatable("harbor.cargo.notp").setStyle(Chat.style(0xE0645A)), true);
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.BLOCK_NOTE_BLOCK_BASS.value(), SoundCategory.PLAYERS, 0.5f, 0.6f);
        return true;
    }

    // ── COMPTOIR : écran (data S2C) + dépôt (action C2S) ────────────────
    /** action de l'écran comptoir : op 1 = déposer TOUT le cargo. Autorité
     *  serveur : on RE-VÉRIFIE la proximité d'un terminal avant de créditer. */
    private static void handleAction(ServerPlayerEntity pl, byte op) {
        if (pl == null) return;
        if (op == 1) {
            if (!nearComptoir(pl)) {
                pl.sendMessage(Text.translatable("harbor.cargo.no_terminal").setStyle(Chat.style(0xE0645A)), true);
                pl.getServerWorld().playSound(null, pl.getBlockPos(),
                        SoundEvents.BLOCK_NOTE_BLOCK_BASS.value(), SoundCategory.PLAYERS, 0.7f, 0.6f);
            } else {
                sell(pl);
            }
        }
        sendComptoir(pl, false, (byte) 0);   // rafraîchit l'écran (l'onglet reste client)
    }

    /** envoie l'état complet du comptoir (cargo + 3 factions) à l'écran.
     *  {@code tab} = onglet initial appliqué SEULEMENT à l'ouverture. */
    public static void sendComptoir(ServerPlayerEntity pl, boolean open, byte tab) {
        if (pl == null) return;
        int count = countCargo(pl);
        long payout = previewPayout(pl);
        int n = Reputation.COUNT;
        int[] pts = new int[n], tier = new int[n], curMin = new int[n], nextMin = new int[n];
        for (Reputation.Faction f : Reputation.Faction.values()) {
            int i = f.ordinal();
            int p = Reputation.points(pl.getUuid(), f);
            int t = Reputation.tierOf(p);
            pts[i] = p;
            tier[i] = t;
            curMin[i] = Reputation.tierMin(t);
            nextMin[i] = t >= Reputation.MAX_TIER ? -1 : Reputation.tierMin(t + 1);
        }
        ServerPlayNetworking.send(pl, new ComptoirDataPayload(open, tab,
                CoinZ.balance(pl.getUuid()), nearComptoir(pl), count, payout,
                pts, tier, curMin, nextMin));
    }

    /** paiement CoinZ estimé si on déposait maintenant (mêmes facteurs que
     *  {@link #sell}, SANS muter l'inventaire) — pour l'aperçu de l'écran. */
    private static long previewPayout(ServerPlayerEntity pl) {
        ServerWorld world = pl.getServerWorld();
        float living = 0.9f + 0.3f * Waves.energy(world);
        long total = 0;
        var inv = pl.getInventory();
        for (int i = 0; i < inv.size(); i++) {
            ItemStack st = inv.getStack(i);
            if (st.isEmpty() || !isCargo(st)) continue;
            total += Math.round((double) value(st) * living * Ranks.sellBonus(pl.getUuid())
                    * Research.sellBonus(pl.getUuid()) * Prestige.sellBonus(pl.getUuid()));
        }
        return total;
    }

    /**
     * Vend TOUT le cargo porté au Comptoir : appelé par le terminal HarborOS
     * ({@link gg.echelon.harbor.block.ComputerBlock}, déjà validé « signal »)
     * sans re-vérifier la proximité. C'est LE débouché du cargo lourd.
     */
    public static int sellCargoHere(ServerPlayerEntity pl) {
        return pl == null ? 0 : sell(pl);
    }

    private static int sell(ServerPlayerEntity pl) {
        var inv = pl.getInventory();
        ServerWorld world = pl.getServerWorld();
        float living = 0.9f + 0.3f * Waves.energy(world);   // mers dures = cargo plus cher
        long totalCoin = 0;
        int[] repByFaction = new int[Reputation.COUNT];
        int sold = 0;
        for (int i = 0; i < inv.size(); i++) {
            ItemStack st = inv.getStack(i);
            if (st.isEmpty() || !isCargo(st)) continue;
            long base = value(st);
            Reputation.Faction f = faction(st);
            // TRANSFERT ATOMIQUE (anti-dupe) : on VIDE d'abord la source, on crédite ensuite.
            if (st.getItem() == HarborRanch.PORTABLE_AQUARIUM) {
                // l'aquarium (outil réutilisable) reste ; seul son contenu est vendu.
                st.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(new NbtCompound()));
            } else {
                inv.setStack(i, ItemStack.EMPTY);
            }
            long pay = Math.round((double) base * living * Ranks.sellBonus(pl.getUuid())
                    * Research.sellBonus(pl.getUuid()) * Prestige.sellBonus(pl.getUuid()));  // PHASE 5
            CoinZ.add(pl.getUuid(), pay);
            totalCoin += pay;
            repByFaction[f.ordinal()] += (int) Math.max(1, base / 8);
            sold++;
        }
        if (sold == 0) {
            pl.sendMessage(Text.translatable("harbor.cargo.empty").setStyle(Chat.style(0x9AB0C8)), false);
            return 0;
        }
        // CÉRÉMONIE : message + son + gerbe + barres de réputation qui se remplissent
        pl.sendMessage(Text.translatable("harbor.cargo.sold", sold).setStyle(Chat.style(0x5AE68C))
                .append(Text.literal("  +").setStyle(Chat.style(0xFFD060)))
                .append(CoinZ.display(totalCoin)), false);
        world.playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_PLAYER_LEVELUP, SoundCategory.PLAYERS, 0.9f, 1.2f);
        world.spawnParticles(ParticleTypes.HAPPY_VILLAGER, pl.getX(), pl.getY() + 1, pl.getZ(), 28, 0.6, 0.7, 0.6, 0.05);
        for (Reputation.Faction f : Reputation.Faction.values()) {
            int gain = repByFaction[f.ordinal()];
            if (gain > 0) Reputation.add(pl, f, gain);
        }
        // PHASE 5 : les ventes de cargo au comptoir sont un ACCOMPLISSEMENT (rang)
        Ranks.addAchievement(pl, Ranks.ACH_CARGO * sold);
        return 1;
    }

    /** vrai s'il y a un terminal HarborOS (ComputerBlock + antenne, ciel dégagé) à portée.
     *  Public : réutilisé par la {@link Exchange bourse} (Phase 5). */
    public static boolean nearComptoir(ServerPlayerEntity pl) {
        ServerWorld w = pl.getServerWorld();
        BlockPos c = pl.getBlockPos();
        for (BlockPos p : BlockPos.iterate(c.add(-6, -3, -6), c.add(6, 3, 6))) {
            if (!(w.getBlockState(p).getBlock() instanceof ComputerBlock)) continue;
            for (BlockPos a : BlockPos.iterate(p.add(-10, -4, -10), p.add(10, 10, 10))) {
                if (w.getBlockState(a).getBlock() instanceof AntennaBlock && w.isSkyVisible(a.up())) return true;
            }
        }
        return false;
    }
}
