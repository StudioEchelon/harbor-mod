package gg.echelon.harbor.game;

import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.game.perms.Perms;
import gg.echelon.harbor.network.PremiumShopBuyPayload;
import gg.echelon.harbor.network.PremiumShopUiPayload;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.network.ServerPlayerEntity;

import java.util.List;
import java.util.UUID;

/**
 * BOUTIQUE PREMIUM en jeu — dépenser les CoinZ (achetés sur la boutique web,
 * 1 € = {@link CoinZ#CENTS_PER_EURO} CoinZ) en PAVILLONS founder / vip / vip_plus. UI :
 * onglet « Boutique » du portefeuille {@code /coinz} ({@code CoinzScreen}).
 *
 * <p><b>Catalogue partagé</b> : {@link #OFFERS} est du code commun — le client
 * l'affiche, mais le serveur est SEUL juge au moment de payer ({@link #handle}
 * re-vérifie offre, état du grade et solde ; débit atomique
 * {@link CoinZ#trySpend} puis {@link Perms#shopGrant}).
 *
 * <p><b>Règles</b> : un temporaire déjà actif se PROLONGE (addition à partir de
 * {@code max(maintenant, expiry)}) ; acheter un temporaire quand on a déjà le
 * permanent est refusé proprement ; le permanent absorbe le temporaire en cours.
 * Chaque mouvement flushe CoinZ sur disque (argent réel).
 */
public final class PremiumShop {

    /** une offre : id stable (réseau), pavillon cible, durée en jours (0 = permanent), prix en CoinZ. */
    public record Offer(String id, String group, int days, long price) {
        /** nom d'affichage du pavillon (« Founder » / « VIP » / « VIP+ »). */
        public String groupLabel() {
            return switch (group) {
                case "founder" -> "Founder";
                case "vip" -> "VIP";
                default -> "VIP+";
            };
        }
        /** libellé humain « VIP+ 30j » / « VIP permanent » (logs, toasts, UI). */
        public String label() {
            return groupLabel() + (days == 0 ? " permanent" : " " + days + "j");
        }
    }

    /** CATALOGUE (prix cohérents avec 1 € = 100 CoinZ ; 7j ≈ un tiers du 30j).
     *  FOUNDER : soutien récurrent accessible (~4,99 €/mois) → MENSUEL UNIQUEMENT,
     *  pas de 7j ni de permanent ; la prolongation reste additive comme les autres. */
    public static final List<Offer> OFFERS = List.of(
            new Offer("founder_30", "founder", 30, 500),
            new Offer("vip_7", "vip", 7, 175),
            new Offer("vip_30", "vip", 30, 500),
            new Offer("vip_perm", "vip", 0, 1500),
            new Offer("vip_plus_7", "vip_plus", 7, 300),
            new Offer("vip_plus_30", "vip_plus", 30, 900),
            new Offer("vip_plus_perm", "vip_plus", 0, 2800));

    private PremiumShop() {}

    public static void init() {
        PayloadTypeRegistry.playS2C().register(PremiumShopUiPayload.ID, PremiumShopUiPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(PremiumShopBuyPayload.ID, PremiumShopBuyPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(PremiumShopBuyPayload.ID, (payload, ctx) ->
                ctx.server().execute(() -> handle(ctx.player(), payload.offerId())));
    }

    private static Offer byId(String id) {
        for (Offer o : OFFERS) if (o.id().equals(id)) return o;
        return null;
    }

    /** TOUT est re-vérifié ici — le client n'est qu'un affichage. */
    private static void handle(ServerPlayerEntity pl, String offerId) {
        if (pl == null) return;
        if (offerId == null || offerId.isEmpty()) { sendUi(pl, "", "", false); return; }

        Offer o = byId(offerId);
        if (o == null) { sendUi(pl, "harbor.ui.pshop.fb.unknown", "", false); return; }

        UUID me = pl.getUuid();
        int state = Perms.groupState(me, o.group());
        if (state == 2) {
            // déjà permanent : rien à vendre sur ce grade (temporaire ou re-permanent)
            sendUi(pl, "harbor.ui.pshop.fb.already_perm", "", false);
            return;
        }

        // débit ATOMIQUE (échoue sans rien toucher si le solde est court)
        if (!CoinZ.trySpend(me, o.price())) {
            sendUi(pl, "harbor.ui.pshop.fb.funds", CoinZ.format(CoinZ.balance(me)), false);
            return;
        }
        CoinZ.flushNow();   // argent réel : durabilité immédiate

        // l'acheteur est EN LIGNE (c'est lui qui clique) → son pseudo exact
        // résout à coup sûr dans Perms (résolution par pseudo).
        String pseudo = pl.getGameProfile().getName();
        String err;
        try {
            err = Perms.shopGrant(pseudo, o.group(), o.days() == 0 ? 0L : o.days() * 86_400_000L);
        } catch (Throwable t) {
            // débit déjà flushé : toute exception ici doit REMBOURSER, jamais de
            // CoinZ engloutis sans grade.
            CoinZ.add(me, o.price());
            CoinZ.flushNow();
            Harbor.LOGGER.error("Harbor — PremiumShop : achat {} par {} a levé une exception → remboursé.",
                    o.id(), pseudo, t);
            sendUi(pl, "harbor.ui.pshop.fb.failed", "", false);
            return;
        }
        if (err != null) {
            // improbable (état revérifié juste au-dessus) : on REMBOURSE, jamais
            // de CoinZ engloutis sans grade.
            CoinZ.add(me, o.price());
            CoinZ.flushNow();
            Harbor.LOGGER.warn("Harbor — PremiumShop : achat {} par {} refusé par Perms ({}) → remboursé.",
                    o.id(), pseudo, err);
            sendUi(pl, "harbor.ui.pshop.fb.failed", "", false);
            return;
        }

        Harbor.LOGGER.info("Harbor — PremiumShop : {} achète {} pour {} CoinZ → solde {}.",
                pseudo, o.label(), o.price(), CoinZ.balance(me));
        Notices.toast(pl, "❖", "toast.harbor.pshop.bought", o.label(), Notices.GOLD);
        sendUi(pl, "harbor.ui.pshop.fb.bought", o.label(), true);
    }

    /** pousse (ou rafraîchit) l'état de l'onglet Boutique vers un joueur. */
    public static void sendUi(ServerPlayerEntity pl, String fbKey, String fbArg, boolean fbOk) {
        if (pl == null) return;
        UUID me = pl.getUuid();
        ServerPlayNetworking.send(pl, new PremiumShopUiPayload(
                CoinZ.balance(me),
                (byte) Perms.groupState(me, "founder"), Perms.tempGroupExpiry(me, "founder"),
                (byte) Perms.groupState(me, "vip"), Perms.tempGroupExpiry(me, "vip"),
                (byte) Perms.groupState(me, "vip_plus"), Perms.tempGroupExpiry(me, "vip_plus"),
                fbKey == null ? "" : fbKey, fbArg == null ? "" : fbArg, fbOk));
    }
}
