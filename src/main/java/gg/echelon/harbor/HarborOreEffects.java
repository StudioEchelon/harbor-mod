package gg.echelon.harbor;

import gg.echelon.harbor.game.Perf;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.item.ArmorItem;
import net.minecraft.item.ArmorMaterial;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.server.network.ServerPlayerEntity;

/**
 * Bonus de set des armures gemmes : 4 pièces portées → petit effet passif.
 * Larimar = respiration aquatique, Rhodonite = régén I faible,
 * Malachite = célérité minage, Ambre = chance. Sphène n'a pas d'effet
 * tick : son trait, c'est son enchantabilité très haute.
 */
public final class HarborOreEffects {

    private HarborOreEffects() {}

    public static void init() {
        Perf.tick("ore-fx", server -> {
            if (server.getTicks() % 40 != 0) return;   // check léger : toutes les 2 s
            for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
                if (fullSet(p, HarborOres.LARIMAR.armorMat())) {
                    apply(p, StatusEffects.WATER_BREATHING, 0);
                } else if (fullSet(p, HarborOres.RHODONITE.armorMat())) {
                    apply(p, StatusEffects.REGENERATION, 0);
                } else if (fullSet(p, HarborOres.MALACHITE.armorMat())) {
                    apply(p, StatusEffects.HASTE, 0);
                } else if (fullSet(p, HarborOres.AMBER.armorMat())) {
                    apply(p, StatusEffects.LUCK, 0);
                }
            }
        });
    }

    private static void apply(ServerPlayerEntity p,
                              RegistryEntry<net.minecraft.entity.effect.StatusEffect> effect, int amp) {
        // durée > intervalle de check pour éviter le clignotement
        p.addStatusEffect(new StatusEffectInstance(effect, 60, amp, true, false, true));
    }

    private static boolean fullSet(ServerPlayerEntity p, RegistryEntry<ArmorMaterial> mat) {
        return isPiece(p, EquipmentSlot.HEAD, mat) && isPiece(p, EquipmentSlot.CHEST, mat)
                && isPiece(p, EquipmentSlot.LEGS, mat) && isPiece(p, EquipmentSlot.FEET, mat);
    }

    private static boolean isPiece(ServerPlayerEntity p, EquipmentSlot slot,
                                   RegistryEntry<ArmorMaterial> mat) {
        return p.getEquippedStack(slot).getItem() instanceof ArmorItem armor
                && armor.getMaterial() == mat;
    }
}
