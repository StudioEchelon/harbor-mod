package gg.echelon.harbor.item;

import gg.echelon.harbor.game.Jobs;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * OUTIL SIGNATURE DE MÉTIER — item verrouillé par le niveau d'un métier.
 *
 * <p>Double verrou, 100 % serveur :</p>
 * <ol>
 *   <li><b>Au craft</b> — {@code SlotJobGateMixin} intercepte
 *       {@code Slot.canTakeItems} sur le slot de résultat : tant que le niveau
 *       manque, le résultat ne peut pas être pris (clic, shift-clic, Ctrl+Q ;
 *       les trois passent par ce point dans {@code ScreenHandler}).</li>
 *   <li><b>À l'usage</b> — chaque item revérifie avant d'agir. Filet de
 *       sécurité pour tout ce qui contourne le craft : {@code /give}, créatif,
 *       échange entre joueurs, caisse, etc.</li>
 * </ol>
 *
 * <p>Le CRÉATIF passe outre (tests staff). Côté CLIENT la vérification est
 * toujours « autorisée » : le client n'a pas la table d'XP, c'est le serveur
 * qui tranche — sinon un joueur niveau 50 serait bloqué par sa propre
 * prédiction locale.</p>
 */
public interface JobGatedItem {

    /** métier qui débloque l'outil. */
    Jobs.Job job();

    /** niveau requis (15 par défaut, cf. {@link Jobs#TOOL_LEVEL}). */
    default int reqLevel() { return Jobs.TOOL_LEVEL; }

    /** anti-spam du message de refus : 1 par joueur toutes les 2 s. */
    Map<UUID, Long> WARNED = new ConcurrentHashMap<>();

    /** vrai si {@code pl} peut craft/utiliser {@code item}. */
    static boolean allowed(PlayerEntity pl, Item item) {
        if (!(item instanceof JobGatedItem g)) return true;
        if (!(pl instanceof ServerPlayerEntity spl)) return true;   // le serveur tranche
        return spl.isCreative() || Jobs.level(spl.getUuid(), g.job()) >= g.reqLevel();
    }

    static boolean allowed(PlayerEntity pl, ItemStack stack) {
        return allowed(pl, stack.getItem());
    }

    /** message de refus, en barre d'action, throttlé. */
    static void warn(PlayerEntity pl, Item item) {
        if (!(item instanceof JobGatedItem g) || !(pl instanceof ServerPlayerEntity spl)) return;
        long now = System.currentTimeMillis();
        Long last = WARNED.get(spl.getUuid());
        if (last != null && now - last < 2000L) return;
        WARNED.put(spl.getUuid(), now);
        int have = Jobs.level(spl.getUuid(), g.job());
        spl.sendMessage(Text.literal("🔒 " + Jobs.displayName(g.job()) + " niveau "
                        + g.reqLevel() + " requis (tu es niveau " + have + ")")
                .styled(s -> s.withColor(0xB0483A)), true);
    }

    /** raccourci : vérifie et prévient. */
    static boolean check(PlayerEntity pl, Item item) {
        if (allowed(pl, item)) return true;
        warn(pl, item);
        return false;
    }
}
