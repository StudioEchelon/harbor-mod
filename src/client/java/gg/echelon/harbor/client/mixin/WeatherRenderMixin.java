package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.WeatherFx;
import net.minecraft.client.render.WorldRenderer;
import net.minecraft.world.Heightmap;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

/**
 * Pluie redessinée : la pluie vanilla est trop dense et trop opaque.
 * — densité ÷2 : une colonne sur deux (damier) est sautée en détournant
 *   world.getTopY — retourner une hauteur immense fait court-circuiter la
 *   colonne (q == r dans renderWeather) sans toucher au reste.
 * — gouttes ~55 % d'alpha + teinte légèrement bleutée (au lieu du blanc pur).
 * L'orage garde son flash vanilla, seules les gouttes sont adoucies.
 */
@Mixin(WorldRenderer.class)
public abstract class WeatherRenderMixin {

    /** colonne sur deux : hauteur "au-dessus de tout" = colonne ignorée. */
    @Redirect(method = "renderWeather",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/World;getTopY(Lnet/minecraft/world/Heightmap$Type;II)I"))
    private int harbor$thinRainColumns(World world, Heightmap.Type type, int x, int z) {
        if (((x + z) & 1) != 0) return Integer.MAX_VALUE / 2;   // damier : skip
        return world.getTopY(type, x, z);
    }

    /** gouttes plus discrètes : alpha ×0.55, blanc → bleu très pâle. */
    @ModifyArgs(method = "renderWeather",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/render/VertexConsumer;color(FFFF)Lnet/minecraft/client/render/VertexConsumer;"))
    private void harbor$softRainColor(Args args) {
        float b = WeatherFx.rainBrightness();
        args.set(0, (float) args.get(0) * 0.78f * b);
        args.set(1, (float) args.get(1) * 0.88f * b);
        args.set(2, (float) args.get(2) * b);
        args.set(3, (float) args.get(3) * 0.55f);
    }
}
