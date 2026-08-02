package gg.echelon.harbor.client;

import com.mojang.blaze3d.systems.RenderSystem;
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
import net.minecraft.text.StringVisitable;
import net.minecraft.text.Style;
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
 * <h3>Cadre</h3>
 * <p>Le cadre vient de l'asset {@code textures/gui/waila_tooltip.png}, redécoupé
 * en 9 tranches ({@link #nineSlice}) : coins à taille fixe, bords étirés. La
 * largeur suit donc le texte (« Pierre » vs « Concasseur — 3/6 s ») sans jamais
 * déformer les coins arrondis ni l'épaisseur de la bordure bleu nuit.</p>
 *
 * <h3>Ordre de rendu</h3>
 * <p>Une passe complète par famille de VertexConsumer, jamais entrelacées :
 * (1a) la texture du cadre, flush ; (1b) les formes SDF, flush ; (2) l'item,
 * flush ; (3) tout le texte.</p>
 */
public final class WailaHud {

    // ── asset ─────────────────────────────────────────────────────────
    /** cadre fourni par le patron : bordure bleu nuit + cadre menthe +
     *  zone de contenu vert foncé en creux. Paysage 1269 × 425. */
    private static final Identifier TEX =
            Identifier.of("harbor", "textures/gui/waila_tooltip.png");
    private static final int TEX_W = 1269, TEX_H = 425;

    /*
     * ── DÉCOUPE 9-TRANCHES — valeurs MESURÉES dans le PNG, pas devinées ──
     *
     * Marges réelles (pixels natifs) :
     *   bordure bleu nuit #0E2845 ............ 20 px sur les 4 côtés
     *   rayon du coin extérieur .............. ~80 px
     *   cadre complet (navy + menthe) ........ gauche 87 · droite 88
     *                                          haut  84 · bas    89
     *   zone verte en creux .................. x 87→1181 (1095 px)
     *                                          y 84→335  (252 px)
     *   rayon du coin de la zone verte ....... ~65 px
     *
     * Les tranches doivent contenir le coin extérieur ET l'arc du coin de la
     * zone verte. Vérifié pixel par pixel : les colonnes sont identiques à
     * partir de x = 152 et jusqu'à x = 1101 ; les lignes à partir de y = 152
     * et jusqu'à y = 250. D'où les tranches ci-dessous — un centre 100 %
     * uniforme, donc étirable sans le moindre artefact.
     */
    private static final int SL = 152, SR = 168;   // tranches natives gauche / droite
    private static final int ST = 152, SB = 174;   // tranches natives haut / bas
    private static final int SCW = TEX_W - SL - SR;   // centre natif  949 px
    private static final int SCH = TEX_H - ST - SB;   // centre natif   99 px

    /** échelle d'affichage de l'asset : 1 px texture ≈ 0.105 px GUI. */
    private static final int RL = 16, RR = 18;     // tranches rendues gauche / droite
    private static final int RT = 16, RB = 18;     // tranches rendues haut / bas

    /** marges rendues : bord du panneau → zone verte (87/88/84/89 × 0.105). */
    private static final int IN_L = 9, IN_R = 9, IN_T = 9, IN_B = 9;

    // ── DA ────────────────────────────────────────────────────────────
    private static final int GREEN = 0x5AE68C;     // vert Harbor (barre)
    /** encre sur panneau noir translucide (style HUD unifié). */
    private static final int INK = 0xFFFFFF;       // titre
    private static final int SRC = 0xB9C6CE;       // mod d'origine
    private static final int SUB = 0xD5DDE2;       // lignes secondaires
    private static final int BAR_BG = 0x3C444A;    // rail de la barre

    /** marge du texte À L'INTÉRIEUR de la zone verte. */
    private static final int PAD = 4;
    private static final int ICON = 16;
    private static final int GAP = 5;              // icône → texte
    private static final int HEAD_H = 20;          // bloc icône + titre + source
    private static final int LINE_H = 10;
    private static final int BAR_H = 5, BAR_GAP = 3;
    /** fréquence de rafraîchissement du contenu dynamique (frames). */
    private static final int REFRESH_FRAMES = 10;
    /** durée du fondu d'apparition/disparition (ms). */
    private static final float FADE_MS = 150f;
    /** on ne redemande pas la même case au serveur plus souvent que ça. */
    private static final long POLL_MS = 500;
    /** largeur de repli de la description (lunette d'inspection), en px GUI. */
    private static final int DESC_WRAP = 190;
    /** la description ne mange jamais plus de 3 des 8 lignes du panneau. */
    private static final int DESC_MAX_LINES = 3;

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
        ClientPerf.hud("waila-hud", (ctx, tick) -> render(ctx));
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

        // ── géométrie (mesures déjà en cache) ────────────────────────
        // largeur/hauteur DU CONTENU, puis on rajoute la marge du cadre.
        int headW = (icon.isEmpty() ? 0 : ICON + GAP)
                + Math.max(titleW, Math.round(sourceW * 0.78f));
        int contentW = headW;
        for (int i = 0; i < lineCount; i++) contentW = Math.max(contentW, LINE_W[i]);
        if (progress >= 0) contentW = Math.max(contentW, 60 + progressLabelW);
        int contentH = HEAD_H + lineCount * LINE_H + (progress >= 0 ? BAR_GAP + BAR_H : 0);

        // marge du cadre (asset) + marge du texte dans la zone verte
        int w = Math.max(RL + RR, contentW + PAD * 2 + IN_L + IN_R);
        int h = Math.max(RT + RB, contentH + PAD * 2 + IN_T + IN_B);

        // transition fluide entre deux cibles : le panneau se redimensionne
        float g = MathHelper.clamp(dt / 90f, 0f, 1f);
        animW = animW <= 0 ? w : MathHelper.lerp(g, animW, w);
        animH = animH <= 0 ? h : MathHelper.lerp(g, animH, h);
        int pw = Math.max(RL + RR, Math.round(animW));
        int ph = Math.max(RT + RB, Math.round(animH));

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
        int x = Math.round(px), y = Math.round(py);

        float a = alpha * MathHelper.clamp(WailaOptions.opacity, 0.2f, 1f);
        int aPanel = (int) (a * 0xF2) << 24;
        int aText = (int) (a * 0xFF) << 24;

        var m = ctx.getMatrices();
        m.push();
        m.translate(0, 0, 200);
        // échelle joueur, autour du point d'ancrage du panneau pour qu'il ne
        // décolle pas de son bord d'écran.
        float us = MathHelper.clamp(WailaOptions.scale, 0.6f, 1.8f);
        if (us != 1f) {
            float ax = switch (WailaOptions.pos) {
                case TOP_LEFT -> x;
                case TOP_RIGHT -> x + pw;
                default -> x + pw / 2f;
            };
            float ay = WailaOptions.pos == WailaOptions.Pos.BOTTOM ? y + ph : y;
            m.translate(ax, ay, 0);
            m.scale(us, us, 1f);
            m.translate(-ax, -ay, 0);
        }

        // ── PASSE 1a : style HUD unifié — panneau noir translucide arrondi
        // (l'asset 9-slice « timbre vert » est retiré : plus d'ornements) ──
        HarborShaders.rrect(ctx, x, y, pw, ph, 6f, (int) (a * 0x99) << 24);
        ctx.draw();

        // ── géométrie de la zone de contenu (dans le creux vert) ─────
        int cx = x + IN_L + PAD;
        int cy = y + IN_T + PAD;
        int cw = pw - IN_L - IN_R - PAD * 2;

        // ── PASSE 1b : les formes SDF (barre de progression) ─────────
        int barY = cy + HEAD_H + lineCount * LINE_H + BAR_GAP;
        int barW = Math.max(8, cw - progressLabelW - 6);
        if (progress >= 0) {
            HarborShaders.rrect(ctx, cx, barY, barW, BAR_H, BAR_H / 2f, aPanel | BAR_BG);
            HarborShaders.rrect(ctx, cx, barY, Math.max(BAR_H, barW * progress), BAR_H,
                    BAR_H / 2f, aPanel | barColor);
            ctx.draw();
        }

        // ── PASSE 2 : l'item ─────────────────────────────────────────
        if (!icon.isEmpty()) {
            ctx.drawItem(icon, cx, cy + 1);
            ctx.draw();
        }

        // ── PASSE 3 : tout le texte ──────────────────────────────────
        TextRenderer tr = mc.textRenderer;
        int tx = cx + (icon.isEmpty() ? 0 : ICON + GAP);
        ctx.drawText(tr, title, tx, cy, aText | INK, false);

        m.push();   // la source est plus petite : 78 %
        m.translate(tx, cy + 10, 0);
        m.scale(0.78f, 0.78f, 1f);
        ctx.drawText(tr, source, 0, 0, aText | SRC, false);
        m.pop();

        int ly = cy + HEAD_H;
        for (int i = 0; i < lineCount; i++) {
            ctx.drawText(tr, LINES.get(i), cx, ly, aText | SUB, false);
            ly += LINE_H;
        }
        if (progress >= 0 && progressLabel != null) {
            ctx.drawText(tr, progressLabel, cx + cw - progressLabelW, barY - 2,
                    aText | INK, false);
        }

        m.pop();
    }

    /**
     * Le cadre {@link #TEX} redécoupé en 9 tranches : les 4 coins gardent leur
     * taille rendue (donc les coins arrondis et la bordure bleu nuit ne se
     * déforment JAMAIS), les 2 bords horizontaux s'étirent en largeur, les 2
     * bords verticaux en hauteur, le centre dans les deux sens.
     *
     * <p>Vu de la largeur : bord gauche fixe {@value #RL} px — centre étiré —
     * bord droit fixe {@value #RR} px. Le centre natif est une plage 100 %
     * uniforme (vérifié pixel à pixel), l'étirement est donc invisible.</p>
     */
    private static void nineSlice(DrawContext ctx, int x, int y, int w, int h) {
        int mw = w - RL - RR;                  // largeur de la tranche centrale
        int mh = h - RT - RB;                  // hauteur de la tranche centrale
        int x1 = x + RL, x2 = x + RL + Math.max(0, mw);
        int y1 = y + RT, y2 = y + RT + Math.max(0, mh);
        int ur = TEX_W - SR, vb = TEX_H - SB;  // origine des tranches droite/bas

        // coins
        ctx.drawTexture(TEX, x,  y,  RL, RT, 0,  0,  SL, ST, TEX_W, TEX_H);
        ctx.drawTexture(TEX, x2, y,  RR, RT, ur, 0,  SR, ST, TEX_W, TEX_H);
        ctx.drawTexture(TEX, x,  y2, RL, RB, 0,  vb, SL, SB, TEX_W, TEX_H);
        ctx.drawTexture(TEX, x2, y2, RR, RB, ur, vb, SR, SB, TEX_W, TEX_H);

        // bords haut / bas — étirés en largeur seulement
        if (mw > 0) {
            ctx.drawTexture(TEX, x1, y,  mw, RT, SL, 0,  SCW, ST, TEX_W, TEX_H);
            ctx.drawTexture(TEX, x1, y2, mw, RB, SL, vb, SCW, SB, TEX_W, TEX_H);
        }
        // bords gauche / droite — étirés en hauteur seulement
        if (mh > 0) {
            ctx.drawTexture(TEX, x,  y1, RL, mh, 0,  ST, SL, SCH, TEX_W, TEX_H);
            ctx.drawTexture(TEX, x2, y1, RR, mh, ur, ST, SR, SCH, TEX_W, TEX_H);
        }
        // centre
        if (mw > 0 && mh > 0) {
            ctx.drawTexture(TEX, x1, y1, mw, mh, SL, ST, SCW, SCH, TEX_W, TEX_H);
        }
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
        } else if (be != null && AccessoriesClientState.inspect()) {
            // LUNETTE D'INSPECTION : le serveur répond aussi pour les blocs à
            // état simple, que la portée standard écartait (cf. Waila.answer).
            poll(pos);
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

        // ── LUNETTE D'INSPECTION : « ce que ça fait », en dernier
        if (AccessoriesClientState.inspect()) descLines(mc, block.asItem());
    }

    /**
     * Ligne(s) de description du bloc visé, réservée(s) à la LUNETTE
     * D'INSPECTION. Le corpus est celui du tooltip ({@link HarborTooltipInfo})
     * — on ne duplique pas un second jeu de textes qui divergerait.
     *
     * <p>Construit UNIQUEMENT depuis {@link #buildBlock}, donc au changement de
     * cible ou toutes les {@link #REFRESH_FRAMES} frames : aucune allocation
     * par frame, et le repli en 3 lignes max garde le panneau borné.</p>
     */
    private static void descLines(MinecraftClient mc, net.minecraft.item.Item item) {
        if (item == Items.AIR) return;
        String key = HarborTooltipInfo.descKey(item);
        if (key == null) return;
        String text = Text.translatable(key).getString();
        if (text.isEmpty() || text.equals(key)) return;   // clé non traduite : on se tait
        int shown = 0;
        for (StringVisitable part : mc.textRenderer.getTextHandler()
                .wrapLines(text, DESC_WRAP, Style.EMPTY)) {
            if (shown++ >= DESC_MAX_LINES) break;
            line(Text.literal(part.getString()));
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
