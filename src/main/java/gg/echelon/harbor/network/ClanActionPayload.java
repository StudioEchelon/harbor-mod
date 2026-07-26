package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * C2S : action de l'écran de clan.
 * op — 0 rafraîchir · 1 créer(nom) · 2 inviter(joueur) · 3 accepter(clan) ·
 * 4 refuser(clan) · 5 exclure(joueur) · 6 promouvoir(joueur) · 7 quitter ·
 * 8 ouvrir l'écran.
 * TOUT est revérifié côté serveur : le client n'est jamais cru sur parole.
 */
public record ClanActionPayload(byte op, String arg) implements CustomPayload {

    public static final Id<ClanActionPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "clan_action"));

    public static final PacketCodec<RegistryByteBuf, ClanActionPayload> CODEC = PacketCodec.of(
            (p, buf) -> { buf.writeByte(p.op); buf.writeString(p.arg, 32); },
            buf -> new ClanActionPayload(buf.readByte(), buf.readString(32)));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
