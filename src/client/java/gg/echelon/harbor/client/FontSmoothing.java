package gg.echelon.harbor.client;

/**
 * Drapeau posé par FontStorageMixin pendant la création d'un atlas de glyphes :
 * true = la font en cours appartient au namespace harbor (Zalando/Glofin/script)
 * → l'atlas passe en bilinéaire. La font pixel vanilla reste NETTE (nearest).
 */
public final class FontSmoothing {

    public static final ThreadLocal<Boolean> SMOOTH_CURRENT_FONT =
            ThreadLocal.withInitial(() -> false);

    private FontSmoothing() {}
}
