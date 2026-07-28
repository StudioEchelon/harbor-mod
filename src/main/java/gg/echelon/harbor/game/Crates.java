package gg.echelon.harbor.game;

import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.network.CrateOpenPayload;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Random;

/**
 * CRATES — loot table interne pondérée (commun 60 / rare 25 / épique 12 /
 * légendaire 3). Le serveur tire le gain, envoie la bande "roulette" au
 * client, puis donne l'item APRÈS la durée de l'anim (sync par ticks).
 */
public final class Crates {

    /** durée de l'anim client (ticks) : le give attend la révélation. */
    public static final int TOTAL_TICKS = 88;   // ~4,4 s
    public static final int REEL_LEN = 44;      // items défilés
    public static final int WIN_INDEX = 38;     // position d'arrêt

    // raretés : 0 commun, 1 rare, 2 épique, 3 légendaire
    private record Entry(Item item, int count, int rarity, int weight) {}

    private static final List<Entry> TABLE = new ArrayList<>();
    private static final Random RNG = new Random();
    private static final List<Pending> PENDING = new ArrayList<>();

    private record Pending(ServerPlayerEntity player, ItemStack stack, int rarity, long giveAt) {}

    private Crates() {}

    public static void init() {
        PayloadTypeRegistry.playS2C().register(CrateOpenPayload.ID, CrateOpenPayload.CODEC);

        // ── table interne (poids par rareté : 60 / 25 / 12 / 3) ──────
        // commun — quantités remontées (même table, mêmes poids : seule la
        // générosité par tirage change, la rareté relative est inchangée).
        add(HarborBlocks.BANANA, 16, 0, 16);
        add(HarborBlocks.RUM_BOTTLE, 5, 0, 14);
        add(HarborBlocks.CANTEEN, 1, 0, 10);   // maxCount(1) : la gourde ne s'empile pas
        add(HarborBlocks.FISHING_NET_ITEM, 3, 0, 10);
        add(HarborBlocks.ECHELONIUM, 4, 0, 10);
        // rare
        add(HarborBlocks.ZIRCON_INGOT, 5, 1, 8);
        add(HarborBlocks.HARPOON, 1, 1, 6);
        add(HarborBlocks.PIRATE_PISTOL, 1, 1, 6);
        add(HarborBlocks.TREASURE_MAP, 1, 1, 5);
        // rare — clé rouillée : ouvre les BARILS VERROUILLÉS dérivants
        add(gg.echelon.harbor.item.HarborKeys.RUSTY_KEY, 1, 1, 6);
        // rare — jeton de laboratoire ~3 % (3/103) : une amélioration gratuite
        // et instantanée au labo (clic droit pour créditer)
        add(gg.echelon.harbor.HarborNewItems.LAB_TOKEN, 1, 1, 3);
        // épique
        add(HarborBlocks.HARPOON_GUN, 1, 2, 4);
        add(HarborBlocks.TROMBLON, 1, 2, 3);
        add(HarborBlocks.CANNON_ITEM, 1, 2, 3);
        add(HarborBlocks.ZIRCON_CHESTPLATE, 1, 2, 2);
        // légendaire
        add(HarborBlocks.GOLDEN_TREASURE, 1, 3, 2);
        add(HarborBlocks.OFFSHORE_RIG_ITEM, 1, 3, 1);

        // give différé : synchro avec la fin de l'anim client
        Perf.tick("caisses", server -> {
            if (PENDING.isEmpty()) return;
            long now = server.getOverworld().getTime();
            for (Iterator<Pending> it = PENDING.iterator(); it.hasNext(); ) {
                Pending p = it.next();
                // garde-fou : une entrée dont l'échéance est aberrante (horloge
                // déplacée par une commande /time, monde rechargé…) ne doit jamais
                // retenir un joueur indéfiniment.
                if (now < p.giveAt() && p.giveAt() - now <= 20 * 60) continue;
                it.remove();
                // BUG : l'instance mémorisée devient périmée si le joueur MEURT et
                // respawn pendant l'anim (nouvelle ServerPlayerEntity) — l'item
                // partait dans l'inventaire d'une entité retirée. Et un déconnecté
                // perdait sa récompense (clé consommée, rien reçu). On re-résout
                // par UUID : instance FRAÎCHE, et à défaut drop au pied de la caisse.
                ServerPlayerEntity live = server.getPlayerManager().getPlayer(p.player().getUuid());
                if (live == null) {
                    var w = p.player().getServerWorld();
                    var at = p.player().getBlockPos();
                    w.spawnEntity(new net.minecraft.entity.ItemEntity(w,
                            at.getX() + 0.5, at.getY() + 1.0, at.getZ() + 0.5, p.stack().copy()));
                    continue;
                }
                live.getInventory().offerOrDrop(p.stack().copy());
                live.getServerWorld().playSound(null, live.getBlockPos(),
                        SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundCategory.PLAYERS, 0.9f,
                        p.rarity() >= 2 ? 1.0f : 1.2f);
                if (p.rarity() >= 2) {   // annonce stylée épique/légendaire
                    String gem = p.rarity() == 3 ? "💎" : "✦";
                    Formatting col = p.rarity() == 3 ? Formatting.GOLD : Formatting.LIGHT_PURPLE;
                    server.getPlayerManager().broadcast(Text.literal(gem + " ")
                            .formatted(col)
                            .append(Text.literal(p.player().getName().getString()).formatted(Formatting.BOLD, col))
                            .append(Text.literal(" gagne ").formatted(col))
                            .append(p.stack().getName().copy().formatted(Formatting.BOLD, col))
                            .append(Text.literal(" dans une crate !").formatted(col)), false);
                }
            }
        });
    }

    private static void add(Item item, int count, int rarity, int weight) {
        TABLE.add(new Entry(item, count, rarity, weight));
    }

    /** Donne des clés (hook loot/vote/commande). */
    public static void giveKey(ServerPlayerEntity player, int count) {
        player.getInventory().offerOrDrop(new ItemStack(HarborBlocks.CRATE_KEY, count));
    }

    /** Ouverture : tirage, bande roulette, payload client, give différé. */
    public static void open(ServerPlayerEntity player, BlockPos pos) {
        Entry win = roll();
        Achievements.onCrateOpened(player, win.rarity());
        // bande : items tirés au même poids (crédible), gagnant à WIN_INDEX
        List<Identifier> reel = new ArrayList<>(REEL_LEN);
        for (int i = 0; i < REEL_LEN; i++) {
            Entry e = i == WIN_INDEX ? win : roll();
            reel.add(Registries.ITEM.getId(e.item()));
        }
        ServerPlayNetworking.send(player,
                new CrateOpenPayload(pos, (byte) win.rarity(), WIN_INDEX, reel));
        player.getServerWorld().playSound(null, pos, SoundEvents.BLOCK_CHEST_OPEN,
                SoundCategory.BLOCKS, 0.8f, 0.8f);
        // BUG : l'échéance était calculée sur l'horloge du MONDE DU JOUEUR, mais
        // comparée à celle de l'OVERWORLD dans le tick. Les mondes-radeau Fantasy
        // ont leur propre horloge (setShouldTickTime + setTickWhenEmpty(false)),
        // qui DÉRIVE de l'overworld et se fige quand le monde est vide → l'entrée
        // n'expirait jamais et retenait le ServerPlayerEntity (donc son monde et
        // ses chunks) à vie. On utilise la même horloge des deux côtés.
        PENDING.add(new Pending(player, new ItemStack(win.item(), win.count()), win.rarity(),
                player.getServer().getOverworld().getTime() + TOTAL_TICKS));
    }

    private static Entry roll() {
        int total = TABLE.stream().mapToInt(Entry::weight).sum();
        int r = RNG.nextInt(total);
        for (Entry e : TABLE) {
            r -= e.weight();
            if (r < 0) return e;
        }
        return TABLE.get(0);
    }
}
