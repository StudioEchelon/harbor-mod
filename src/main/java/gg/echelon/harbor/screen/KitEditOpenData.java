package gg.echelon.harbor.screen;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.codec.PacketCodecs;

/**
 * Payload d'ouverture de l'ÉDITEUR DE KIT (staff). Transporte la méta du kit en
 * cours d'édition vers le client (nom d'origine, description, cooldown en
 * secondes, permission requise). Les ITEMS ne voyagent PAS ici : ils sont posés
 * dans l'inventaire tampon du ScreenHandler (sync vanilla des slots), le serveur
 * en reste la source de vérité à l'enregistrement.
 */
public record KitEditOpenData(String name, String desc, long cooldownSec, boolean requirePerm) {

    public static final PacketCodec<RegistryByteBuf, KitEditOpenData> PACKET_CODEC =
            PacketCodec.tuple(
                    PacketCodecs.STRING, KitEditOpenData::name,
                    PacketCodecs.STRING, KitEditOpenData::desc,
                    PacketCodecs.VAR_LONG, KitEditOpenData::cooldownSec,
                    PacketCodecs.BOOL, KitEditOpenData::requirePerm,
                    KitEditOpenData::new);
}
