package gg.echelon.harbor.client;

import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.minecraft.client.render.entity.FlyingItemEntityRenderer;

/**
 * Côté client de l'arsenal (mêlée / arcs / pistolets) : il n'y a qu'UNE chose à
 * brancher — le rendu de la bombe de calamar (item volant, pattern noix de coco).
 * Tout le reste (visée, HUD chargeur, tooltips) est déjà générique côté
 * {@code PirateGunItem} / attributs vanilla.
 */
public final class HarborArsenalClient {

    private HarborArsenalClient() {}

    public static void init() {
        EntityRendererRegistry.register(
                gg.echelon.harbor.game.HarborPistols.INK_BOMB_ENTITY,
                ctx -> new FlyingItemEntityRenderer<>(ctx));
    }
}
