package gg.echelon.harbor.client;

import gg.echelon.harbor.block.MachineBlockEntity;
import gg.echelon.harbor.block.SeaPlanterBlockEntity;
import gg.echelon.harbor.network.WailaDataPayload;
import gg.echelon.harbor.network.WailaRequestPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.mob.Monster;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.item.SpawnEggItem;
import net.minecraft.registry.Registries;
import net.minecraft.state.property.IntProperty;
import net.minecraft.state.property.Property;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * WAILA HARBOR — panneau d'identification de la cible visée (bloc ou entité).
 *
 * <p>Icône + nom traduit + source (mod d'origine), puis des lignes
 * contextuelles : progression des 9 machines Harbor, remplissage des
 * conteneurs, PV des entités, niveau des creusets/barils, maturité des
 * cultures, outil requis.</p>
 *
 * <h3>Budget par frame</h3>
 * <p>Le panneau se dessine à CHAQUE frame — donc rien n'est recalculé à chaque
 * frame. Le contenu (Text, largeurs mesurées, liste de lignes, ItemStack de
 * l'icône) est reconstruit uniquement :</p>
 * <ul>
 *   <li>quand la cible CHANGE (nouveau bloc / nouvelle entité) ;</li>
 *   <li>sinon toutes les {@code REFRESH_FRAMES} frames, pour les valeurs qui
 *       bougent (progression, PV, remplissage).</li>
 * </ul>
 * <p>Une frame « froide » ne fait que du lerp de float et des appels de dessin.</p>
 *
 * <h3>Ordre de rendu</h3>
 * <p>Une passe complète par famille de VertexConsumer, jamais entrelacées :
 * (1) toutes les formes SDF, flush ; (2) l'item, flush ; (3) tout le texte.</p>
 */
public final class WailaHud {

    // ── DA ────────────────────────────────────────────────────────────
    private static final int NAVY = 0x0D181E;      // fond
    private static final int GREEN = 0x5AE68C;     // vert Harbor (accent)
    /** jade très profond — même corps que les infobulles, pour que la bulle
     *  d'info de bloc et les infobulles d'objet soient indiscernables. */
    private static final int BODY_TEAL = 0x061F19;
    private static final int CREAM = 0xF2E9DA;     // titre
    private static final int DIM = 0x8FA3AD;       // texte secondaire

    private static final int PAD = 8;
    private static final int ICON = 16;
    private static final int LINE_H = 11;
    /** fréquence de rafraîchissement du contenu dynamique (frames). */
    private static final int REFRESH_FRAMES = 10;
    /** durée du fondu d'apparition/disparition (ms). */
    private static final float FADE_MS = 150f;
    /** on ne redemande pas la même case au serveur plus souvent que ça. */
    private static final long POLL_MS = 500;

    /** bas du dernier empilement de bossbars (posé par BossBarHudMixin). */
    public static volatile int bossBarBottom = 0;

    // ── cache de contenu ──────────────────────────────────────────────
    /** clé de cible : BlockPos immuable (bloc) ou Integer (id d'entité). */
    private static Object key;
    private static Text title;
    private static Text source;
    private static int titleW, sourceW;
    private static ItemStack icon = ItemStack.EMPTY;
    private static final List<Text> LINES = new ArrayList<>(6);
    private static final int[] LINE_W = new int[8];
    private static int lineCount;
    /** progression 0..1, ou -1 si la cible n'en a pas. */
    private static float progress = -1;
    private static Text progressLabel;
    private static int progressLabelW;
    /** teinte de la barre : vert Harbor, ou vert→ambre→rouge pour les PV
     *  (mêmes seuils que {@link gg.echelon.harbor.client.fx.HealthBarFx}). */
    private static int barColor = GREEN;

    private static int frames;
    private static float alpha, animW, animH;
    private static long lastFrameMs;

    // ── cache réseau ──────────────────────────────────────────────────
    private static WailaDataPayload data;
    private static long dataAt;
    private static BlockPos requested;
    private static long requestedAt;

    /** namespace → nom lisible (résolu une fois via FabricLoader). */
    private static final Map<String, String> SOURCES = new HashMap<>(8);

    private WailaHud() {}

    public static void init() {
        WailaOptions.load();
        ClientPlayNetworking.registerGlobalReceiver(WailaDataPayload.ID, (payload, ctx) ->
                ctx.client().execute(() -> {
                    data = payload;
                    dataAt = Util.getMeasuringTimeMs();
                }));
        HudRenderCallback.EVENT.register((ctx, tick) -> render(ctx));
    }

    // ── rendu ─────────────────────────────────────────────────────────

    private static void render(DrawContext ctx) {
        MinecraftClient mc = MinecraftClient.getInstance();
        long now = Util.getMeasuringTimeMs();
        float dt = lastFrameMs == 0 ? 16f : Math.min(200f, now - lastFrameMs);
        lastFrameMs = now;

        boolean visible = WailaOptions.enabled
                && mc.player != null && mc.world != null
                && !mc.options.hudHidden
                && mc.currentScreen == null
                && !mc.getDebugHud().shouldShowDebugHud();   // F3 déjà bavard

        if (visible) {
            Object k = targetKey(mc);
            if (k == null) {
                visible = false;
            } else if (!k.equals(key)) {
                key = k;
                frames = 0;
                build(mc);
            } else if (++frames >= REFRESH_FRAMES) {
                frames = 0;
                build(mc);
            }
        }

        // fondu doux ~150 ms dans les deux sens
        float target = visible && title != null ? 1f : 0f;
        alpha = MathHelper.lerp(MathHelper.clamp(dt / FADE_MS, 0f, 1f), alpha, target);
        if (alpha <= 0.012f) {
            alpha = 0;
            if (!visible) key = null;
            return;
        }
        if (title == null) return;

        // ── géométrie (mesures déjà en cache)
        int contentW = Math.max(ICON + 6 + titleW, ICON + 6 + Math.round(sourceW * 0.78f));
        for (int i = 0; i < lineCount; i++) contentW = Math.max(contentW, LINE_W[i]);
        if (progress >= 0) contentW = Math.max(contentW, 90 + progressLabelW);
        int w = contentW + PAD * 2;
        int h = PAD + Math.max(ICON, 22) + lineCount * LINE_H
                + (progress >= 0 ? 11 : 0) + PAD - 2;

        // transition fluide entre deux cibles : le panneau se redimensionne
        float g = MathHelper.clamp(dt / 90f, 0f, 1f);
        animW = animW <= 0 ? w : MathHelper.lerp(g, animW, w);
        animH = animH <= 0 ? h : MathHelper.lerp(g, animH, h);
        float pw = animW, ph = animH;

        int sw = ctx.getScaledWindowWidth(), sh = ctx.getScaledWindowHeight();
        float px, py;
        switch (WailaOptions.pos) {
            case BOTTOM -> { px = (sw - pw) / 2f; py = sh - 62 - ph; }
            case TOP_LEFT -> { px = 6; py = 6; }
            case TOP_RIGHT -> { px = sw - pw - 6; py = 6; }
            default -> { px = (sw - pw) / 2f; py = Math.max(10, bossBarBottom + 6); }
        }
        // léger glissement vers le bas à l'apparition
        py += (1f - alpha) * 6f;

        float a = alpha * MathHelper.clamp(WailaOptions.opacity, 0.2f, 1f);
        int aPanel = (int) (a * 0xF2) << 24;
        int aText = (int) (a * 0xFF) << 24;

        var m = ctx.getMatrices();
        m.push();
        m.translate(0, 0, 200);

        // ── PASSE 1 : toutes les formes SDF ──────────────────────────
        // DA « timbre » : même material que les infobulles et les panneaux —
        // chanfrein, poinçon dentelé, hachure gravée, vignette, grain.
        // AUCUNE ombre portée : le poinçon perce vraiment l'alpha, une ombre
        // derrière se verrait à travers chaque trou (demi-disques noirs).
        float ch = Math.min(7f, Math.min(pw, ph) * 0.22f);
        boolean punch = Math.min(pw, ph) >= 26f;
        HarborShaders.stamp(ctx, px, py, pw, ph, aPanel | BODY_TEAL,
                ch, 4.5f, punch ? 11f : 0f, punch ? 3.2f : 0f);
        HarborShaders.vignette(ctx, px, py, pw, ph, ch);
        // filet de tête teal — l'accent de marque, sur une petite surface
        HarborShaders.rrect(ctx, px + ch, py + 2f, Math.max(0f, pw - ch * 2f), 1.5f, 0.75f,
                ((int) (a * 0x8C) << 24) | 0x2AA88C);

        float barY = py + ph - PAD - 3;
        if (progress >= 0) {
            float bx = px + PAD, bw = pw - PAD * 2 - progressLabelW - 6;
            HarborShaders.rrect(ctx, bx, barY, bw, 5, 2.5f, (int) (a * 0x8C) << 24 | 0x050B10);
            HarborShaders.rrect(ctx, bx, barY, Math.max(5, bw * progress), 5, 2.5f, aPanel | barColor);
        }
        ctx.draw();

        // ── PASSE 2 : l'item ─────────────────────────────────────────
        if (!icon.isEmpty()) {
            ctx.drawItem(icon, (int) (px + PAD), (int) (py + PAD - 1));
            ctx.draw();
        }

        // ── PASSE 3 : tout le texte ──────────────────────────────────
        TextRenderer tr = mc.textRenderer;
        int tx = (int) (px + PAD) + (icon.isEmpty() ? 0 : ICON + 6);
        ctx.drawText(tr, title, tx, (int) (py + PAD - 1), aText | CREAM, false);

        m.push();   // la source est plus petite : 78 %
        m.translate(tx, py + PAD + 10, 0);
        m.scale(0.78f, 0.78f, 1f);
        ctx.drawText(tr, source, 0, 0, aText | GREEN, false);
        m.pop();

        int ly = (int) (py + PAD + Math.max(ICON, 22));
        for (int i = 0; i < lineCount; i++) {
            ctx.drawText(tr, LINES.get(i), (int) (px + PAD), ly, aText | DIM, false);
            ly += LINE_H;
        }
        if (progress >= 0 && progressLabel != null) {
            ctx.drawText(tr, progressLabel, (int) (px + pw - PAD - progressLabelW),
                    (int) (barY - 3), aText | CREAM, false);
        }

        m.pop();
    }

    // ── ciblage ───────────────────────────────────────────────────────

    /** clé stable de la cible visée, ou null si rien d'affichable. */
    private static Object targetKey(MinecraftClient mc) {
        HitResult hit = mc.crosshairTarget;   // JAMAIS de raycast maison
        if (hit == null) return null;
        if (hit.getType() == HitResult.Type.ENTITY && hit instanceof EntityHitResult e) {
            return e.getEntity().getId();
        }
        if (hit.getType() == HitResult.Type.BLOCK && hit instanceof BlockHitResult b) {
            BlockState st = mc.world.getBlockState(b.getBlockPos());
            if (st.isAir()) return null;
            return b.getBlockPos().toImmutable();
        }
        return null;
    }

    // ── construction du contenu (jamais par frame) ────────────────────

    private static void build(MinecraftClient mc) {
        LINES.clear();
        lineCount = 0;
        progress = -1;
        progressLabel = null;
        progressLabelW = 0;
        barColor = GREEN;
        icon = ItemStack.EMPTY;

        if (key instanceof Integer id) {
            Entity ent = mc.world.getEntityById(id);
            if (ent == null) { title = null; return; }
            buildEntity(mc, ent);
        } else if (key instanceof BlockPos pos) {
            buildBlock(mc, pos);
        } else {
            title = null;
            return;
        }

        TextRenderer tr = mc.textRenderer;
        titleW = tr.getWidth(title);
        sourceW = tr.getWidth(source);
        for (int i = 0; i < lineCount; i++) LINE_W[i] = tr.getWidth(LINES.get(i));
        if (progressLabel != null) progressLabelW = tr.getWidth(progressLabel);
    }

    private static void buildBlock(MinecraftClient mc, BlockPos pos) {
        BlockState state = mc.world.getBlockState(pos);
        var block = state.getBlock();
        Identifier bid = Registries.BLOCK.getId(block);

        title = styled(block.getName().copy());
        source = styled(Text.literal(sourceName(bid.getNamespace())));
        var item = block.asItem();
        if (item != Items.AIR) icon = new ItemStack(item);

        BlockEntity be = mc.world.getBlockEntity(pos);

        // ── machines Harbor : progression + item en cours (données serveur)
        if (be instanceof MachineBlockEntity machine) {
            poll(pos);
            WailaDataPayload d = fresh(pos);
            if (d != null && d.progressMax() > 0) {
                progress = MathHelper.clamp(d.progress() / (float) d.progressMax(), 0f, 1f);
                progressLabel = styled(Text.literal(Math.round(progress * 100) + " %"));
                if (!d.current().isEmpty()) {
                    line(Text.translatable("harbor.waila.processing",
                            d.current().getName().getString()));
                }
            } else if (d == null) {
                line(Text.translatable("harbor.waila.loading"));
            }
            if (d != null && d.total() > 0) {
                line(Text.translatable("harbor.waila.slots", d.used(), d.total()));
            }
        } else if (be instanceof Inventory) {
            // ── conteneurs : « 12/27 » (le client ne connaît pas le contenu)
            poll(pos);
            WailaDataPayload d = fresh(pos);
            if (d != null && d.total() > 0) {
                line(Text.translatable("harbor.waila.slots", d.used(), d.total()));
            } else if (d == null) {
                line(Text.translatable("harbor.waila.loading"));
            }
        }

        // ── bac de culture : maturité (déjà synchronisé au client)
        if (be instanceof SeaPlanterBlockEntity planter) {
            if (planter.crop != null && !planter.crop.isEmpty()) {
                progress = MathHelper.clamp(planter.growth / 100f, 0f, 1f);
                progressLabel = styled(Text.literal(planter.growth + " %"));
                line(Text.translatable("harbor.waila.growth",
                        planter.growth >= 100
                                ? Text.translatable("harbor.waila.ripe").getString()
                                : planter.crop));
            } else {
                line(Text.translatable("harbor.waila.empty"));
            }
        }

        // ── blocs à état : level / power / lit / age (générique, pas d'import
        //    d'une classe de bloc par cas — ça couvre creusets, barils,
        //    redstone verte, lampes colorées, cultures vanilla…)
        for (Property<?> p : state.getProperties()) {
            String n = p.getName();
            if (p instanceof IntProperty ip) {
                int v = state.get(ip);
                int max = ip.getValues().stream().mapToInt(Integer::intValue).max().orElse(v);
                if (n.equals("level")) line(Text.translatable("harbor.waila.level", v, max));
                else if (n.equals("power") && v > 0) line(Text.translatable("harbor.waila.power", v));
                else if (n.startsWith("age") && max > 0) {
                    line(Text.translatable("harbor.waila.growth", Math.round(v * 100f / max) + " %"));
                }
            } else if (n.equals("lit") || n.equals("powered")) {
                boolean on = Boolean.TRUE.equals(state.get(p));
                line(Text.translatable(on ? "harbor.waila.on" : "harbor.waila.off"));
            }
        }

        // ── outil requis
        if (state.getHardness(mc.world, pos) >= 0 && state.isToolRequired()) {
            boolean ok = mc.player.canHarvest(state);
            line(Text.translatable(ok ? "harbor.waila.tool.ok" : "harbor.waila.tool.needed"));
        }
    }

    private static void buildEntity(MinecraftClient mc, Entity ent) {
        Identifier eid = Registries.ENTITY_TYPE.getId(ent.getType());
        title = styled(ent.getDisplayName() != null ? ent.getDisplayName().copy()
                : ent.getType().getName().copy());
        source = styled(Text.literal(sourceName(eid.getNamespace())));

        var egg = SpawnEggItem.forEntity(ent.getType());
        if (egg != null) icon = new ItemStack(egg);

        if (ent instanceof LivingEntity le) {
            int hp = (int) Math.ceil(le.getHealth());
            int max = (int) Math.ceil(le.getMaxHealth());
            progress = max > 0 ? MathHelper.clamp(le.getHealth() / le.getMaxHealth(), 0f, 1f) : -1;
            progressLabel = styled(Text.literal("❤ " + hp + " / " + max));
            barColor = progress > 0.55f ? 0x4DD97A : progress > 0.28f ? 0xF2B838 : 0xE64D3D;

            int armor = le.getArmor();
            if (armor > 0) line(Text.translatable("harbor.waila.armor", armor));

            var held = le.getMainHandStack();
            if (!held.isEmpty()) {
                line(Text.translatable("harbor.waila.holding", held.getName().getString()));
            }
            if (le instanceof Monster) line(Text.translatable("harbor.waila.hostile"));
            if (le.isBaby()) line(Text.translatable("harbor.waila.baby"));
        }
    }

    // ── helpers ───────────────────────────────────────────────────────

    private static void line(Text t) {
        if (lineCount >= LINE_W.length) return;   // panneau borné, jamais de débordement
        LINES.add(styled(t.copy()));
        lineCount++;
    }

    private static Text styled(MutableText t) { return t.setStyle(HarborUi.FONT); }

    private static Text styled(Text t) { return t.copy().setStyle(HarborUi.FONT); }

    /** « Harbor » / « Minecraft » / nom du mod tiers. */
    private static String sourceName(String namespace) {
        String cached = SOURCES.get(namespace);
        if (cached != null) return cached;
        String name = switch (namespace) {
            case "harbor" -> "Harbor";
            case "minecraft" -> "Minecraft";
            default -> FabricLoader.getInstance().getModContainer(namespace)
                    .map(c -> c.getMetadata().getName())
                    .orElse(namespace);
        };
        SOURCES.put(namespace, name);
        return name;
    }

    /** demande au serveur l'état de ce bloc — au plus une fois par POLL_MS. */
    private static void poll(BlockPos pos) {
        long now = Util.getMeasuringTimeMs();
        if (pos.equals(requested) && now - requestedAt < POLL_MS) return;
        if (!ClientPlayNetworking.canSend(WailaRequestPayload.ID)) return;
        requested = pos;
        requestedAt = now;
        ClientPlayNetworking.send(new WailaRequestPayload(pos));
    }

    /** la dernière réponse serveur, si elle concerne bien ce bloc et est récente. */
    private static WailaDataPayload fresh(BlockPos pos) {
        if (data == null || !data.pos().equals(pos)) return null;
        return Util.getMeasuringTimeMs() - dataAt < 3000 ? data : null;
    }
}
