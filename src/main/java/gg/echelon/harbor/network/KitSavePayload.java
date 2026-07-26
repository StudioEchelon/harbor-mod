package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * C2S : le staff clique « ENREGISTRER » dans l'éditeur de kit. Seule la MÉTA
 * voyage (nom, description, cooldown, permission requise) — les ITEMS sont lus
 * côté serveur dans le tampon du ScreenHandler ouvert (source de vérité). Le
 * serveur re-vérifie la permission {@code harbor.kit.manage} avant d'écrire.
 */
public record KitSavePayload(String name, String desc, long cooldownSec, boolean requirePerm)
        implements CustomPayload {

    public static final Id<KitSavePayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "kit_save"));

    public static final PacketCodec<RegistryByteBuf, KitSavePayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeString(p.name);
                buf.writeString(p.desc);
                buf.writeVarLong(p.cooldownSec);
                buf.writeBoolean(p.requirePerm);
            },
            buf -> new KitSavePayload(buf.readString(), buf.readString(),
                    buf.readVarLong(), buf.readBoolean()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
