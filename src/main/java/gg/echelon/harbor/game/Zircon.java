package gg.echelon.harbor.game;

import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.network.ZirconModePayload;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.DyedColorComponent;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.item.ItemStack;
import net.minecraft.particle.DustParticleEffect;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * ARMURE EN ZIRCON — armure de guerre à 4 MODES (touche Z, set complet) :
 *  🌊 MARÉE    — seigneur de l'eau : grâce du dauphin, respiration, vif en mer
 *  ⚡ TEMPÊTE  — l'éclair : vitesse II, bonds II
 *  🗿 ABYSSE   — le roc : résistance, minage hâtif
 *  🌫 BRUME    — le spectre : vision nocturne, invisible en sneak
 * L'armure se teinte de la couleur du mode, spirale de particules au switch.
 */
public final class Zircon {

    public record Mode(String icon, String name, int color, String desc) {}

    public static final Mode[] MODES = {
            new Mode("🌊", "MARÉE", 0x2E9AE6, "Grâce du dauphin · respiration · vif dans l'eau"),
            new Mode("⚡", "TEMPÊTE", 0xFFE04A, "Vitesse II · bonds II"),
            new Mode("🗿", "ABYSSE", 0x7A3CC8, "Résistance · minage hâtif"),
            new Mode("🌫", "BRUME", 0xC8D8DC, "Vision nocturne · invisible en sneak"),
    };

    private static final Map<UUID, Integer> MODE = new HashMap<>();

    private Zircon() {}

    public static void init() {
        PayloadTypeRegistry.playC2S().register(ZirconModePayload.ID, ZirconModePayload.CODEC);

        ServerPlayNetworking.registerGlobalReceiver(ZirconModePayload.ID, (payload, ctx) -> {
            ServerPlayerEntity pl = ctx.player();
            if (!fullSet(pl)) {
                pl.sendMessage(Text.literal("§7Il faut porter l'armure en Zircon complète."), true);
                return;
            }
            int m = (MODE.getOrDefault(pl.getUuid(), 0) + 1) % MODES.length;
            MODE.put(pl.getUuid(), m);
            Mode mode = MODES[m];
            tint(pl, mode.color());
            pl.sendMessage(Text.literal("§f" + mode.icon() + " Mode §l" + mode.name()
                    + "§r §8— §7" + mode.desc()), true);

            // spirale de particules à la couleur du mode
            ServerWorld world = pl.getServerWorld();
            Vector3f col = new Vector3f(((mode.color() >> 16) & 0xFF) / 255f,
                    ((mode.color() >> 8) & 0xFF) / 255f, (mode.color() & 0xFF) / 255f);
            for (int i = 0; i < 42; i++) {
                double a = i * 0.45, r = 0.9 - i * 0.012, y = i * 0.052;
                world.spawnParticles(new DustParticleEffect(col, 1.3f),
                        pl.getX() + Math.cos(a) * r, pl.getY() + y, pl.getZ() + Math.sin(a) * r,
                        1, 0, 0.02, 0, 0);
            }
            world.spawnParticles(ParticleTypes.END_ROD, pl.getX(), pl.getY() + 1, pl.getZ(),
                    12, 0.4, 0.6, 0.4, 0.04);
            world.playSound(null, pl.getBlockPos(), SoundEvents.BLOCK_BEACON_POWER_SELECT,
                    SoundCategory.PLAYERS, 0.9f, 1.1f + m * 0.15f);
        });

        // boucle d'effets : toutes les 2 s si set complet
        ServerTickEvents.END_SERVER_TICK.register(srv -> {
            if (srv.getOverworld().getTime() % 40 != 0) return;
            for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
                if (!fullSet(pl)) continue;
                int m = MODE.getOrDefault(pl.getUuid(), 0);
                tint(pl, MODES[m].color());   // garde la teinte cohérente
                switch (m) {
                    case 0 -> {   // MARÉE
                        add(pl, StatusEffects.DOLPHINS_GRACE, 0);
                        add(pl, StatusEffects.WATER_BREATHING, 0);
                        if (pl.isTouchingWater()) add(pl, StatusEffects.SPEED, 0);
                    }
                    case 1 -> {   // TEMPÊTE
                        add(pl, StatusEffects.SPEED, 1);
                        add(pl, StatusEffects.JUMP_BOOST, 1);
                    }
                    case 2 -> {   // ABYSSE
                        add(pl, StatusEffects.RESISTANCE, 0);
                        add(pl, StatusEffects.HASTE, 1);
                    }
                    case 3 -> {   // BRUME
                        pl.addStatusEffect(new StatusEffectInstance(StatusEffects.NIGHT_VISION,
                                410, 0, true, false, true));
                        if (pl.isSneaking()) add(pl, StatusEffects.INVISIBILITY, 0);
                    }
                }
            }
        });
    }

    private static void add(ServerPlayerEntity pl, net.minecraft.registry.entry.RegistryEntry<
            net.minecraft.entity.effect.StatusEffect> effect, int amp) {
        pl.addStatusEffect(new StatusEffectInstance(effect, 60, amp, true, false, true));
    }

    private static boolean fullSet(ServerPlayerEntity pl) {
        return pl.getEquippedStack(EquipmentSlot.HEAD).isOf(HarborBlocks.ZIRCON_HELMET)
                && pl.getEquippedStack(EquipmentSlot.CHEST).isOf(HarborBlocks.ZIRCON_CHESTPLATE)
                && pl.getEquippedStack(EquipmentSlot.LEGS).isOf(HarborBlocks.ZIRCON_LEGGINGS)
                && pl.getEquippedStack(EquipmentSlot.FEET).isOf(HarborBlocks.ZIRCON_BOOTS);
    }

    private static void tint(ServerPlayerEntity pl, int color) {
        for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST,
                EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            ItemStack st = pl.getEquippedStack(slot);
            DyedColorComponent cur = st.get(DataComponentTypes.DYED_COLOR);
            if (cur == null || cur.rgb() != color) {
                st.set(DataComponentTypes.DYED_COLOR, new DyedColorComponent(color, false));
            }
        }
    }
}
