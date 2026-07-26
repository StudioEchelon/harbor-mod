package gg.echelon.harbor.client;

import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.Heightmap;

import gg.echelon.harbor.game.Waves;

/**
 * JAMAIS D'AIR SOUS LA MER : quand la caméra se trouve entre l'eau vanilla et
 * la nappe de houle surélevée (poche créée par le relief marin), on est
 * VISUELLEMENT sous l'eau — voile bleu profond + vignette, fondu doux. La
 * poche d'air n'existe plus à l'œil : on est dans la masse d'eau.
 */
public final class UnderSheetFx {

    private static float fade = 0f;
    /** vrai si la caméra/le joueur local est dans la masse d'eau visuelle. */
    private static boolean inside = false;

    private UnderSheetFx() {}

    public static void init() {
        // (l'overlay visuel a été retiré — retour user : moche. On garde
        // uniquement la PHYSIQUE de nage dans la poche sous la nappe.)
        // LA POCHE EST DE L'EAU : physique de NAGE pour le joueur local quand il
        // est entre l'eau vanilla et la nappe de houle — flottabilité, saut =
        // monter, sneak = descendre, jamais de chute. Client-autoritaire → fluide.
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(client -> {
            var pl = client.player;
            if (pl == null || client.world == null || pl.getAbilities().flying
                    || pl.hasVehicle()) { return; }
            if (!insideSheet(client, pl.getX(), pl.getY() + 0.9, pl.getZ())) return;
            // en nage vanilla : juste un coup de pouce pour MONTER dans la
            // vague avec espace — le reste, c'est la nage vanilla qui gère.
            if (pl.isTouchingWater()) {
                if (client.options.jumpKey.isPressed()) {
                    pl.setVelocity(pl.getVelocity().add(0, 0.045, 0));
                }
                pl.fallDistance = 0f;
                return;
            }
            var v = pl.getVelocity();
            double vy = v.y * 0.72 + 0.055;                 // drag + compense la gravité (flotte)
            if (client.options.jumpKey.isPressed()) vy = Math.min(vy + 0.10, 0.32);
            else if (client.options.sneakKey.isPressed()) vy = Math.max(vy - 0.10, -0.32);
            pl.setVelocity(v.x * 0.93, vy, v.z * 0.93);     // on NAGE, on ne tombe pas
            pl.fallDistance = 0f;
        });
    }

    /** point (x,y,z) entre l'eau vanilla et la nappe de houle ? */
    private static boolean insideSheet(MinecraftClient client, double x, double y, double z) {
        var world = client.world;
        int surf = world.getTopY(Heightmap.Type.MOTION_BLOCKING, (int) Math.floor(x), (int) Math.floor(z));
        BlockPos top = new BlockPos((int) Math.floor(x), surf - 1, (int) Math.floor(z));
        if (!world.getFluidState(top).isIn(FluidTags.WATER)) return false;
        double sheetY = surf - 0.05 + Waves.height(world, x, z);
        return y > surf - 0.4 && y < sheetY - 0.25;
    }

    private static void render(DrawContext ctx) {
        MinecraftClient client = MinecraftClient.getInstance();
        var cam = client.gameRenderer.getCamera();
        // JAMAIS quand on est dans un bloc d'eau : l'overlay vanilla underwater
        // fait déjà le travail — le nôtre par-dessus était double et moche.
        inside = client.world != null && cam != null && !client.options.hudHidden
                && cam.getSubmersionType() != net.minecraft.block.enums.CameraSubmersionType.WATER
                && insideSheet(client, cam.getPos().x, cam.getPos().y, cam.getPos().z);
        fade += ((inside ? 1f : 0f) - fade) * 0.12f;
        if (fade < 0.02f) return;

        int w = ctx.getScaledWindowWidth(), h = ctx.getScaledWindowHeight();
        // MÊME OVERLAY QUE L'EAU VANILLA : texture underwater TUILÉE (pas
        // étirée) et teintée, discrète — la poche est de l'eau à l'œil.
        ctx.setShaderColor(0.40f, 0.58f, 0.75f, fade * 0.55f);
        for (int tx = 0; tx < w; tx += 64) {
            for (int ty = 0; ty < h; ty += 64) {
                ctx.drawTexture(UNDERWATER, tx, ty, 0f, 0f,
                        Math.min(64, w - tx), Math.min(64, h - ty), 64, 64);
            }
        }
        ctx.setShaderColor(1f, 1f, 1f, 1f);
        int a2 = (int) (55 * fade);
        ctx.fillGradient(0, 0, w, h / 3, (a2 << 24) | 0x082A40, 0);
        ctx.fillGradient(0, h - h / 3, w, h, 0, (a2 << 24) | 0x082A40);
    }

    private static final net.minecraft.util.Identifier UNDERWATER =
            net.minecraft.util.Identifier.ofVanilla("textures/misc/underwater.png");
}
