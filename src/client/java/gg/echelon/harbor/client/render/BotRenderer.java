package gg.echelon.harbor.client.render;

import gg.echelon.harbor.entity.BotEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.client.render.entity.EntityRendererFactory;
import net.minecraft.client.render.entity.LivingEntityRenderer;
import net.minecraft.client.render.entity.model.EntityModelLayers;
import net.minecraft.client.render.entity.model.PlayerEntityModel;
import net.minecraft.client.util.DefaultSkinHelper;
import net.minecraft.util.Identifier;

/**
 * RENDU d'un FAUX JOUEUR : modèle joueur vanilla + skin Mojang du pseudo.
 *
 * <p>Le skin n'est PAS re-téléchargé : le bot est déjà dans la tablist (paquet
 * ADD_PLAYER envoyé par {@code Bots}), donc sa {@link PlayerListEntry} porte
 * déjà la texture résolue. On la retrouve par pseudo. Repli : skin par défaut
 * (Steve/Alex) déterminé sur l'UUID hors-ligne.
 */
public class BotRenderer extends LivingEntityRenderer<BotEntity, PlayerEntityModel<BotEntity>> {

    public BotRenderer(EntityRendererFactory.Context ctx) {
        super(ctx, new PlayerEntityModel<>(ctx.getPart(EntityModelLayers.PLAYER), false), 0.5f);
    }

    @Override
    public Identifier getTexture(BotEntity entity) {
        String name = entity.botName();
        var handler = MinecraftClient.getInstance().getNetworkHandler();
        if (handler != null && name != null && !name.isEmpty()) {
            for (PlayerListEntry pe : handler.getPlayerList()) {
                if (name.equals(pe.getProfile().getName()) && pe.getSkinTextures() != null) {
                    return pe.getSkinTextures().texture();
                }
            }
        }
        return DefaultSkinHelper.getTexture();
    }
}
