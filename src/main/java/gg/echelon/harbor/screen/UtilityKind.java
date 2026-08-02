package gg.echelon.harbor.screen;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.codec.PacketCodecs;

/**
 * Catalogue des machines Harbor à ÉTAT (sans inventaire propre) : spawner,
 * écloserie, les deux phares, totem de croissance, épouvantail. Clic droit →
 * écran DA métal ({@code HarborUtilityScreen}) qui montre ce qui était caché :
 * intervalle, rayon, portée, cible, durabilité…
 *
 * <p>L'ordinal voyage dans le payload d'ouverture (même contrat que
 * {@link MachineKind}) → ne JAMAIS réordonner, n'ajouter qu'À LA FIN.
 */
public enum UtilityKind {

    /** spawner à piles : intervalle, rayon, cap, piles entretenues — RÉGLABLES. */
    STACK_SPAWNER("stack_spawner"),
    /** écloserie : appâts, prochaine tentative, rayon d'eau, cap local. */
    HATCHERY("hatchery"),
    /** phare : combustible, portée, lanterne, cible verrouillée. */
    LIGHTHOUSE("lighthouse"),
    /** phare d'ombre : réserve sombre, portée, cible marquée. */
    DARK_BEACON("dark_beacon"),
    /** totem de croissance : rayon, pousses provoquées. */
    GROWTH_TOTEM("growth_totem"),
    /** épouvantail : durabilité, rayon, corbeaux repoussés. */
    SCARECROW("scarecrow");

    public static final PacketCodec<RegistryByteBuf, UtilityKind> PACKET_CODEC =
            PacketCodecs.VAR_INT.xmap(i -> values()[i], UtilityKind::ordinal).cast();

    /** taille FIXE du PropertyDelegate — client et serveur doivent s'accorder. */
    public static final int PROPS = 8;

    private final String id;

    UtilityKind(String id) { this.id = id; }

    public String id() { return id; }

    public String titleKey() { return "harbor.util." + id + ".title"; }

    public String helpKey() { return "harbor.util." + id + ".help"; }

    /** lignes d'état affichées dans la plaque centrale. */
    public int rows() {
        return switch (this) {
            case STACK_SPAWNER -> 2;
            case GROWTH_TOTEM -> 2;
            default -> 3;
        };
    }

    /** jauge verticale : appâts / combustible / durabilité. */
    public boolean hasGauge() { return this != STACK_SPAWNER && this != GROWTH_TOTEM; }

    /** la jauge est-elle une DURABILITÉ (verte) plutôt qu'un carburant (ambre) ? */
    public boolean gaugeIsDurability() { return this == SCARECROW; }

    /** rangée de boutons de réglage (spawner uniquement). */
    public boolean hasButtons() { return this == STACK_SPAWNER; }
}
