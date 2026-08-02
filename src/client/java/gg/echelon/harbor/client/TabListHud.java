package gg.echelon.harbor.client;

import com.mojang.blaze3d.systems.RenderSystem;
import gg.echelon.harbor.game.Ranks;
import gg.echelon.harbor.game.SeaRegions;
import gg.echelon.harbor.network.TabListPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * TABLIST HARBOR — la liste vanilla (bandes grises notchées) est annulée par
 * {@code PlayerListHudMixin} et remplacée par un pont de navire en SDF :
 *
 *  • HEADER  : logo HARBOR (Glofin, clampé), compteur d'équipage, puis une
 *              rangée de "chips" — heure de bord, météo, zone marine,
 *              profondeur, événement océan en cours.
 *  • CORPS   : lignes joueurs triées par RANG puis alphabétique, en colonnes
 *              automatiques (jusqu'à 4). Tête de skin, médaillon de rang
 *              coloré, pseudo, tag de clan, jauge de ping 4 barres.
 *  • FOOTER  : adresse du serveur, TPS coloré, devise de la maison.
 *
 * PERF — le layout et TOUS les {@link Text} sont construits dans
 * {@link #refresh} (au plus 3×/s, ou sur changement de taille de fenêtre) et
 * mis en cache : la frame ne fait que dessiner. Rendu en TROIS PASSES
 * séparées (formes SDF → têtes texturées → texte) pour ne jamais entrelacer
 * deux VertexConsumers.
 */
public final class TabListHud {

    // ── habillage : panneau CODÉ + un seul PNG, le blason, dessiné EN DERNIER
    // par-dessus tout (même discipline que RaftScreen : le wordmark ne doit
    // jamais passer derrière une couche). Le fond et l'ombre du header étaient
    // eux aussi des PNG : supprimés au profit du SDF. ──
    // BLASON MENTHE (crest_full) — l'ancien logo.png était le BLEU, hors DA :
    // le vert-cyan du launcher/site est la seule identité (mesuré au pixel,
    // dominantes 96,224,160 contre 128,192,224 pour le bleu). Ratio conservé
    // via les constantes ci-dessous.
    private static final Identifier TEX_LOGO = Identifier.of("harbor", "textures/gui/harbor/crest_full.png");
    private static final int LOGO_W = 2572, LOGO_H = 1671;

    // ── palette ──────────────────────────────────────────────────────────
    private static final int NAVY = 0xFF0D181E;
    private static final int GREEN = 0xFF5AE68C;
    private static final int CREAM = 0xFFF2E9DA;
    private static final int DIM = 0xFF7E96A2;

    // ── géométrie ────────────────────────────────────────────────────────
    private static final int PAD = 15, ROW_H = 19, HEAD = 14, COL_GAP = 12;
    private static final int HEADER_H = 60, FOOTER_H = 26, MAX_ROWS_PER_COL = 15, MAX_COLS = 4;
    private static final float OPEN_MS = 175f;

    // ── état réseau (rang / clan / tps) ──────────────────────────────────
    private static final Map<UUID, TabListPayload.Entry> INFO = new HashMap<>();
    private static volatile float tps = 20f;

    // ── cache de layout ──────────────────────────────────────────────────
    private static final class Row {
        UUID id;
        Identifier skin;
        Text name, rankIcon, clan, ping;
        int rankColor, clanColor, pingColor, bars;
        boolean self;
        int x, y;                 // coin haut-gauche de la ligne
    }

    private static final List<Row> ROWS = new ArrayList<>();
    private static final Map<UUID, Row> POOL = new HashMap<>();   // réutilisation, zéro alloc
    private static final List<Text> CHIPS = new ArrayList<>();
    private static final List<Integer> CHIP_COLORS = new ArrayList<>();

    private static Text countText, onlineLabel, footerText, addrText, tpsText;
    private static int panelX, panelY, panelW, panelH, rowW, colCount, rowsPerCol;
    // géométrie du logo + du socle du header, calculée en refresh() (PERF : pas en render())
    private static int logoX, logoY, logoW, logoH;

    private static long lastRefresh = 0, lastRenderMs = 0, openedAt = 0;
    private static int lastW = -1, lastH = -1;

    private TabListHud() {}

    // ── réseau ───────────────────────────────────────────────────────────
    public static void init() {
        ClientPlayNetworking.registerGlobalReceiver(TabListPayload.ID, (payload, ctx) ->
                ctx.client().execute(() -> {
                    INFO.clear();
                    for (TabListPayload.Entry e : payload.entries()) INFO.put(e.id(), e);
                    tps = (payload.tps10() & 0xFF) / 10f;
                    lastRefresh = 0;                       // force un relayout propre
                }));
        ClientPlayConnectionEvents.DISCONNECT.register((h, c) -> {
            INFO.clear();
            POOL.clear();
            ROWS.clear();
            tps = 20f;
            lastRefresh = 0;
        });
    }

    // ── rendu ────────────────────────────────────────────────────────────
    public static void render(DrawContext ctx) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null) return;

        long now = Util.getMeasuringTimeMs();
        // pas de mixin sur setVisible : un trou de rendu > 160 ms = nouvelle ouverture
        if (now - lastRenderMs > 160) openedAt = now;
        lastRenderMs = now;

        int sw = ctx.getScaledWindowWidth(), sh = ctx.getScaledWindowHeight();
        if (now - lastRefresh > 320 || sw != lastW || sh != lastH) {
            refresh(mc, sw, sh);
            lastRefresh = now;
            lastW = sw;
            lastH = sh;
        }
        if (ROWS.isEmpty()) return;

        // ouverture : fondu + léger slide + scale (ease-out cubique, ~175 ms)
        float p = MathHelper.clamp((now - openedAt) / OPEN_MS, 0f, 1f);
        float e = 1f - (1f - p) * (1f - p) * (1f - p);
        float alpha = e;
        float scale = 0.975f + 0.025f * e;
        float slide = (1f - e) * 12f;

        var m = ctx.getMatrices();
        m.push();
        float cx = panelX + panelW / 2f, cy = panelY + panelH * 0.25f;
        m.translate(cx, cy + slide, 0);
        m.scale(scale, scale, 1f);
        m.translate(-cx, -cy, 0);

        drawShapes(ctx, mc, now, alpha);
        drawHeads(ctx, alpha);
        drawTexts(ctx, mc, alpha);
        drawLogo(ctx, alpha);

        m.pop();
    }

    // ── logo.png, dessiné EN DERNIER par-dessus tout le panneau (même leçon
    // que RaftScreen : le wordmark ne doit plus jamais être « caché derrière »).
    // Déborde légèrement au-dessus du panneau, plonge un peu dans le header. ──
    private static void drawLogo(DrawContext ctx, float a) {
        ctx.draw();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1f, 1f, 1f, a);
        ctx.drawTexture(TEX_LOGO, logoX, logoY, logoW, logoH, 0, 0, LOGO_W, LOGO_H, LOGO_W, LOGO_H);
        ctx.draw();
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        RenderSystem.disableBlend();
    }

    // ── PASSE 1 : formes SDF ─────────────────────────────────────────────
    private static void drawShapes(DrawContext ctx, MinecraftClient mc, long now, float a) {
        int sw = ctx.getScaledWindowWidth(), sh = ctx.getScaledWindowHeight();
        // voile global : le monde recule
        HarborShaders.rrect(ctx, -8, -8, sw + 16, sh + 16, 0, tint(0x55050B10, a));

        // coque : panneau CODÉ (ombre + corps grainy + liseré menthe), comme
        // tous les autres écrans. Les deux PNG (background/shadow) étiraient une
        // texture 1111×1187 sur un panneau de largeur variable — le liseré baké
        // se déformait selon le nombre de colonnes, et ça sortait de la règle
        // « zéro texture UI ». Ici le liseré reste net à toute taille et le
        // fondu d'ouverture s'applique enfin à la coque aussi.
        HarborShaders.shadow(ctx, panelX, panelY + 4, panelW, panelH, 16, 8f, tint(0x88040A0F, a));
        HarborShaders.rrect(ctx, panelX, panelY, panelW, panelH, 16,
                tint(0xF00D181E, a), 0, 0, 0.06f);
        HarborShaders.outline(ctx, panelX, panelY, panelW, panelH, 16, 1.4f, tint(0x555AE68C, a));

        // bandeau d'en-tête légèrement plus clair + trait vert sous le logo
        HarborShaders.rrect(ctx, panelX + 1, panelY + 1, panelW - 2, HEADER_H, 14, tint(0x2214303B, a));
        HarborShaders.rrect(ctx, panelX + PAD, panelY + HEADER_H - 12, 34, 2.5f, 1.25f, tint(GREEN, a));

        // pastille d'équipage (compteur) : pilule verte qui respire
        float pulse = 0.72f + 0.28f * (float) Math.sin(now * 0.0026);
        int cw = 62;
        HarborShaders.rrect(ctx, panelX + panelW - PAD - cw, panelY + 12, cw, 24, 12,
                tint(0x1E5AE68C, a));
        HarborShaders.outline(ctx, panelX + panelW - PAD - cw, panelY + 12, cw, 24, 12, 1f,
                tint(GREEN, a * 0.55f));
        HarborShaders.rrect(ctx, panelX + panelW - PAD - cw + 9, panelY + 21, 6, 6, 3,
                tint(GREEN, a * pulse));

        // chips d'ambiance (heure / météo / zone / profondeur / événement)
        var tr = mc.textRenderer;
        int chipX = panelX + PAD, chipY = panelY + HEADER_H - 32;
        for (int i = 0; i < CHIPS.size(); i++) {
            int w = tr.getWidth(CHIPS.get(i)) + 16;
            if (chipX + w > panelX + panelW - PAD - 70) break;
            HarborShaders.rrect(ctx, chipX, chipY, w, 17, 8.5f, tint(0x2814303B, a));
            HarborShaders.rrect(ctx, chipX + 6, chipY + 7.5f, 3, 3, 1.5f,
                    tint(CHIP_COLORS.get(i), a * 0.9f));
            chipX += w + 6;
        }

        // séparateur header / corps
        HarborShaders.rrect(ctx, panelX + PAD, panelY + HEADER_H - 1, panelW - PAD * 2, 1f, 0.5f,
                tint(0x1FF2E9DA, a));

        // lignes joueurs
        for (int i = 0; i < ROWS.size(); i++) {
            Row r = ROWS.get(i);
            if (r.self) {
                HarborShaders.rrect(ctx, r.x, r.y, rowW, ROW_H - 2, 7, tint(0x1F5AE68C, a));
                HarborShaders.rrect(ctx, r.x, r.y + 3, 2.5f, ROW_H - 8, 1.25f, tint(GREEN, a));
            } else if ((i % 2) == 1) {
                HarborShaders.rrect(ctx, r.x, r.y, rowW, ROW_H - 2, 7, tint(0x12F2E9DA, a));
            }
            // accent PERSONNEL (teinte choisie dans /profil) : liseré gauche,
            // seulement si le joueur en a choisi une. Volontairement distinct
            // du médaillon de rang — la teinte ne doit jamais se faire passer
            // pour un grade.
            int personal = ClientProfiles.tint(r.id);
            if (personal != 0) {
                HarborShaders.rrect(ctx, r.x + 1.5f, r.y + 4, 2f, ROW_H - 10, 1f,
                        tint(0xFF000000 | personal, a * 0.85f));
            }

            // socle de la tête (coins doux) + médaillon de rang
            HarborShaders.rrect(ctx, r.x + 5, r.y + 1, HEAD + 2, HEAD + 2, 4.5f, tint(0x66050B10, a));
            float mx = r.x + 5 + HEAD + 12;
            HarborShaders.rrect(ctx, mx - 6, r.y + (ROW_H - 2) / 2f - 6, 12, 12, 6,
                    tint(dim(r.rankColor, 0.30f), a));

            // jauge de ping : 4 barres croissantes, alignées à droite
            float bx = r.x + rowW - 10;
            for (int b = 0; b < 4; b++) {
                float bh = 3f + b * 2.2f;
                float px = bx - (4 - b) * 4f;
                boolean on = b < r.bars;
                HarborShaders.rrect(ctx, px, r.y + (ROW_H - 2) / 2f + 4 - bh, 2.6f, bh, 1.3f,
                        tint(on ? r.pingColor : 0xFF2A3A44, a * (on ? 1f : 0.5f)));
            }
        }

        // séparateur / footer
        int fy = panelY + panelH - FOOTER_H;
        HarborShaders.rrect(ctx, panelX + PAD, fy, panelW - PAD * 2, 1f, 0.5f, tint(0x1FF2E9DA, a));
        HarborShaders.rrect(ctx, panelX + PAD, fy + 10, 5, 5, 2.5f,
                tint(tpsColor(), a));
    }

    // ── PASSE 2 : têtes de skin (une seule passe texturée) ───────────────
    private static void drawHeads(DrawContext ctx, float a) {
        ctx.draw();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1f, 1f, 1f, a);
        for (Row r : ROWS) {
            if (r.skin == null) continue;
            int hx = r.x + 6, hy = r.y + 2;
            ctx.drawTexture(r.skin, hx, hy, HEAD, HEAD, 8f, 8f, 8, 8, 64, 64);      // visage
            ctx.drawTexture(r.skin, hx, hy, HEAD, HEAD, 40f, 8f, 8, 8, 64, 64);     // calotte
        }
        ctx.draw();
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        RenderSystem.disableBlend();
    }

    // ── PASSE 3 : texte ──────────────────────────────────────────────────
    private static void drawTexts(DrawContext ctx, MinecraftClient mc, float a) {
        var tr = mc.textRenderer;

        // compteur d'équipage (le logo texte est remplacé par logo.png, dessiné en dernier)
        int cw = 62;
        int cxw = tr.getWidth(countText);
        ctx.drawText(tr, countText, panelX + panelW - PAD - cw + 22, panelY + 19, tint(GREEN, a), false);
        ctx.drawText(tr, onlineLabel, panelX + panelW - PAD - cw + 26 + cxw, panelY + 20,
                tint(GREEN, a * 0.72f), false);

        // chips
        int chipX = panelX + PAD, chipY = panelY + HEADER_H - 32;
        for (int i = 0; i < CHIPS.size(); i++) {
            Text t = CHIPS.get(i);
            int w = tr.getWidth(t) + 16;
            if (chipX + w > panelX + panelW - PAD - 70) break;
            ctx.drawText(tr, t, chipX + 13, chipY + 5, tint(0xFFCBDCE4, a), false);
            chipX += w + 6;
        }

        // lignes
        for (Row r : ROWS) {
            int ty = r.y + (ROW_H - 2 - 8) / 2;
            float mx = r.x + 5 + HEAD + 12;
            ctx.drawText(tr, r.rankIcon, (int) (mx - tr.getWidth(r.rankIcon) / 2f), ty,
                    tint(r.rankColor, a), false);
            int nx = (int) mx + 12;
            // pseudos en NOIR (demande direction) : le fond est désormais le
            // panneau bleu clair background.png, le crème n'y était pas lisible.
            ctx.drawText(tr, r.name, nx, ty, tint(r.self ? 0xFF176B3C : 0xFF0A1418, a), false);
            if (r.clan != null) {
                ctx.drawText(tr, r.clan, nx + tr.getWidth(r.name) + 6, ty,
                        tint(r.clanColor, a * 0.9f), false);
            }
            int pw = tr.getWidth(r.ping);
            ctx.drawText(tr, r.ping, r.x + rowW - 30 - pw, ty, tint(DIM, a * 0.85f), false);
        }

        // footer
        int fy = panelY + panelH - FOOTER_H;
        ctx.drawText(tr, tpsText, panelX + PAD + 11, fy + 9, tint(tpsColor(), a), false);
        ctx.drawText(tr, addrText, panelX + PAD + 11 + tr.getWidth(tpsText) + 12, fy + 9,
                tint(DIM, a * 0.8f), false);
        ctx.drawText(tr, footerText, panelX + panelW - PAD - tr.getWidth(footerText), fy + 9,
                tint(DIM, a * 0.65f), false);
    }

    // ── LAYOUT + construction des Text (hors frame) ──────────────────────
    private static void refresh(MinecraftClient mc, int sw, int sh) {
        var handler = mc.getNetworkHandler();
        ROWS.clear();
        CHIPS.clear();
        CHIP_COLORS.clear();
        if (handler == null) return;

        var tr = mc.textRenderer;
        UUID me = mc.player.getUuid();

        List<PlayerListEntry> list = new ArrayList<>(handler.getPlayerList());
        list.sort(Comparator
                .<PlayerListEntry>comparingInt(pe -> -rankOf(pe.getProfile().getId()))
                .thenComparing(pe -> pe.getProfile().getName(), String.CASE_INSENSITIVE_ORDER));

        int maxName = 40;
        for (PlayerListEntry pe : list) {
            UUID id = pe.getProfile().getId();
            Row r = POOL.computeIfAbsent(id, k -> new Row());
            r.id = id;
            r.self = id.equals(me);
            r.skin = pe.getSkinTextures() != null ? pe.getSkinTextures().texture() : null;

            int ri = MathHelper.clamp(rankOf(id), 0, Ranks.RANKS.length - 1);
            Ranks.Rank rank = Ranks.RANKS[ri];
            r.rankColor = 0xFF000000 | rank.color();
            r.rankIcon = HarborUi.t(rank.icon());

            String name = pe.getProfile().getName();
            r.name = HarborUi.t(name);
            maxName = Math.max(maxName, tr.getWidth(r.name));

            TabListPayload.Entry info = INFO.get(id);
            String tag = info != null ? info.clan() : "";
            if (tag != null && !tag.isEmpty()) {
                r.clan = HarborUi.t("[" + tag + "]");
                r.clanColor = clanColor(tag);
                maxName = Math.max(maxName, tr.getWidth(r.name) + tr.getWidth(r.clan) + 6);
            } else {
                r.clan = null;
            }

            int lat = Math.max(0, pe.getLatency());
            r.ping = HarborUi.t(lat + "ms");
            r.bars = lat <= 0 ? 4 : lat < 80 ? 4 : lat < 160 ? 3 : lat < 300 ? 2 : 1;
            r.pingColor = switch (r.bars) {
                case 4 -> 0xFF5AE68C;
                case 3 -> 0xFFB8E65A;
                case 2 -> 0xFFF2C14E;
                default -> 0xFFFF6A5A;
            };
            ROWS.add(r);
        }
        // purge des lignes en cache dont le joueur n'est plus là (anti-fuite lente).
        // BUG : ce bloc était APRÈS le « return » sur ROWS vide — donc jamais
        // exécuté dans le cas qu'il visait justement (liste vidée, changement de
        // monde). Il doit passer avant.
        if (POOL.size() > ROWS.size() * 2 + 8) {
            POOL.keySet().removeIf(k -> INFO.get(k) == null
                    && handler.getPlayerListEntry(k) == null);
        }
        if (ROWS.isEmpty()) return;

        // colonnes : 15 lignes max par colonne, 4 colonnes max
        int n = ROWS.size();
        colCount = MathHelper.clamp((n + MAX_ROWS_PER_COL - 1) / MAX_ROWS_PER_COL, 1, MAX_COLS);
        // BUG : rowsPerCol n'était PAS plafonné à MAX_ROWS_PER_COL. Au-delà de
        // 60 joueurs (4 colonnes × 15), panelH était bien clampé à sh-20 mais
        // les lignes continuaient d'être posées en bodyY + k*ROW_H → elles
        // débordaient du panneau, jusqu'en bas de l'écran. On tronque la liste
        // à ce que le panneau peut réellement contenir.
        rowsPerCol = Math.min(MAX_ROWS_PER_COL, (n + colCount - 1) / colCount);
        int capacity = colCount * rowsPerCol;
        if (n > capacity) {
            ROWS.subList(capacity, n).clear();
            n = capacity;
        }

        rowW = 5 + HEAD + 12 + 12 + maxName + 22 + 34;      // tête + médaillon + nom(+clan) + ping
        panelW = PAD * 2 + colCount * rowW + (colCount - 1) * COL_GAP;
        panelW = Math.min(panelW, sw - 24);
        panelW = Math.max(panelW, 320);
        rowW = (panelW - PAD * 2 - (colCount - 1) * COL_GAP) / colCount;

        panelH = HEADER_H + 8 + rowsPerCol * ROW_H + 6 + FOOTER_H;
        panelH = Math.min(panelH, sh - 20);
        panelX = (sw - panelW) / 2;
        panelY = Math.max(6, (sh - panelH) / 2 - 14);

        // logo.png : centré sur le panneau, déborde légèrement au-dessus (mêmes
        // proportions que Raft/Loto), les crocs du navire plongent dans le header.
        logoW = (int) (panelW * 0.30f);
        logoH = (int) (logoW * (LOGO_H / (float) LOGO_W));
        logoX = panelX + panelW / 2 - logoW / 2;
        int logoBottom = panelY + (int) (logoH * 0.30f);
        logoY = logoBottom - logoH;

        int bodyY = panelY + HEADER_H + 8;
        for (int i = 0; i < n; i++) {
            Row r = ROWS.get(i);
            int c = i / rowsPerCol, k = i % rowsPerCol;
            r.x = panelX + PAD + c * (rowW + COL_GAP);
            r.y = bodyY + k * ROW_H;
        }

        buildHeader(mc, tr, n);
    }

    private static void buildHeader(MinecraftClient mc, net.minecraft.client.font.TextRenderer tr, int n) {
        countText = HarborUi.t(String.valueOf(n));
        onlineLabel = Text.translatable("hud.harbor.tab.online").setStyle(HarborUi.FONT);
        footerText = Text.translatable("hud.harbor.tab.motto").setStyle(HarborUi.FONT);
        tpsText = HarborUi.t(String.format("%.1f TPS", tps));

        var entry = mc.getCurrentServerEntry();
        addrText = HarborUi.t(entry != null ? entry.address
                : Text.translatable("hud.harbor.tab.local").getString());

        // ── chips d'ambiance ─────────────────────────────────────────────
        long tod = mc.world.getTimeOfDay() % 24000L;
        int hh = (int) ((tod / 1000 + 6) % 24), mm = (int) ((tod % 1000) * 60 / 1000);
        addChip(HarborUi.t(String.format("%02d:%02d", hh, mm)), 0xFFF2C14E);

        addChip(Text.translatable(weatherKey(WeatherFx.type())).setStyle(HarborUi.FONT),
                weatherColor(WeatherFx.type()));

        double px = mc.player.getX(), pz = mc.player.getZ();
        int region = SeaRegions.regionId(px, pz);
        addChip(HarborUi.t(SeaRegions.NAMES[region]), 0xFF000000 | SeaRegions.COLORS[region]);

        int depth = (int) Math.round(62 - mc.player.getY());
        addChip(HarborUi.t(depth > 1
                ? Text.translatable("hud.harbor.tab.depth").getString() + " " + depth + " m"
                : Text.translatable("hud.harbor.tab.surface").getString()),
                depth > 30 ? 0xFF54C8E6 : 0xFF9AB0A4);

        var ev = OceanEventHud.ACTIVE;
        if (ev != null && ev.phase() != 2) {
            int id = MathHelper.clamp(ev.eventId(), 0, OCEAN_KEYS.length - 1);
            addChip(Text.translatable(OCEAN_KEYS[id]).setStyle(HarborUi.FONT), 0xFFFF7A5A);
        }
    }

    private static void addChip(Text t, int color) {
        CHIPS.add(t);
        CHIP_COLORS.add(color);
    }

    /** mêmes clés que {@link OceanEventHud} (copie locale : pas de couplage). */
    private static final String[] OCEAN_KEYS = {
            "event.harbor.ocean.debris", "event.harbor.ocean.frenzy",
            "event.harbor.ocean.wave", "event.harbor.ocean.merchant"};

    private static String weatherKey(int type) {
        return switch (type) {
            case WeatherFx.SQUALL -> "hud.harbor.tab.weather.squall";
            case WeatherFx.STORM -> "hud.harbor.tab.weather.storm";
            case WeatherFx.MIST -> "hud.harbor.tab.weather.mist";
            case WeatherFx.GLASS_SEA -> "hud.harbor.tab.weather.glass";
            case WeatherFx.LEAD_SKY -> "hud.harbor.tab.weather.lead";
            case WeatherFx.HURRICANE -> "hud.harbor.tab.weather.hurricane";
            case WeatherFx.AURORA -> "hud.harbor.tab.weather.aurora";
            default -> "hud.harbor.tab.weather.calm";
        };
    }

    private static int weatherColor(int type) {
        return switch (type) {
            case WeatherFx.SQUALL -> 0xFF54C8E6;
            case WeatherFx.STORM -> 0xFF7C8CFF;
            case WeatherFx.MIST -> 0xFFAFC4D6;
            case WeatherFx.GLASS_SEA -> 0xFF7CFFE8;
            case WeatherFx.LEAD_SKY -> 0xFF8A98A2;
            case WeatherFx.HURRICANE -> 0xFFFF6A5A;
            case WeatherFx.AURORA -> 0xFFC88AFF;
            default -> 0xFF5AE68C;
        };
    }

    // ── utilitaires ──────────────────────────────────────────────────────
    private static int rankOf(UUID id) {
        TabListPayload.Entry e = INFO.get(id);
        return e != null ? e.rank() & 0xFF : 0;
    }

    /** couleur de clan déterministe (même tag = même teinte partout). */
    private static int clanColor(String tag) {
        int h = tag.hashCode();
        float hue = ((h >>> 8) & 0xFFFF) / 65535f;
        return 0xFF000000 | (MathHelper.hsvToRgb(hue, 0.45f, 0.95f) & 0xFFFFFF);
    }

    private static int tpsColor() {
        return tps >= 19f ? 0xFF5AE68C : tps >= 15f ? 0xFFF2C14E : 0xFFFF6A5A;
    }

    /** applique l'alpha d'ouverture à une couleur ARGB. */
    private static int tint(int argb, float a) {
        int base = (argb >>> 24) & 0xFF;
        return ((int) (base * MathHelper.clamp(a, 0f, 1f)) << 24) | (argb & 0xFFFFFF);
    }

    /** assombrit (socle du médaillon). */
    private static int dim(int argb, float f) {
        int r = (int) (((argb >> 16) & 0xFF) * f);
        int g = (int) (((argb >> 8) & 0xFF) * f);
        int b = (int) ((argb & 0xFF) * f);
        return (argb & 0xFF000000) | (r << 16) | (g << 8) | b;
    }
}
