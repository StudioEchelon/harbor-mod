package gg.echelon.harbor.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.network.AchievementsDataPayload;
import gg.echelon.harbor.network.AchievementToastPayload;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.stat.Stats;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.literal;

/**
 * ACHIEVEMENTS — l'arbre à 100 succès de Harbor, 8 branches. Chaque succès
 * s'ancre sur une mécanique RÉELLE déjà trackée ailleurs (Logbook, Ranks,
 * Research, Reputation, Bestiary, Clans, Prestige…) — cette classe ne fait
 * QUE lire ces compteurs et déclarer le franchissement d'un seuil, sauf
 * pour une poignée de compteurs qui n'existaient nulle part ailleurs
 * (CoinZ gagné/dépensé cumulés, ouvertures de caisse, kits réclamés,
 * variantes de débris ramassées, types de donjon nettoyés) — ceux-là
 * vivent ici, dans {@link Entry}, et sont incrémentés par des hooks à sens
 * unique posés dans les fichiers concernés.
 *
 * <p>Persistance : bitset sur 2 {@code long} (128 bits, 100 utilisés),
 * pattern JSON identique à {@link Logbook}. Scan périodique (5 s) pour les
 * succès à seuil "vivant ailleurs" ; déclenchement direct dans les hooks
 * pour les compteurs propres à cette classe.
 */
public final class Achievements {

    public record Ach(int branch, String icon, String name, String desc, int keys, int emeralds, int coinz) {}

    // ── LES 8 BRANCHES ──────────────────────────────────────────────────
    public static final String[] BRANCH_NAMES = {
            "Voile", "Abysses", "Bestiaire", "Pêche & Butin",
            "Équipage", "Fortune", "Savoir", "Légende",
    };
    public static final String[] BRANCH_ICONS = {"⛵", "🌑", "🐟", "🎣", "⚔", "⛃", "🔭", "👑"};
    public static final int BRANCH_COUNT = BRANCH_NAMES.length;

    // ── LA TABLE : 100 succès, dans l'ordre de leur id (0-99) ────────────
    public static final Ach[] ACH = {
            // ═══ 0 · VOILE (0-7) — distance cumulée en mer, Logbook.distM ═══
            new Ach(0, "⛵", "Le large a un goût", "Parcours 1 000 blocs en mer.", 0, 2, 0),
            new Ach(0, "⛵", "Nez dans le vent", "Parcours 5 000 blocs en mer.", 1, 4, 0),
            new Ach(0, "⛵", "Loin des côtes", "Parcours 15 000 blocs en mer.", 1, 4, 0),
            new Ach(0, "⛵", "Les cartes ne suffisent plus", "Parcours 50 000 blocs en mer.", 1, 8, 0),
            new Ach(0, "⛵", "Sillage sans fin", "Parcours 150 000 blocs en mer.", 1, 8, 0),
            new Ach(0, "⛵", "Plus d'attaches", "Parcours 500 000 blocs en mer.", 2, 16, 0),
            new Ach(0, "⛵", "Le sextant est un ami", "Parcours 1 500 000 blocs en mer.", 2, 16, 500),
            new Ach(0, "⛵", "Compte plus les milles", "Parcours 5 000 000 blocs en mer.", 3, 32, 2000),

            // ═══ 1 · ABYSSES (8-13) — profondeur max, Logbook.depthM ═══
            new Ach(1, "🌑", "L'eau se refroidit", "Descends à 10 m de profondeur.", 0, 2, 0),
            new Ach(1, "🌑", "Plus de lumière du jour", "Descends à 20 m de profondeur.", 1, 4, 0),
            new Ach(1, "🌑", "Pression dans les oreilles", "Descends à 30 m de profondeur.", 1, 4, 0),
            new Ach(1, "🌑", "Le silence des abysses", "Touche le plancher, à 38 m sous les vagues.", 1, 8, 0),
            new Ach(1, "🌑", "Ce que le soleil ne voit jamais", "Creuse le plancher océanique jusqu'à 50 m.", 2, 16, 0),
            new Ach(1, "🌑", "Fond connu", "Atteins 60 m — là où même la pierre s'arrête.", 3, 32, 1500),

            // ═══ 2 · BESTIAIRE (14-30) — Species découvertes, krakens/requins, régions ═══
            new Ach(2, "🐟", "Premier éclat", "Capture ta première Lanterne des abysses.", 0, 2, 0),
            new Ach(2, "🐟", "Œil dans le noir", "Capture ton premier Angler des abysses.", 1, 4, 0),
            new Ach(2, "🐟", "Classique du port", "Capture ton premier Cabillaud.", 0, 2, 0),
            new Ach(2, "🐟", "Rose et argent", "Capture ton premier Saumon.", 0, 2, 0),
            new Ach(2, "🐟", "Kaléidoscope", "Capture ton premier Poisson tropical.", 0, 2, 0),
            new Ach(2, "🐟", "Écailles givrées", "Capture ton premier Hareng des glaces.", 1, 4, 0),
            new Ach(2, "🐟", "Vert profond", "Capture ton premier Dard de jade.", 1, 4, 0),
            new Ach(2, "🐟", "Lanterne vivante", "Capture ta première Lanterne scintillante.", 1, 8, 0),
            new Ach(2, "🐟", "Ce qui mord dans le vide", "Capture ton premier Angler du néant.", 2, 16, 0),
            new Ach(2, "🐙", "Premier sang de kraken", "Terrasse ton premier kraken.", 1, 4, 0),
            new Ach(2, "🐙", "Chasseur de légendes confirmé", "Terrasse 10 krakens.", 2, 16, 0),
            new Ach(2, "🐙", "Le kraken te connaît par ton nom", "Terrasse 50 krakens.", 3, 32, 1000),
            new Ach(2, "🦈", "Respect", "Terrasse ton premier requin.", 0, 2, 0),
            new Ach(2, "🦈", "Les requins évitent ton sillage", "Terrasse 10 requins.", 1, 8, 0),
            new Ach(2, "🦈", "Roi du récif", "Terrasse 50 requins.", 3, 32, 0),
            new Ach(2, "📖", "Carnet bien rempli", "Complète le bestiaire d'une région entière.", 1, 8, 0),
            new Ach(2, "📖", "Rien ne t'a échappé", "Complète le bestiaire des 5 régions.", 3, 32, 1500),

            // ═══ 3 · PÊCHE & BUTIN (31-43) — Stats.FISH_CAUGHT, Crates, DriftEntity ═══
            new Ach(3, "🎣", "La canne chauffe", "Pêche 25 poissons à la canne.", 0, 2, 0),
            new Ach(3, "🎣", "Le poisson-appât n'a plus de secret", "Pêche 100 poissons.", 1, 4, 0),
            new Ach(3, "🎣", "Le port te reconnaît au bruit du seau", "Pêche 500 poissons.", 1, 8, 0),
            new Ach(3, "🎣", "Plus de poissons que de joueurs sur le serveur", "Pêche 2 000 poissons.", 2, 16, 0),
            new Ach(3, "🎣", "Marché saturé", "Pêche 10 000 poissons.", 3, 32, 500),
            new Ach(3, "🗝", "Premier tirage", "Ouvre ta première caisse.", 0, 2, 0),
            new Ach(3, "🗝", "La main qui ne tremble plus", "Ouvre 10 caisses.", 1, 4, 0),
            new Ach(3, "🗝", "Collectionneur compulsif", "Ouvre 50 caisses.", 1, 8, 0),
            new Ach(3, "🗝", "Le hasard te doit des excuses", "Ouvre 200 caisses.", 3, 32, 0),
            new Ach(3, "💎", "Jackpot", "Obtiens ta première récompense légendaire de caisse.", 1, 8, 0),
            new Ach(3, "💎", "Ce n'était pas de la chance", "Obtiens 5 récompenses légendaires de caisse.", 3, 32, 1000),
            new Ach(3, "🌊", "Un peu de tout", "Ramasse 5 variantes différentes de débris flottants.", 1, 4, 0),
            new Ach(3, "🌊", "Ratisseur de plage", "Ramasse les 9 variantes de débris flottants.", 2, 16, 500),

            // ═══ 4 · ÉQUIPAGE (44-54) — Clans, Rafts (équipage), Votes ═══
            new Ach(4, "⚔", "Un pour tous", "Rejoins ou fonde un clan.", 0, 2, 0),
            new Ach(4, "⚔", "Le clan grandit", "Ton clan atteint 100 points.", 1, 4, 0),
            new Ach(4, "⚔", "Nom gravé sur la coque", "Ton clan atteint 1 000 points.", 2, 16, 0),
            new Ach(4, "🏆", "Première victoire collective", "Ton clan remporte un événement.", 1, 4, 0),
            new Ach(4, "🏆", "Machine de guerre", "Ton clan remporte 10 événements.", 3, 32, 0),
            new Ach(4, "⛵", "Pont bondé", "Invite 3 membres sur ton raft.", 1, 4, 0),
            new Ach(4, "⛵", "Complet", "Invite 8 membres sur ton raft — équipage au complet.", 1, 8, 0),
            new Ach(4, "🗳", "Merci pour le soutien", "Vote une première fois pour Harbor.", 0, 2, 0),
            new Ach(4, "🗳", "Fidèle du site", "Vote 10 fois pour Harbor.", 1, 8, 0),
            new Ach(4, "🗳", "Ambassadeur du port", "Vote 50 fois pour Harbor.", 3, 32, 500),
            new Ach(4, "⚔", "Pilier du clan", "Cumule 500 points de contribution personnelle à ton clan.", 2, 16, 0),

            // ═══ 5 · FORTUNE (55-64) — CoinZ, Market, Kits (compteurs propres) ═══
            new Ach(5, "⛃", "Premier salaire", "Gagne tes premiers CoinZ.", 0, 2, 0),
            new Ach(5, "⛃", "Bas de laine", "Gagne 1 000 CoinZ au total.", 1, 4, 0),
            new Ach(5, "⛃", "Le port te fait crédit", "Gagne 10 000 CoinZ au total.", 1, 8, 0),
            new Ach(5, "⛃", "Fortune de flibustier", "Gagne 100 000 CoinZ au total.", 2, 16, 0),
            new Ach(5, "⛃", "Millionnaire du port", "Gagne 1 000 000 CoinZ au total.", 3, 32, 0),
            new Ach(5, "💸", "Dépensier assumé", "Dépense 5 000 CoinZ au total.", 1, 8, 0),
            new Ach(5, "📜", "Premier contrat", "Gagne ton premier crédit de marché.", 0, 2, 0),
            new Ach(5, "📜", "Gros négociant", "Cumule 500 crédits de marché.", 2, 16, 0),
            new Ach(5, "🎁", "Kit du jour", "Réclame ton premier kit.", 0, 2, 0),
            new Ach(5, "🎁", "Habitué du comptoir", "Réclame 10 kits.", 1, 8, 0),

            // ═══ 6 · SAVOIR (65-84) — Ranks, Research, Reputation, Homes, Cosmetics ═══
            new Ach(6, "⚓", "Matelot", "Atteins le rang Matelot.", 0, 2, 0),
            new Ach(6, "☸", "Quartier-Maître", "Atteins le rang Quartier-Maître.", 1, 4, 0),
            new Ach(6, "⚔", "Canonnier", "Atteins le rang Canonnier.", 1, 4, 0),
            new Ach(6, "✦", "Second", "Atteins le rang Second.", 1, 8, 0),
            new Ach(6, "★", "Capitaine", "Atteins le rang Capitaine.", 1, 8, 0),
            new Ach(6, "☠", "Corsaire", "Atteins le rang Corsaire.", 2, 16, 0),
            new Ach(6, "♛", "Légende des Mers", "Atteins le rang le plus haut.", 3, 32, 2000),
            new Ach(6, "⛏", "Maître mineur", "Débloque tous les nœuds de la branche Mineur.", 1, 8, 0),
            new Ach(6, "🪓", "Maître bûcheron", "Débloque tous les nœuds de la branche Bûcheron.", 1, 8, 0),
            new Ach(6, "🎣", "Maître pêcheur", "Débloque tous les nœuds de la branche Pêcheur.", 1, 8, 0),
            new Ach(6, "⚔", "Maître chasseur", "Débloque tous les nœuds de la branche Chasseur.", 1, 8, 0),
            new Ach(6, "🧭", "Maître naufrageur", "Débloque tous les nœuds de la branche Naufrageur.", 1, 8, 0),
            new Ach(6, "🔭", "Savoir total", "Débloque les 25 nœuds de recherche.", 3, 32, 1500),
            new Ach(6, "☠", "Craint des naufrageurs", "Atteins la réputation maximale chez les Naufrageurs.", 2, 16, 0),
            new Ach(6, "⚔", "Prime la plus recherchée", "Atteins la réputation maximale chez les Chasseurs de primes.", 2, 16, 0),
            new Ach(6, "🗺", "Les cartes portent ton nom", "Atteins la réputation maximale chez les Cartographes.", 2, 16, 0),
            new Ach(6, "🏠", "Un port d'attache", "Pose ton premier ancrage.", 0, 2, 0),
            new Ach(6, "🏠", "Collectionneur de rivages", "Pose 5 ancrages différents.", 1, 8, 0),
            new Ach(6, "👒", "Un peu de style", "Débloque ton premier cosmétique.", 0, 2, 0),
            new Ach(6, "👒", "Garde-robe bien fournie", "Débloque 15 cosmétiques.", 1, 8, 0),

            // ═══ 7 · LÉGENDE (85-99) — Donjons, streak, temps de jeu, Prestige, communauté ═══
            new Ach(7, "🏰", "Premier assaut", "Termine ton premier donjon.", 0, 2, 0),
            new Ach(7, "🏰", "Habitué des cales", "Termine 10 donjons.", 1, 8, 0),
            new Ach(7, "🏰", "Vétéran des arènes", "Termine 50 donjons.", 2, 16, 0),
            new Ach(7, "🏰", "Fléau des donjons", "Termine 200 donjons.", 3, 32, 1000),
            new Ach(7, "🗝", "Touche-à-tout", "Termine 5 types de donjons différents.", 1, 8, 0),
            new Ach(7, "🗝", "Les dix ont cédé", "Termine les 10 types de donjons.", 3, 32, 2000),
            new Ach(7, "📅", "Série de la semaine", "Connecte-toi 7 jours d'affilée.", 1, 8, 0),
            new Ach(7, "📅", "Habitude de vie", "Connecte-toi 30 jours d'affilée.", 3, 32, 1000),
            new Ach(7, "⌛", "Un jour entier en mer", "Cumule 24 h de temps de jeu.", 1, 4, 0),
            new Ach(7, "⌛", "Le port comme seconde maison", "Cumule 100 h de temps de jeu.", 2, 16, 0),
            new Ach(7, "⌛", "Une vie sur l'eau", "Cumule 500 h de temps de jeu.", 3, 32, 2500),
            new Ach(7, "🌟", "Première étoile", "Obtiens ta première étoile de prestige.", 2, 16, 500),
            new Ach(7, "🌟", "Cinq étoiles au mât", "Obtiens 5 étoiles de prestige.", 3, 32, 2000),
            new Ach(7, "♛", "Dix étoiles, une légende", "Obtiens 10 étoiles de prestige.", 5, 64, 5000),
            new Ach(7, "🤝", "Plein équipage à bord", "Sois en ligne en même temps qu'au moins 10 autres joueurs.", 1, 8, 0),
    };

    public static final int TOTAL = ACH.length;   // 100

    // ── état par joueur ───────────────────────────────────────────────
    private static final class Entry {
        long[] bits = new long[2];       // 128 bits, 100 utilisés
        long coinzEarned, coinzSpent;    // compteurs lifetime (n'existent nulle part ailleurs)
        int crateOpens, crateLegendaries;
        int kitsClaimed;
        int driftVariants;               // bitmask des 10 variantes de DriftEntity
        int dungeonTypes;                // bitmask des types de donjon nettoyés (par joueur)
    }

    private static final Map<UUID, Entry> DATA = new HashMap<>();
    private static MinecraftServer server;
    private static boolean dirty;

    private Achievements() {}

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> { if (dirty) save(); });

        PayloadTypeRegistry.playS2C().register(AchievementsDataPayload.ID, AchievementsDataPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(AchievementToastPayload.ID, AchievementToastPayload.CODEC);
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> {
            var cmd = literal("succes").executes(ctx -> {
                ServerPlayerEntity pl = ctx.getSource().getPlayer();
                if (pl == null) return 0;
                scan(pl);
                sendData(pl);
                return 1;
            });
            dispatcher.register(cmd);
            dispatcher.register(literal("achievements").redirect(dispatcher.getRoot().getChild("succes")));
        });

        // scan périodique (5 s) des succès dont le compteur vit AILLEURS
        // (Logbook, Ranks, Research, Reputation, Bestiary, Clans, Prestige…)
        Perf.tick("succes", srv -> {
            if (srv.getTicks() % 100 != 0) return;
            for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) scan(pl);
            if (dirty && srv.getTicks() % 6000 == 0) { save(); dirty = false; }
        });

        // « plein équipage à bord » : vérifié à chaque connexion, pour tout le monde en ligne
        ServerPlayConnectionEvents.JOIN.register((handler, sender, srv) -> {
            if (srv.getPlayerManager().getPlayerList().size() >= 11) {   // le joueur + 10 autres
                for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) unlock(pl, 99);
            }
            scan(handler.player);
        });
    }

    // ── accès ────────────────────────────────────────────────────────
    private static Entry get(UUID id) { return DATA.computeIfAbsent(id, k -> new Entry()); }

    public static boolean isDone(UUID id, int idx) {
        Entry e = get(id);
        return (e.bits[idx >> 6] & (1L << (idx & 63))) != 0;
    }

    public static int doneCount(UUID id) {
        Entry e = get(id);
        return Long.bitCount(e.bits[0]) + Long.bitCount(e.bits[1]);
    }

    /** envoie l'état complet (ouvre/rafraîchit l'écran client). */
    public static void sendData(ServerPlayerEntity pl) {
        Entry e = get(pl.getUuid());
        ServerPlayNetworking.send(pl, new AchievementsDataPayload(e.bits[0], e.bits[1]));
    }

    /** débloque un succès (idempotent) : annonce + récompense. */
    public static void unlock(ServerPlayerEntity pl, int idx) {
        if (pl == null || idx < 0 || idx >= TOTAL) return;
        Entry e = get(pl.getUuid());
        if ((e.bits[idx >> 6] & (1L << (idx & 63))) != 0) return;
        e.bits[idx >> 6] |= 1L << (idx & 63);
        dirty = true;

        Ach a = ACH[idx];
        MutableText out = Text.literal("🏆 ").setStyle(Chat.style(0xFFD060))
                .append(Text.literal("Succès débloqué — ").setStyle(Chat.style(0xE8F5EC)))
                .append(Text.literal(a.icon() + " " + a.name()).setStyle(Chat.style(0x5AE68C)));
        if (a.keys() > 0) out.append(Text.literal("  +" + a.keys() + " clé" + (a.keys() > 1 ? "s" : ""))
                .setStyle(Chat.style(0xFFD060)));
        if (a.emeralds() > 0) out.append(Text.literal("  +" + a.emeralds() + " émeraudes")
                .setStyle(Chat.style(0x9BE8A7)));
        if (a.coinz() > 0) out.append(Text.literal("  +" + CoinZ.format(a.coinz()) + " CoinZ")
                .setStyle(Chat.style(0xFFD060)));
        pl.sendMessage(out, false);
        ServerPlayNetworking.send(pl, new AchievementToastPayload(a.name(), a.keys(), a.emeralds()));

        if (a.keys() > 0) Crates.giveKey(pl, a.keys());
        if (a.emeralds() > 0) pl.getInventory().offerOrDrop(new net.minecraft.item.ItemStack(
                net.minecraft.item.Items.EMERALD, a.emeralds()));
        if (a.coinz() > 0) CoinZ.add(pl.getUuid(), a.coinz());
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.ENTITY_PLAYER_LEVELUP, SoundCategory.PLAYERS, 0.8f, 1.6f);
    }

    // ── hooks : compteurs qui n'existent NULLE PART ailleurs ────────────
    public static void onCoinzEarned(UUID id, long n) {
        Entry e = get(id);
        e.coinzEarned += n;
        dirty = true;
        ServerPlayerEntity pl = onlinePlayer(id);
        if (pl == null) return;
        if (e.coinzEarned >= 1) unlock(pl, 55);
        if (e.coinzEarned >= 1_000) unlock(pl, 56);
        if (e.coinzEarned >= 10_000) unlock(pl, 57);
        if (e.coinzEarned >= 100_000) unlock(pl, 58);
        if (e.coinzEarned >= 1_000_000) unlock(pl, 59);
    }

    public static void onCoinzSpent(UUID id, long n) {
        Entry e = get(id);
        e.coinzSpent += n;
        dirty = true;
        ServerPlayerEntity pl = onlinePlayer(id);
        if (pl != null && e.coinzSpent >= 5_000) unlock(pl, 60);
    }

    public static void onCrateOpened(ServerPlayerEntity pl, int rarity) {
        if (pl == null) return;
        Entry e = get(pl.getUuid());
        e.crateOpens++;
        if (rarity >= 3) e.crateLegendaries++;
        dirty = true;
        if (e.crateOpens >= 1) unlock(pl, 36);
        if (e.crateOpens >= 10) unlock(pl, 37);
        if (e.crateOpens >= 50) unlock(pl, 38);
        if (e.crateOpens >= 200) unlock(pl, 39);
        if (e.crateLegendaries >= 1) unlock(pl, 40);
        if (e.crateLegendaries >= 5) unlock(pl, 41);
    }

    public static void onKitClaimed(ServerPlayerEntity pl) {
        if (pl == null) return;
        Entry e = get(pl.getUuid());
        e.kitsClaimed++;
        dirty = true;
        if (e.kitsClaimed >= 1) unlock(pl, 63);
        if (e.kitsClaimed >= 10) unlock(pl, 64);
    }

    public static void onDriftCollected(PlayerEntity pl, int variant) {
        if (!(pl instanceof ServerPlayerEntity sp) || variant < 0 || variant > 9) return;
        Entry e = get(sp.getUuid());
        e.driftVariants |= 1 << variant;
        dirty = true;
        // La variante 0 (caisse-cube de planches) a été retirée du jeu : le
        // « collectionneur » se joue désormais sur les 9 variantes restantes,
        // sinon le succès serait devenu impossible à décrocher.
        int n = Integer.bitCount(e.driftVariants & ~1);
        if (n >= 5) unlock(sp, 42);
        if (n >= 9) unlock(sp, 43);
    }

    public static void onDungeonCleared(ServerPlayerEntity pl, int type) {
        if (pl == null) return;
        Entry e = get(pl.getUuid());
        if (type >= 0 && type < 10) e.dungeonTypes |= 1 << type;
        dirty = true;
        int types = Integer.bitCount(e.dungeonTypes);
        if (types >= 5) unlock(pl, 89);
        if (types >= 10) unlock(pl, 90);
    }

    private static ServerPlayerEntity onlinePlayer(UUID id) {
        return server == null ? null : server.getPlayerManager().getPlayer(id);
    }

    // ── scan : succès dont le compteur vit dans un AUTRE système ────────
    private static void scan(ServerPlayerEntity pl) {
        if (pl == null) return;
        UUID id = pl.getUuid();

        // VOILE — distance en mer (Logbook)
        double dist = Logbook.distM(id);
        if (dist >= 1_000) unlock(pl, 0);
        if (dist >= 5_000) unlock(pl, 1);
        if (dist >= 15_000) unlock(pl, 2);
        if (dist >= 50_000) unlock(pl, 3);
        if (dist >= 150_000) unlock(pl, 4);
        if (dist >= 500_000) unlock(pl, 5);
        if (dist >= 1_500_000) unlock(pl, 6);
        if (dist >= 5_000_000) unlock(pl, 7);

        // ABYSSES — profondeur max (Logbook)
        // Échelle calée sur l'océan réel : surface 384, fond ~344 (40 m de
        // nage), puis il faut CREUSER le plancher jusqu'à la bedrock (320,
        // ~64 m max). Les deux derniers succès se méritent à la pioche.
        int depth = Logbook.depthM(id);
        if (depth >= 10) unlock(pl, 8);
        if (depth >= 20) unlock(pl, 9);
        if (depth >= 30) unlock(pl, 10);
        if (depth >= 38) unlock(pl, 11);
        if (depth >= 50) unlock(pl, 12);
        if (depth >= 60) unlock(pl, 13);

        // BESTIAIRE — espèces découvertes (14-22), krakens (23-25), requins (26-28), régions (29-30)
        Species[] sp = Species.values();
        for (int i = 0; i < sp.length && i < 9; i++)
            if (Bestiary.discovered(id, sp[i])) unlock(pl, 14 + i);
        int krakens = Logbook.krakens(id), sharks = Logbook.sharks(id);
        if (krakens >= 1) unlock(pl, 23);
        if (krakens >= 10) unlock(pl, 24);
        if (krakens >= 50) unlock(pl, 25);
        if (sharks >= 1) unlock(pl, 26);
        if (sharks >= 10) unlock(pl, 27);
        if (sharks >= 50) unlock(pl, 28);
        boolean anyRegionDone = false, allRegionsDone = true;
        for (int r = 0; r < SeaRegions.COUNT; r++) {
            boolean c = Bestiary.regionComplete(id, r);
            anyRegionDone |= c;
            allRegionsDone &= c;
        }
        if (anyRegionDone) unlock(pl, 29);
        if (allRegionsDone) unlock(pl, 30);

        // PÊCHE & BUTIN — Stats.FISH_CAUGHT vanilla
        long fish = pl.getStatHandler().getStat(Stats.CUSTOM.getOrCreateStat(Stats.FISH_CAUGHT));
        if (fish >= 25) unlock(pl, 31);
        if (fish >= 100) unlock(pl, 32);
        if (fish >= 500) unlock(pl, 33);
        if (fish >= 2_000) unlock(pl, 34);
        if (fish >= 10_000) unlock(pl, 35);
        // (caisses/légendaires/débris : déclenchés directement par les hooks onCrateOpened/onDriftCollected)

        // ÉQUIPAGE — clan, équipage du raft, votes
        Clans.Clan clan = Clans.of(id);
        if (clan != null) {
            unlock(pl, 44);
            if (clan.points >= 100) unlock(pl, 45);
            if (clan.points >= 1_000) unlock(pl, 46);
            if (clan.eventsWon >= 1) unlock(pl, 47);
            if (clan.eventsWon >= 10) unlock(pl, 48);
            int contrib = clan.contrib.getOrDefault(id, 0);
            if (contrib >= 500) unlock(pl, 54);
        }
        int crew = Rafts.crewSize(id);
        if (crew >= 3) unlock(pl, 49);
        if (crew >= 8) unlock(pl, 50);
        int votes = Votes.count(id);
        if (votes >= 1) unlock(pl, 51);
        if (votes >= 10) unlock(pl, 52);
        if (votes >= 50) unlock(pl, 53);

        // FORTUNE — marché (CoinZ gagné/dépensé/caisses/kits : hooks directs)
        int marketCredits = Market.credits(id);
        if (marketCredits >= 1) unlock(pl, 61);
        if (marketCredits >= 500) unlock(pl, 62);

        // SAVOIR — rangs, recherche, réputation, ancrages, cosmétiques
        int rank = Ranks.rankIdx(id);
        if (rank >= 1) unlock(pl, 65);
        if (rank >= 2) unlock(pl, 66);
        if (rank >= 3) unlock(pl, 67);
        if (rank >= 4) unlock(pl, 68);
        if (rank >= 5) unlock(pl, 69);
        if (rank >= 6) unlock(pl, 70);
        if (rank >= 7) unlock(pl, 71);
        int totalNodes = 0;
        for (int b = 0; b < Research.BRANCH_COUNT; b++) {
            int have = Research.unlockedCount(id, b), need = Research.BRANCHES[b].length;
            totalNodes += need;
            if (have >= need) unlock(pl, 72 + b);
        }
        if (Research.totalUnlocked(id) >= totalNodes) unlock(pl, 77);
        if (Reputation.tier(id, Reputation.Faction.WRECKERS) >= Reputation.MAX_TIER) unlock(pl, 78);
        if (Reputation.tier(id, Reputation.Faction.BOUNTY) >= Reputation.MAX_TIER) unlock(pl, 79);
        if (Reputation.tier(id, Reputation.Faction.CARTOGRAPHERS) >= Reputation.MAX_TIER) unlock(pl, 80);
        int homes = Homes.getHomeNames(id).size();
        if (homes >= 1) unlock(pl, 81);
        if (homes >= 5) unlock(pl, 82);
        int cosmetics = Cosmetics.unlockedCount(id);
        if (cosmetics >= 1) unlock(pl, 83);
        if (cosmetics >= 15) unlock(pl, 84);

        // LÉGENDE — donjons (total), streak, temps de jeu, prestige
        int clears = DungeonStats.clears(id);
        if (clears >= 1) unlock(pl, 85);
        if (clears >= 10) unlock(pl, 86);
        if (clears >= 50) unlock(pl, 87);
        if (clears >= 200) unlock(pl, 88);
        int streak = Logbook.streak(id);
        if (streak >= 7) unlock(pl, 91);
        if (streak >= 30) unlock(pl, 92);
        long playTicks = pl.getStatHandler().getStat(Stats.CUSTOM.getOrCreateStat(Stats.PLAY_TIME));
        double hours = playTicks / 72_000.0;
        if (hours >= 24) unlock(pl, 93);
        if (hours >= 100) unlock(pl, 94);
        if (hours >= 500) unlock(pl, 95);
        int stars = Prestige.stars(id);
        if (stars >= 1) unlock(pl, 96);
        if (stars >= 5) unlock(pl, 97);
        if (stars >= 10) unlock(pl, 98);
        // (99 « plein équipage à bord » : déclenché à la connexion, cf. init())
    }

    // ── persistance JSON dossier monde ─────────────────────────────────
    private static Path file() {
        return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_achievements.json");
    }

    private static void save() {
        if (server == null) return;
        JsonObject root = new JsonObject();
        for (var en : DATA.entrySet()) {
            Entry e = en.getValue();
            JsonObject o = new JsonObject();
            o.addProperty("b0", e.bits[0]);
            o.addProperty("b1", e.bits[1]);
            o.addProperty("ce", e.coinzEarned);
            o.addProperty("cs", e.coinzSpent);
            o.addProperty("co", e.crateOpens);
            o.addProperty("cl", e.crateLegendaries);
            o.addProperty("kc", e.kitsClaimed);
            o.addProperty("dv", e.driftVariants);
            o.addProperty("dt", e.dungeonTypes);
            root.add(en.getKey().toString(), o);
        }
        try {
            // SafeIO comme partout ailleurs : un kill en pleine écriture laissait
            // un fichier tronqué → load() vide → succès re-débloqués (et re-payés).
            gg.echelon.harbor.util.SafeIO.writeString(file(), root.toString());
        } catch (Exception ex) {
            Harbor.LOGGER.error("Sauvegarde achievements impossible", ex);
        }
    }

    private static void load() {
        DATA.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            for (var en : root.entrySet()) {
                // tolérance PAR ENTRÉE (pattern Rafts/Cosmetics) : une entrée
                // illisible ne doit pas vider TOUS les profils — sinon le scan
                // périodique re-débloque tout et la sauvegarde écrase le fichier.
                try {
                JsonObject o = en.getValue().getAsJsonObject();
                Entry e = new Entry();
                e.bits[0] = o.has("b0") ? o.get("b0").getAsLong() : 0L;
                e.bits[1] = o.has("b1") ? o.get("b1").getAsLong() : 0L;
                e.coinzEarned = o.has("ce") ? o.get("ce").getAsLong() : 0L;
                e.coinzSpent = o.has("cs") ? o.get("cs").getAsLong() : 0L;
                e.crateOpens = o.has("co") ? o.get("co").getAsInt() : 0;
                e.crateLegendaries = o.has("cl") ? o.get("cl").getAsInt() : 0;
                e.kitsClaimed = o.has("kc") ? o.get("kc").getAsInt() : 0;
                e.driftVariants = o.has("dv") ? o.get("dv").getAsInt() : 0;
                e.dungeonTypes = o.has("dt") ? o.get("dt").getAsInt() : 0;
                DATA.put(UUID.fromString(en.getKey()), e);
                } catch (Exception ex) {
                    Harbor.LOGGER.warn("Harbor — profil achievements illisible ignoré ({})", en.getKey());
                }
            }
            Harbor.LOGGER.info("Harbor — achievements : {} profil(s) chargé(s).", DATA.size());
        } catch (Exception ex) {
            Harbor.LOGGER.error("Chargement achievements impossible", ex);
        }
    }
}
