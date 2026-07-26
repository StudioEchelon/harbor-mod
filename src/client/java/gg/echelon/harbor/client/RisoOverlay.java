package gg.echelon.harbor.client;

import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;

/**
 * GRAIN RISO PLEIN ÉCRAN — la finition qui manquait à la DA « timbre ».
 *
 * <p>Le grain existait déjà PAR ÉLÉMENT (chaque {@code stamp()} porte le sien),
 * mais ça ne suffit pas : quand chaque panneau a sa propre texture, l'œil lit
 * « des éléments texturés côte à côte ». Une vraie impression riso a un grain
 * <b>continu</b> qui traverse toute la feuille, indifférent aux formes posées
 * dessus. C'est ce voile-là qui unifie l'écran.
 *
 * <p>Posé via {@link ScreenEvents#afterRender}, donc APRÈS tout le contenu de
 * l'écran (y compris les infobulles) et <b>sans toucher un seul écran</b> : les
 * 36 écrans en héritent sans une ligne de code chacun.
 *
 * <p>Ne s'applique qu'aux écrans Harbor. Les écrans vanilla (inventaire, options
 * du jeu, multijoueur) sont laissés intacts : y coller notre grain donnerait un
 * mod qui s'approprie de l'UI qui n'est pas la sienne.
 */
public final class RisoOverlay {

    /** écrans déjà équipés. AFTER_INIT refire sur la MÊME instance à chaque
     *  redimensionnement de la fenêtre : sans ce garde-fou on empilerait un
     *  listener de plus à chaque resize, et le grain se cumulerait (écran de
     *  plus en plus sale). Weak pour ne jamais retenir un écran fermé. */
    private static final java.util.Set<net.minecraft.client.gui.screen.Screen> HOOKED =
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    private RisoOverlay() {}

    public static void init() {
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
            if (!isHarborScreen(screen) || !HOOKED.add(screen)) return;
            ScreenEvents.afterRender(screen).register((sc, ctx, mx, my, tick) ->
                    HarborShaders.risoGrain(ctx, sc.width, sc.height));
        });
    }

    /** un écran du mod = une classe de notre paquet client. Volontairement basé
     *  sur le paquet et non sur une interface marqueur : aucun écran à modifier,
     *  et les futurs écrans Harbor en héritent automatiquement. */
    private static boolean isHarborScreen(net.minecraft.client.gui.screen.Screen screen) {
        Class<?> c = screen.getClass();
        // classe anonyme / interne : remonter à la classe englobante
        while (c.getEnclosingClass() != null) c = c.getEnclosingClass();
        return c.getName().startsWith("gg.echelon.harbor.");
    }
}
