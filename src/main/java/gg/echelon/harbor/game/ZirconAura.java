package gg.echelon.harbor.game;

import gg.echelon.harbor.HarborBlocks;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.Box;

/**
 * AURA D'ARMURE EN ZIRCON — greffon ADDITIF et INDÉPENDANT du système de modes
 * MARÉE/TEMPÊTE/ABYSSE/BRUME de {@link Zircon} (touche Z, set complet requis,
 * sa propre clé NBT). Ici : chaque PIÈCE d'armure zircon (casque/plastron/
 * jambières/bottes — items existants de {@code HarborBlocks}, non modifiés)
 * porte son propre thème {@link ZirconElement} indépendant, et applique son
 * effet PAR PIÈCE, sans exiger un set complet (le plus simple et le plus robuste
 * — pas de logique de synchronisation de set).
 *
 * <p>Toutes les 2 s (40 ticks), pour chaque pièce zircon équipée :</p>
 * <ul>
 *   <li><b>Feu</b> — Résistance au Feu brève (60 ticks, 3 s — se ré-applique
 *       avant expiration tant que la pièce reste portée).</li>
 *   <li><b>Glace</b> — Lenteur I (60 ticks) à tous les hostiles dans 3 blocs du porteur.</li>
 *   <li><b>Magie</b> — aucun effet pour l'instant (réservé à une synergie bâton/armure future).</li>
 * </ul>
 */
public final class ZirconAura {

    private ZirconAura() {}

    private static final EquipmentSlot[] SLOTS = {
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET
    };

    private static final double ICE_RADIUS = 3.0;

    public static void init() {
        for (var piece : new net.minecraft.item.Item[]{
                HarborBlocks.ZIRCON_HELMET, HarborBlocks.ZIRCON_CHESTPLATE,
                HarborBlocks.ZIRCON_LEGGINGS, HarborBlocks.ZIRCON_BOOTS}) {
            ZirconElement.registerThemed(piece);
            ZirconElement.registerDyed(piece);   // la pièce CHANGE DE COULEUR avec son thème
        }

        Perf.tick("zircon_aura", srv -> {
            if (srv.getOverworld().getTime() % 40 != 0) return;
            for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
                boolean anyFire = false, anyIce = false;
                for (EquipmentSlot slot : SLOTS) {
                    ItemStack st = pl.getEquippedStack(slot);
                    if (!isZirconArmor(st)) continue;
                    // rattrapage : une pièce forgée avant la teinte (ou /give brut)
                    // reçoit ici la couleur de son thème — visible sur le corps.
                    ZirconElement.syncDye(st);
                    switch (ZirconElement.get(st)) {
                        case FIRE -> anyFire = true;
                        case ICE -> anyIce = true;
                        case MAGIC -> { /* réservé, pas d'effet actif */ }
                    }
                }
                if (anyFire) {
                    pl.addStatusEffect(new StatusEffectInstance(StatusEffects.FIRE_RESISTANCE, 60, 0, true, false, true));
                }
                if (anyIce && pl.getWorld() instanceof ServerWorld sw) {
                    Box aoe = pl.getBoundingBox().expand(ICE_RADIUS);
                    for (HostileEntity mob : sw.getEntitiesByClass(HostileEntity.class, aoe, e -> e.isAlive())) {
                        mob.addStatusEffect(new StatusEffectInstance(StatusEffects.SLOWNESS, 60, 0, true, false, true));
                    }
                }
            }
        });
    }

    private static boolean isZirconArmor(ItemStack st) {
        return st.isOf(HarborBlocks.ZIRCON_HELMET) || st.isOf(HarborBlocks.ZIRCON_CHESTPLATE)
                || st.isOf(HarborBlocks.ZIRCON_LEGGINGS) || st.isOf(HarborBlocks.ZIRCON_BOOTS);
    }
}
