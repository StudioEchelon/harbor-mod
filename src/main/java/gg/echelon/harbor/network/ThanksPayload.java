package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * S2C : remerciement de soutien (achat boutique / vote). Envoyé À L'ACHETEUR
 * ({@code self=true} → grand bandeau centré en haut de l'écran) et éventuellement
 * DIFFUSÉ aux autres ({@code self=false} → petit toast discret « ‹Pseudo› a
 * soutenu le serveur ! »). Événementiel : déclenché par {@code ShopApi} (livraison
 * boutique) et {@code Votes.confirm} (vote). Le client construit le Text UNE fois.
 *
 * @param kind        "shop" (achat) ou "vote" — pilote le libellé ET l'intensité
 * @param pseudo      pseudo du joueur remercié
 * @param rewardLabel libellé pré-formaté de la récompense (ex. « +1 200 ❖ CoinZ », « +1 clé, +50 ❖ »)
 * @param pack        nom du pack acheté (peut être vide : rien n'est affiché)
 * @param amount      montant CoinZ crédité, ou 0 → aucun compteur défilant
 * @param self        true = destinataire = l'acheteur (grand bandeau) ; false = broadcast discret
 */
public record ThanksPayload(String kind, String pseudo, String rewardLabel,
                            String pack, long amount, boolean self)
        implements CustomPayload {

    public static final Id<ThanksPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "thanks"));

    public static final PacketCodec<RegistryByteBuf, ThanksPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeString(p.kind, 16);
                buf.writeString(p.pseudo, 32);
                buf.writeString(p.rewardLabel, 96);
                buf.writeString(p.pack, 64);
                buf.writeLong(p.amount);
                buf.writeBoolean(p.self);
            },
            buf -> new ThanksPayload(buf.readString(16), buf.readString(32),
                    buf.readString(96), buf.readString(64), buf.readLong(), buf.readBoolean()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
