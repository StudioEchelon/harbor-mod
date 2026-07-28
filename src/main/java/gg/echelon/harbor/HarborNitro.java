package gg.echelon.harbor;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import gg.echelon.harbor.block.NitroLuckyBlock;
import gg.echelon.harbor.game.CoinZ;
import gg.echelon.harbor.game.NitroLucky;
import gg.echelon.harbor.game.Perf;
import gg.echelon.harbor.game.Suggest;
import gg.echelon.harbor.game.perms.PermNodes;
import gg.echelon.harbor.game.perms.Perms;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.block.AbstractBlock;
import net.minecraft.block.Block;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.DyedColorComponent;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.item.ArmorItem;
import net.minecraft.item.ArmorMaterial;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemGroup;
import net.minecraft.recipe.Ingredient;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.BlockSoundGroup;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Rarity;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;

/**
 * ENREGISTREMENT DE LA FAMILLE NITRO — bloc, panoplie et commandes.
 *
 * <h2>Ce qui est enregistré ici</h2>
 * <ul>
 *   <li>{@code harbor:nitro_lucky_block} — le bloc VIOLET cassable
 *       ({@link NitroLuckyBlock}) ; sa table d'issues est
 *       {@link NitroLucky} ;</li>
 *   <li>la <b>Panoplie du Mécène</b> ({@code harbor:mecene_helmet} …) — le nom
 *       ne dit PAS « Nitro » : la marque Discord n'a rien à faire dans un
 *       univers pirate, et « Mécène » honore celui qui soutient le port ;</li>
 *   <li>{@code /nitro} — la commande d'octroi, appelée par un bot externe.</li>
 * </ul>
 *
 * <h2>Équilibrage de la panoplie — au NIVEAU du meilleur set, pas au-dessus</h2>
 * Stats strictement <b>identiques</b> au set Capitaine de {@code HarborArmor},
 * qui est le sommet actuel de la progression :
 * <pre>
 *   protection  bottes 4 · jambières 7 · plastron 9 · casque 4
 *   ténacité 3 · anti-recul 0.1 · enchantabilité 22 · durabilité ×34
 *   bonus de set : Vitesse I + Chance I   (exactement celui du Capitaine)
 * </pre>
 * La différence est <b>uniquement visuelle</b> : teinte violette, aura de
 * particules quand le set est complet, nom stylé. Elle se remarque, elle ne
 * domine pas — le Nitro est un abonnement, pas un avantage de combat.
 *
 * <h2>Le lien avec le Nitro Discord</h2>
 * Le mod ne parle pas à Discord (aucune dépendance réseau, aucun token). Un
 * <b>bot Discord externe</b> surveille les boosts et exécute
 * {@code /nitro give <joueur> [n]} via la console ou RCON ; cette commande
 * appelle {@link NitroLucky#grant(UUID, int)}. Un octroi périodique automatique
 * est également câblé pour quiconque porte la permission
 * {@link PermNodes#NITRO_BOOSTER}.
 */
public final class HarborNitro {

    public static Block NITRO_LUCKY_BLOCK;
    public static Item NITRO_LUCKY_BLOCK_ITEM;

    /** 0 casque · 1 plastron · 2 jambières · 3 bottes. */
    public static Item[] MECENE_SET;

    /** identifiant de set, partagé avec le renderer client. */
    public static final String MECENE_SET_ID = "mecene";

    /** teinte du calque cuir (violet vespéral, échantillonné dans l'asset). */
    private static final int MECENE_COLOR = 0x8B49A5;

    /** octroi périodique aux porteurs de {@link PermNodes#NITRO_BOOSTER}. */
    private static final int BOOSTER_PERIOD_TICKS = 20 * 60 * 60 * 24;   // 24 h de temps serveur
    private static final int BOOSTER_BLOCKS = 1;

    private HarborNitro() {}

    public static void init() {
        // ── le bloc ──────────────────────────────────────────────────
        NITRO_LUCKY_BLOCK = Registry.register(Registries.BLOCK,
                Identifier.of(Harbor.MOD_ID, "nitro_lucky_block"),
                new NitroLuckyBlock(AbstractBlock.Settings.create()
                        .strength(0.45f)                  // main nue, ~0.7 s (comme le doré)
                        .sounds(BlockSoundGroup.AMETHYST_BLOCK)
                        .dropsNothing()));                // la récompense EST l'événement

        NITRO_LUCKY_BLOCK_ITEM = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "nitro_lucky_block"),
                new BlockItem(NITRO_LUCKY_BLOCK, gg.echelon.harbor.item.HarborGlint.tint(
                        new Item.Settings().rarity(Rarity.EPIC),
                        gg.echelon.harbor.item.HarborGlint.PRESTIGE)));

        // ── la panoplie du Mécène ────────────────────────────────────
        MECENE_SET = armorSet();

        RegistryKey<ItemGroup> group = RegistryKey.of(RegistryKeys.ITEM_GROUP,
                Identifier.of(Harbor.MOD_ID, "harbor"));
        ItemGroupEvents.modifyEntriesEvent(group).register(e -> {
            e.add(NITRO_LUCKY_BLOCK_ITEM);
            for (Item p : MECENE_SET) e.add(p);
        });

        // ── planificateur des issues + réseau ────────────────────────
        NitroLucky.init();

        // ── octrois hors ligne remis au join ─────────────────────────
        ServerPlayConnectionEvents.JOIN.register((handler, sender, srv) ->
                NitroLucky.flushGrants(handler.getPlayer()));

        // ── bonus de set (1×/s) : STRICTEMENT celui du Capitaine ─────
        Perf.tick("mecene", srv -> {
            if (srv.getTicks() % 20 != 0) return;
            for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
                if (!hasFullSet(pl)) continue;
                fx(pl, StatusEffects.SPEED);
                fx(pl, StatusEffects.LUCK);
                // signature purement visuelle : une volute violette 1×/s
                pl.getServerWorld().spawnParticles(
                        net.minecraft.particle.ParticleTypes.WITCH,
                        pl.getX(), pl.getY() + 1.1, pl.getZ(), 2, 0.3, 0.5, 0.3, 0.0);
            }
        });

        // ── octroi périodique aux boosters (permission) ──────────────
        Perf.tick("nitro_booster", srv -> {
            if (srv.getTicks() % BOOSTER_PERIOD_TICKS != 0) return;
            for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
                if (!Perms.has(pl, PermNodes.NITRO_BOOSTER)) continue;
                NitroLucky.grant(pl.getUuid(), BOOSTER_BLOCKS);
            }
        });

        // les octrois en attente sont persistés : on les recharge au démarrage,
        // sinon un redémarrage entre l'octroi et la connexion du joueur le
        // priverait d'un avantage qu'il a payé.
        ServerLifecycleEvents.SERVER_STARTED.register(s -> NitroLucky.loadGrants());

        commands();
    }

    /** les 4 pièces équipées appartiennent-elles toutes à la panoplie ? */
    public static boolean hasFullSet(net.minecraft.entity.player.PlayerEntity pl) {
        for (int i = 0; i < 4; i++) {
            EquipmentSlot slot = switch (i) {
                case 0 -> EquipmentSlot.HEAD;
                case 1 -> EquipmentSlot.CHEST;
                case 2 -> EquipmentSlot.LEGS;
                default -> EquipmentSlot.FEET;
            };
            if (pl.getEquippedStack(slot).getItem() != MECENE_SET[i]) return false;
        }
        return true;
    }

    private static void fx(ServerPlayerEntity pl,
                           RegistryEntry<net.minecraft.entity.effect.StatusEffect> effect) {
        pl.addStatusEffect(new StatusEffectInstance(effect, 60, 0, true, false));
    }

    /**
     * même recette d'enregistrement que {@code HarborArmor.set(...)}, recopiée
     * ici pour ne pas toucher au fichier partagé. Valeurs = celles du Capitaine.
     */
    private static Item[] armorSet() {
        RegistryEntry<ArmorMaterial> material = Registry.registerReference(Registries.ARMOR_MATERIAL,
                Identifier.of(Harbor.MOD_ID, MECENE_SET_ID),
                new ArmorMaterial(
                        Map.of(ArmorItem.Type.BOOTS, 4,
                                ArmorItem.Type.LEGGINGS, 7,
                                ArmorItem.Type.CHESTPLATE, 9,
                                ArmorItem.Type.HELMET, 4),
                        22, SoundEvents.ITEM_ARMOR_EQUIP_NETHERITE,
                        // réparation à l'améthyste : surtout PAS au lucky block
                        // Nitro (on ne brûle pas une récompense de soutien à
                        // l'enclume par mégarde)
                        () -> Ingredient.ofItems(net.minecraft.item.Items.AMETHYST_SHARD),
                        // calque cuir teinté = rendu de secours ; le vrai style
                        // vient de l'ArmorRenderer client (HarborArmorRender)
                        List.of(new ArmorMaterial.Layer(Identifier.ofVanilla("leather"), "", true)),
                        3f, 0.1f));

        Item[] pieces = new Item[4];
        ArmorItem.Type[] types = {ArmorItem.Type.HELMET, ArmorItem.Type.CHESTPLATE,
                ArmorItem.Type.LEGGINGS, ArmorItem.Type.BOOTS};
        String[] suffixes = {"helmet", "chestplate", "leggings", "boots"};
        for (int i = 0; i < 4; i++) {
            pieces[i] = Registry.register(Registries.ITEM,
                    Identifier.of(Harbor.MOD_ID, "mecene_" + suffixes[i]),
                    new ArmorItem(material, types[i],
                            gg.echelon.harbor.item.HarborGlint.tint(new Item.Settings()
                                    .rarity(Rarity.EPIC)
                                    .maxDamage(types[i].getMaxDamage(34))
                                    .component(DataComponentTypes.DYED_COLOR,
                                            new DyedColorComponent(MECENE_COLOR, false)),
                                    gg.echelon.harbor.item.HarborGlint.PRESTIGE)));
        }
        return pieces;
    }

    // ══════════════════════════ COMMANDES ═════════════════════════════════

    /**
     * {@code /nitro} — solde d'information pour tout le monde,
     * {@code /nitro give <joueur> [n]} pour le staff (nœud
     * {@link PermNodes#NITRO_ADMIN}). C'est CETTE sous-commande que le bot
     * Discord appelle quand un membre boost le serveur.
     */
    private static void commands() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(literal("nitro")
                        .executes(ctx -> info(ctx.getSource()))
                        .then(literal("give")
                                .requires(Perms.req(PermNodes.NITRO_ADMIN))
                                .then(argument("joueur", StringArgumentType.word())
                                        .suggests(Suggest.PLAYERS)
                                        .executes(ctx -> giveTo(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "joueur"), 1))
                                        .then(argument("nombre", IntegerArgumentType.integer(1, 64))
                                                .executes(ctx -> giveTo(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "joueur"),
                                                        IntegerArgumentType.getInteger(ctx, "nombre"))))))));
    }

    private static int info(net.minecraft.server.command.ServerCommandSource src) {
        src.sendFeedback(() -> Text.literal(
                "§5✦ §dLucky Block Nitro §7— récompense de soutien. "
                        + "§8Les boosts Discord sont convertis en blocs par le bot du serveur."), false);
        return 1;
    }

    private static int giveTo(net.minecraft.server.command.ServerCommandSource src,
                              String name, int n) {
        UUID id = CoinZ.resolve(name);
        if (id == null) {
            src.sendError(Text.literal("Joueur inconnu : " + name));
            return 0;
        }
        NitroLucky.grant(id, n);
        src.sendFeedback(() -> Text.literal("§5✦ §f" + CoinZ.nameOf(id)
                + " §7a reçu §d" + n + " §7Lucky Block Nitro."), true);
        return 1;
    }
}
