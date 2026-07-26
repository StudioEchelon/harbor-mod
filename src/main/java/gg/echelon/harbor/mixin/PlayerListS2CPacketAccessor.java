package gg.echelon.harbor.mixin;

import net.minecraft.network.packet.s2c.play.PlayerListS2CPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.EnumSet;
import java.util.List;

/**
 * ACCÈS EN ÉCRITURE au paquet vanilla de liste des joueurs.
 *
 * <p>Les deux constructeurs publics de {@link PlayerListS2CPacket} n'acceptent
 * que des {@code ServerPlayerEntity} réels : impossible d'y injecter un
 * <b>faux joueur</b> (bot) directement. On construit donc le paquet vide puis
 * on remplace ses champs {@code actions} et {@code entries} par les nôtres —
 * c'est ainsi que les bots apparaissent dans le TAB et dans le compteur de
 * joueurs en ligne côté client, exactement comme un vrai joueur.
 */
@Mixin(PlayerListS2CPacket.class)
public interface PlayerListS2CPacketAccessor {

    @Mutable
    @Accessor("actions")
    void harbor$setActions(EnumSet<PlayerListS2CPacket.Action> actions);

    @Mutable
    @Accessor("entries")
    void harbor$setEntries(List<PlayerListS2CPacket.Entry> entries);
}
