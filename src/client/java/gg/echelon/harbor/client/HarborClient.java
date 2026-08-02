package gg.echelon.harbor.client;

import gg.echelon.harbor.client.fx.PortalRenderer;
import gg.echelon.harbor.network.PortalSyncPayload;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;

import java.util.ArrayList;
import java.util.List;

public class HarborClient implements ClientModInitializer {

    /**
     * Enregistre un récepteur réseau SANS pouvoir faire tomber le client.
     *
     * <p>Piège rencontré à l'ouverture du 02/08 : désactiver un système côté
     * serveur (par ex. {@code Clans.init()}) supprime aussi la déclaration de
     * ses types de charge utile, qui vivent dans le même {@code init()}. Le
     * client, lui, continuait d'enregistrer le récepteur correspondant et
     * Fabric levait « no payload type has been registered with name … » —
     * exception non rattrapée dans l'entrypoint client, donc <b>le jeu ne
     * démarrait plus du tout</b>. Un système désactivé pour la soirée
     * empêchait tous les joueurs de lancer Harbor.</p>
     *
     * <p>Ici, l'échec est local : la fonctionnalité concernée est simplement
     * absente, le reste du client démarre. Activer / désactiver un système
     * redevient une opération sûre.</p>
     */
    private static <T extends net.minecraft.network.packet.CustomPayload> void receiver(
            net.minecraft.network.packet.CustomPayload.Id<T> id,
            net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.PlayPayloadHandler<T> handler) {
        try {
            ClientPlayNetworking.registerGlobalReceiver(id, handler);
        } catch (IllegalArgumentException e) {
            gg.echelon.harbor.Harbor.LOGGER.warn(
                    "Harbor — récepteur « {} » ignoré (système serveur désactivé) : {}",
                    id.id(), e.getMessage());
        }
    }

    /** niveau de soif 0-20 sync serveur (HUD gouttes). */
    public static volatile float clientThirst = 20f;
    /** sel dans le sang (0-20) : teinte les gouttes en vert saumâtre. */
    public static volatile float clientSalt = 0f;
    /** jauge affichée : glisse vers clientThirst pour animer la perte. */
    private static float shownThirst = 20f;
    /** timestamp de la dernière perte (flash du HUD). */
    private static long thirstLossAt = 0;

    /** HUD cargo lourd (Phase 3) : sync serveur (CargoHudPayload). count=0 = masqué. */
    public static volatile int cargoCount = 0;
    public static volatile int cargoCap = 1;

    /** dernier tir (recul procédural du rendu first-person). */
    public static long lastShotNanos = 0;
    private static long lastMantleNanos = 0;

    /** maillage + texture du gouvernail (bloc décoratif, rendu par son BER). */
    static float[][] HELM_MESH = null;
    static net.minecraft.util.Identifier HELM_TEX = null;

    /** gunfeel Don Shot : dynamique de mouvement appliquée à toute arme tenue en FP. */
    private static void applyGunfeel(net.minecraft.client.util.math.MatrixStack m) {
        var pl = net.minecraft.client.MinecraftClient.getInstance().player;
        if (pl == null) return;
        long fn = System.nanoTime();
        float dt = ClientState.lastFrameNanos == 0 ? 0.016f
                : Math.min(0.05f, (fn - ClientState.lastFrameNanos) / 1e9f);
        ClientState.lastFrameNanos = fn;

        // bob en 8 lié à la vitesse
        float speed = (float) pl.getVelocity().horizontalLength();
        ClientState.smoothSpeed += (speed - ClientState.smoothSpeed) * Math.min(1, dt * 10);
        ClientState.bobPhase += ClientState.smoothSpeed * dt * 34f;
        float amp = Math.min(1f, ClientState.smoothSpeed / 0.22f);
        float bp = ClientState.bobPhase;
        m.translate(Math.sin(bp) * 0.032f * amp, -Math.abs(Math.cos(bp)) * 0.042f * amp, 0);
        m.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Z.rotationDegrees((float) Math.sin(bp) * 2.2f * amp));

        // pose SNEAK : baissée, plaquée
        ClientState.sneakProg += ((pl.isSneaking() ? 1f : 0f) - ClientState.sneakProg) * Math.min(1, dt * 9);
        float sn = ClientState.sneakProg;
        if (sn > 0.01f) {
            m.translate(0.03f * sn, -0.055f * sn, 0.045f * sn);
            m.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Z.rotationDegrees(-7f * sn));
        }

        // pose SPRINT : l'arme se couche vers l'intérieur
        ClientState.sprintProg += ((pl.isSprinting() ? 1f : 0f) - ClientState.sprintProg) * Math.min(1, dt * 8);
        float sp = ClientState.sprintProg;
        if (sp > 0.01f) {
            m.translate(-0.05f * sp, -0.09f * sp, 0.06f * sp);
            m.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Y.rotationDegrees(30f * sp));
            m.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Z.rotationDegrees(14f * sp));
            m.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_X.rotationDegrees(8f * sp));
        }

        // SWAY élastique : l'arme traîne derrière la souris
        float dyaw = net.minecraft.util.math.MathHelper.wrapDegrees(pl.getYaw() - ClientState.lastYaw);
        float dpitch = pl.getPitch() - ClientState.lastPitch;
        ClientState.lastYaw = pl.getYaw();
        ClientState.lastPitch = pl.getPitch();
        dyaw = net.minecraft.util.math.MathHelper.clamp(dyaw, -10f, 10f);
        dpitch = net.minecraft.util.math.MathHelper.clamp(dpitch, -10f, 10f);
        ClientState.swayYaw += (dyaw - ClientState.swayYaw) * Math.min(1, dt * 14);
        ClientState.swayPitch += (dpitch - ClientState.swayPitch) * Math.min(1, dt * 14);
        m.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Y.rotationDegrees(-ClientState.swayYaw * 0.9f));
        m.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_X.rotationDegrees(ClientState.swayPitch * 0.6f));
        m.translate(-ClientState.swayYaw * 0.0035f, ClientState.swayPitch * 0.0025f, 0);

        // SAUT / ATTERRISSAGE : flotte en l'air, gros dip amorti au sol
        float vy = (float) pl.getVelocity().y;
        if (!pl.isOnGround()) {
            ClientState.airVy = vy;
            m.translate(0, net.minecraft.util.math.MathHelper.clamp(vy * 0.045f, -0.05f, 0.07f), 0);
            ClientState.wasAir = true;
        } else if (ClientState.wasAir) {
            ClientState.wasAir = false;
            ClientState.landNanos = fn;
            ClientState.landStrength = net.minecraft.util.math.MathHelper.clamp(-ClientState.airVy * 1.6f, 0.15f, 1f);
        }
        double landAge = (fn - ClientState.landNanos) / 1e9;
        if (landAge < 0.32 && ClientState.landNanos > 0) {
            float lk = (float) Math.sin(landAge / 0.32 * Math.PI) * ClientState.landStrength;
            m.translate(0, -0.11f * lk, 0.02f * lk);
            m.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_X.rotationDegrees(7f * lk));
        }

        // micro-respiration
        float t = (System.nanoTime() % 4_000_000_000L) / 4_000_000_000f * (float) (Math.PI * 2);
        m.translate(Math.sin(t) * 0.004f, Math.sin(t * 2) * 0.003f, 0);
    }

    /** rendu builtin générique pour un item-mesh tenu (FP/GUI/sol/3e personne). */
    private static void registerHeldMesh(net.minecraft.item.Item item, String meshName, String texName, float scale) {
        registerHeldMesh(item, meshName, texName, scale, false);
    }

    private static void registerHeldMesh(net.minecraft.item.Item item, String meshName, String texName,
                                         float scale, boolean upright) {
        float[][] mesh = gg.echelon.harbor.client.render.MeshRenderer.load(meshName);
        net.minecraft.util.Identifier tex =
                net.minecraft.util.Identifier.of("harbor", "textures/item/" + texName + ".png");
        net.fabricmc.fabric.api.client.rendering.v1.BuiltinItemRendererRegistry.INSTANCE.register(item,
                (stack, mode, matrices, consumers, light, overlay) -> {
                    matrices.push();
                    switch (mode) {
                        case FIRST_PERSON_RIGHT_HAND, FIRST_PERSON_LEFT_HAND -> {
                            matrices.translate(mode == net.minecraft.client.render.model.json.ModelTransformationMode.FIRST_PERSON_LEFT_HAND ? 0.30f : 0.70f, upright ? 0.34f : 0.40f, upright ? 0.55f : 0.45f);
                            matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Y.rotationDegrees(3));
                            applyGunfeel(matrices);
                            GunFeel.applyAds(matrices);   // ADS : glisse vers le centre-bas (voir GunFeel)
                            if (item == gg.echelon.harbor.HarborBlocks.RAFT_HOOK) {
                                HookFeel.apply(matrices);   // windup de charge + détente de lancer
                                // crochet tenu de biais, prêt à être lancé
                                matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Y.rotationDegrees(50));
                            }
                            if (upright) {
                                // bouteille DEBOUTE dans la main, penchée nature
                                matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_X.rotationDegrees(-90));
                                matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Z.rotationDegrees(12));
                            }
                            // RECUL façon Don Shot : ressort amorti après le tir
                            double dt = (System.nanoTime() - lastShotNanos) / 1e9;
                            if (dt < 0.45) {
                                float k = (float) (Math.exp(-dt * 9.0) * Math.cos(dt * 24.0));
                                matrices.translate(0, 0.02f * k, 0.16f * k);
                                matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_X.rotationDegrees(-8f * k));
                            }
                            // RECHARGE : bascule du canon (lu depuis le NBT synchronisé)
                            var cdata = stack.get(net.minecraft.component.DataComponentTypes.CUSTOM_DATA);
                            var cw = net.minecraft.client.MinecraftClient.getInstance().world;
                            if (cdata != null && cw != null) {
                                long until = cdata.copyNbt().getLong("reload_until");
                                if (until > cw.getTime()) {
                                    long total = Math.max(1, cdata.copyNbt().getLong("reload_total"));
                                    float rp = 1f - (until - cw.getTime()) / (float) total;
                                    float tilt = rp < 0.25f ? rp / 0.25f : rp > 0.75f ? (1f - rp) / 0.25f : 1f;
                                    matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Z.rotationDegrees(30f * tilt));
                                    matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_X.rotationDegrees(15f * tilt));
                                    matrices.translate(0, -0.1f * tilt, 0);
                                }
                            }
                            matrices.scale(scale, scale, scale);
                        }
                        case GUI -> {
                            matrices.translate(0.5f, 0.5f, 0.5f);
                            if (upright) {
                                matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_X.rotationDegrees(-78));
                                matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Z.rotationDegrees(18));
                                matrices.scale(0.55f, 0.55f, 0.55f);
                            } else {
                                matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Y.rotationDegrees(90));
                                matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Z.rotationDegrees(-40));
                                matrices.scale(0.4f, 0.4f, 0.4f);
                            }
                        }
                        case GROUND -> {
                            if (upright) {
                                // bouteille POSÉE DEBOUT au sol, tourne doucement
                                double gt = System.nanoTime() / 1e9;
                                matrices.translate(0.5f, 0.34f, 0.5f);
                                matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Y.rotationDegrees((float) (gt * 30 % 360)));
                                matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_X.rotationDegrees(-90));
                                matrices.scale(0.62f, 0.62f, 0.62f);
                            } else {
                                matrices.translate(0.5f, 0.25f, 0.5f);
                                matrices.scale(0.42f, 0.42f, 0.42f);
                            }
                        }
                        default -> {
                            matrices.translate(0.5f, 0.55f, 0.55f);
                            if (upright) {
                                matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_X.rotationDegrees(-90));
                                matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Z.rotationDegrees(15));
                            } else {
                                matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_X.rotationDegrees(65));
                            }
                            matrices.scale(0.55f, 0.55f, 0.55f);
                        }
                    }
                    gg.echelon.harbor.client.render.MeshRenderer.renderRaw(
                            matrices, consumers, light, mesh, tex, false);
                    matrices.pop();
                });
    }

    /**
     * Les écrans du mod sont dessinés pour une échelle GUI de 4, alors que le
     * défaut de Minecraft est 0 (AUTO) — qui varie selon la résolution et cadre
     * mal les menus. On impose donc 4 AU PREMIER LANCEMENT seulement.
     *
     * Ensuite le joueur reste maître : l'échelle est réglable dans les options
     * du mod, et un témoin sur disque évite qu'on écrase son choix au démarrage
     * suivant. MC clampe de lui-même au maximum que la fenêtre supporte.
     */
    public static final int DEFAULT_GUI_SCALE = 4;

    private static void forceGuiScale() {
        java.nio.file.Path flag = net.fabricmc.loader.api.FabricLoader.getInstance()
                .getConfigDir().resolve("harbor-guiscale.done");
        if (java.nio.file.Files.exists(flag)) return;
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK
                .register(new net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.EndTick() {
                    private boolean done = false;
                    @Override public void onEndTick(net.minecraft.client.MinecraftClient c) {
                        if (done || c.options == null) return;
                        done = true;
                        if (c.options.getGuiScale().getValue() != DEFAULT_GUI_SCALE) {
                            c.options.getGuiScale().setValue(DEFAULT_GUI_SCALE);
                            c.options.write();
                            c.onResolutionChanged();
                        }
                        try {
                            java.nio.file.Files.createDirectories(flag.getParent());
                            java.nio.file.Files.writeString(flag, "1");
                        } catch (Exception ignored) {}
                    }
                });
    }

    /**
     * HUD CARGO LOURD (Phase 3) — indicateur SDF discret au coin bas-gauche
     * (façon la jauge de soif) : icône caisse + « n/cap » + rappel « rentre au
     * port ». Ne s'affiche que cargo porté &gt; 0 ; vire au rouge en surcharge.
     * Rendu via HudRenderCallback → naturellement masqué quand un écran est ouvert.
     */
    private static void renderCargoHud(net.minecraft.client.gui.DrawContext ctx) {
        var mc = net.minecraft.client.MinecraftClient.getInstance();
        if (mc.player == null || mc.options.hudHidden || mc.player.isSpectator() || cargoCount <= 0) return;
        var tr = mc.textRenderer;
        int sh = ctx.getScaledWindowHeight();
        boolean over = cargoCount > cargoCap;
        String txt = cargoCount + "/" + cargoCap;
        String caption = HarborUi.tr(over ? "harbor.hud.cargo.over" : "harbor.hud.cargo.ok");

        int pad = 6, iconW = 12, gap = 5;
        int contentW = iconW + gap + Math.max(tr.getWidth(HarborUi.t(txt)), tr.getWidth(HarborUi.t(caption)));
        int boxW = contentW + pad * 2, boxH = 26;
        int x = 6, y = sh - boxH - 6;

        // pilule sombre + surface bombée (cohérence DA)
        HarborShaders.rrect(ctx, x, y, boxW, boxH, 7, over ? 0xC0401414 : 0xB0101C2E);
        HarborShaders.embossTop(ctx, x, y, boxW, boxH, 7);

        // icône caisse SDF (planches croisées)
        int ix = x + pad, iy = y + (boxH - iconW) / 2;
        int crate = over ? 0xFFE0645A : 0xFFC77E1F;
        HarborShaders.rrect(ctx, ix, iy, iconW, iconW, 2.5f, crate);
        HarborShaders.rrect(ctx, ix + 1, iy + iconW / 2f - 0.6f, iconW - 2, 1.3f, 0.6f, 0x66000000);
        HarborShaders.rrect(ctx, ix + iconW / 2f - 0.6f, iy + 1, 1.3f, iconW - 2, 0.6f, 0x66000000);

        // texte : n/cap (haut) + rappel (bas)
        int tx = ix + iconW + gap;
        ctx.drawText(tr, HarborUi.t(txt), tx, y + 5, over ? 0xFFFFC0B8 : 0xFFF2D79A, false);
        ctx.drawText(tr, HarborUi.t(caption), tx, y + 15, over ? 0xFFE0645A : 0xFFAFC2CC, false);
    }

    @Override
    public void onInitializeClient() {
        ClientPerf.init();    // /harborperf — profilage par frame du rendu Harbor
        HarborShaders.init();
        RisoOverlay.init();   // grain riso plein écran sur les écrans Harbor (DA timbre)
        WikiSidePanel.init(); // wiki latéral façon JEI, greffé sur tous les HandledScreen
        forceGuiScale();

        // fiches d'action visuelles : pipeline vanilla (getTooltipData mixin →
        // notre TooltipData → composant de rendu). Le tooltip custom Harbor
        // appelle ActionTooltipComponent.render directement.
        // FICHES D'ACTION RETIRÉES (décision patron) : les infobulles
        // reviennent au contenu VANILLA. Seul le liseré menthe reste (cf.
        // TooltipBackgroundMixin). Le composant existe toujours, il n'est
        // simplement plus branché.
        // net.fabricmc.fabric.api.client.rendering.v1.TooltipComponentCallback.EVENT.register(data ->
        // data instanceof gg.echelon.harbor.client.tooltip.TooltipActions.FicheData fd
        // ? new gg.echelon.harbor.client.tooltip.ActionTooltipComponent(fd.fiche())
        // : null);

        // titre + icône de la fenêtre = identité Harbor (posé au premier tick,
        // dès que la fenêtre GLFW existe ; le titre est ensuite tenu par
        // WindowTitleMixin face aux ré-écritures du jeu).
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK
                .register(client -> WindowBranding.apply(client));

        // Interface de clan : /clan pousse l'état complet. Si l'écran est déjà
        // ouvert on le rafraîchit sur place (le serveur renvoie toutes les 2 s
        // tant qu'il est affiché) ; sinon on l'ouvre.
        //
        // DÉSACTIVÉ ouverture 02/08, EN MÊME TEMPS que `Clans.init()`
        // (Harbor.java) — et c'est OBLIGATOIRE : les types de charge utile sont
        // déclarés dans `Clans.init()`. Enregistrer le récepteur sans eux lève
        // « no payload type has been registered with name harbor:clan_ui » et
        // le client NE DÉMARRE PLUS DU TOUT. Les deux blocs se réactivent
        // ensemble, jamais l'un sans l'autre.
        //
        // receiver(
        //         gg.echelon.harbor.network.ClanUiPayload.ID, (payload, context) ->
        //                 context.client().execute(() -> {
        //                     if (context.client().currentScreen instanceof ClanScreen cs) cs.update(payload);
        //                     else context.client().setScreen(new ClanScreen(payload));
        //                 }));
        // écran /perms : rafraîchi sur place si déjà ouvert, sinon ouvert.
        receiver(
                gg.echelon.harbor.network.PermsUiPayload.ID, (payload, context) ->
                        context.client().execute(() -> {
                            if (context.client().currentScreen instanceof PermsScreen ps) ps.update(payload);
                            else if (payload.open()) context.client().setScreen(new PermsScreen(payload));
                        }));
        // panneau /staff : rafraîchi sur place si déjà ouvert, sinon ouvert.
        receiver(
                gg.echelon.harbor.network.StaffUiPayload.ID, (payload, context) ->
                        context.client().execute(() -> {
                            if (context.client().currentScreen instanceof StaffScreen ss) ss.update(payload);
                            else if (payload.open()) context.client().setScreen(new StaffScreen(payload));
                        }));
        // écran /battlepass : rafraîchi sur place si déjà ouvert, sinon ouvert.
        receiver(
                gg.echelon.harbor.network.BattlePassUiPayload.ID, (payload, context) ->
                        context.client().execute(() -> {
                            if (context.client().currentScreen instanceof BattlePassScreen bps) bps.update(payload);
                            else if (payload.open()) context.client().setScreen(new BattlePassScreen(payload));
                        }));
        gg.echelon.harbor.client.render.HarborArmorRender.init();   // silhouettes 3D des sets d'armure
        gg.echelon.harbor.client.render.HarborUndeadRenderers.init();   // morts-vivants marins + 3 mini-boss
        HarborChestsClient.init();   // écran des coffres progressifs
        HarborMachinesClient.init();  // écran générique des machines (grill, tamis, creuset…)
        HarborRanchClient.init();     // BER du vivier (créatures qui nagent, sans entité) — Phase 1 ranch
        HarborAgricultureClient.init();  // renderers corbeau + tracteur (modèles 3D faits main)
        HarborLighthouseClient.init(); // BER du phare défensif (tour + lanterne rotative + faisceau)
        HarborDarkBeaconClient.init(); // BER du phare d'ombre (tour deepslate + cristal + nappe au sol)
        gg.echelon.harbor.client.HarborRaidersClient.initClient();   // rendus mouette/glouton
        // Codex du marin (équivalent NEI) : touche H
        var codexKey = net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper.registerKeyBinding(
                new net.minecraft.client.option.KeyBinding("key.harbor.codex",
                        org.lwjgl.glfw.GLFW.GLFW_KEY_H, "key.category.harbor"));
        ClientPerf.tick("kb-codex", client -> {
            while (codexKey.wasPressed()) {
                if (client.currentScreen == null) client.setScreen(new WikiScreen(true));
            }
        });

        // ── changement de langue : touche dédiée → écran langue vanilla ──
        var langKey = net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper.registerKeyBinding(
                new net.minecraft.client.option.KeyBinding("key.harbor.language",
                        org.lwjgl.glfw.GLFW.GLFW_KEY_L, "key.category.harbor"));
        ClientPerf.tick("kb-lang", client -> {
            while (langKey.wasPressed()) {
                if (client.currentScreen == null) client.setScreen(
                        new net.minecraft.client.gui.screen.option.LanguageOptionsScreen(
                                null, client.options, client.getLanguageManager()));
            }
        });

        // ── salons vocaux : touche Y = menu façon Discord ─────────────
        var roomsKey = net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper.registerKeyBinding(
                new net.minecraft.client.option.KeyBinding("key.harbor.voice_rooms",
                        org.lwjgl.glfw.GLFW.GLFW_KEY_Y, "key.category.harbor"));
        ClientPerf.tick("kb-rooms", client -> {
            while (roomsKey.wasPressed()) {
                if (client.currentScreen == null) client.setScreen(new VoiceRoomsScreen());
            }
        });

        HudOptions.load();     // visibilité/échelle/ancre/teinte des HUDs custom (config/harbor-huds.json)
        HudEditScreen.initCommand();   // /hudedit : éditeur de HUD à la souris
        OceanEventHud.init();
        WorldEventHud.init();  // PHASE 4 : bannière + boussole des événements de monde (Fort/Navire/Kraken)
        VoyageHud.init();      // cap/distance vers la zone du contrat suivi (Phase 2)
        ClanEventHud.init();   // scoreboard des événements de clan (haut droite)
        // scoreboard de l'état joueur : DÉSORMAIS un vrai scoreboard vanilla (sidebar),
        // poussé par paquets bas niveau depuis gg.echelon.harbor.game.ScoreboardHud (serveur)
        // — plus aucun rendu client à enregistrer ici.
        TabListHud.init();     // liste des joueurs Harbor (touche Tab, remplace le vanilla)
        WailaHud.init();       // panneau d'identification de la cible visée (équivalent WAILA)
        TpRequestHud.init();   // panneau SDF des demandes de TP (/tpa) + raccourcis V/B
        ToastHud.init();       // toasts SDF des confirmations (home, heal, gamemode…) + AFK
        JoinFeedHud.init();    // fil de connexions join/leave (bas-droite, détourné du chat)
        InfoFeedHud.init();    // FIL D'INFOS : tout le bruit systémique du mod (milieu-gauche)
        AchievementToastHud.init();   // toast « succès débloqué » (item + nom, coin haut-droit)
        QuestToastHud.init();   // toast « objectif accompli » (Journal de bord, coin haut-gauche)
        JobToastHud.init();     // toast « niveau de métier » (bannière + éclat, coin haut-droit)
        JobXpHud.init();        // micro-barre d'XP de métier (flash au-dessus de la hotbar)
        // ── overlays PvP (tous éditables, tous masqués par défaut sauf EffectsHud) ──
        PvpHuds.init();        // FPS / CPS / ping / coordonnées+profondeur / vitesse
        ArmorHud.init();       // durabilité armure + main (rouge clignotant sous 10 %)
        EffectsHud.init();     // effets de potion, tri par durée croissante (visible par défaut)
        KeystrokesHud.init();  // pavé de touches réellement liées + clics
        TargetHud.init();      // cible visée : nom + barre de vie texturée (hp/*.png)
        // balises monde au-dessus des objets flottants (billboard, cf. CrateFx)
        ClientPerf.world("drift-waypoint", gg.echelon.harbor.client.fx.WaypointFx::render);
        gg.echelon.harbor.client.fx.GraveWaypointFx.init();   // faisceau + marqueur écran des tombes
        gg.echelon.harbor.client.fx.BuildCuiFx.init();   // CUI de l'outil de build (boîte de sélection 3D)
        gg.echelon.harbor.client.fx.MasonWandFx.init();  // aperçu de pose de la baguette du charpentier
        // ReplayMod : pas d'enregistrement auto. DIFFÉRÉ au premier tick —
        // appelé depuis onInitializeClient, ReplayMod créait une texture GL
        // avant que le contexte OpenGL n'existe (crash natif au démarrage,
        // Image.toTexture → glGenTextures).
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK
                .register(new net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.EndTick() {
                    private boolean done;
                    @Override public void onEndTick(net.minecraft.client.MinecraftClient c) {
                        if (done) return;
                        done = true;
                        ModsBridge.applyRecordingDefaults();
                    }
                });
        gg.echelon.harbor.client.fx.CannonAimFx.init();  // poste de tir : visée libre + parabole + GUI canon
        // GUI de l'outil de build : rafraîchie sur place si ouverte, sinon ouverte (drapeau open)
        receiver(
                gg.echelon.harbor.network.BuildUiPayload.ID, (payload, context) ->
                        context.client().execute(() -> {
                            if (context.client().currentScreen instanceof BuildToolScreen bs) bs.update(payload);
                            else if (payload.open()) context.client().setScreen(new BuildToolScreen(payload));
                        }));
        UnderSheetFx.init();   // voile « sous l'eau » dans la poche entre eau vanilla et nappe de houle
        gg.echelon.harbor.client.fx.ThanksHud.init();  // remerciement de soutien (achat boutique / vote)
        gg.echelon.harbor.client.HarborSubmarineClient.init();
        gg.echelon.harbor.client.fx.SonarFx.init();   // sonar sous-marin (ondes + radar)
        receiver(gg.echelon.harbor.network.WeatherPayload.ID,
                (payload, ctx) -> gg.echelon.harbor.client.WeatherFx.handle(payload));
        ClientPerf.hud("weather-hud", 
                (ctx2, tick) -> gg.echelon.harbor.client.WeatherFx.renderHud(ctx2));
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client2) -> gg.echelon.harbor.client.WeatherFx.reset());
        // NUITS VARIABLES : état décidé serveur (voile/vignette : NightOverlayMixin)
        receiver(gg.echelon.harbor.network.NightPayload.ID,
                (payload, ctx) -> gg.echelon.harbor.client.NightFx.handle(payload));
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client2) -> gg.echelon.harbor.client.NightFx.reset());
        // ARMEMENT : portées de grappin effectives (WaypointFx) — retour aux bases
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client2) -> LabClientState.reset());
        // FUITES CLIENT : ces trois états n'étaient purgés nulle part et
        // survivaient d'un serveur à l'autre (cosmétiques de tous les joueurs
        // croisés, éclairs en vol, événements marins expirés).
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client2) -> {
                    gg.echelon.harbor.client.ClientCosmetics.reset();
                    gg.echelon.harbor.client.fx.OceanRenderer.reset();
                    gg.echelon.harbor.client.fx.LightningFx.reset();
                });
        receiver(gg.echelon.harbor.network.RaftCrewPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen instanceof RaftScreen rs) rs.update(payload);
                    else ctx.client().setScreen(new RaftScreen(payload));
                }));
        // structure du radeau → miniature 3D vivante de l'écran /raft
        receiver(gg.echelon.harbor.network.RaftPreviewPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen instanceof RaftScreen rs) rs.updatePreview(payload);
                    else if (ctx.client().currentScreen instanceof RaftUpgradeScreen ru) ru.updatePreview(payload);
                }));
        receiver(gg.echelon.harbor.network.VoiceRoomsPayload.ID,
                (payload, ctx) -> {
                    int before = VoiceRoomsScreen.DATA.myRoom();
                    VoiceRoomsScreen.DATA = payload;
                    // son join/leave quand MON salon change (sync serveur)
                    if (before != payload.myRoom() && ctx.player() != null) {
                        ctx.player().playSound(payload.myRoom() >= 0
                                ? gg.echelon.harbor.HarborSounds.VOICE_JOIN
                                : gg.echelon.harbor.HarborSounds.VOICE_LEAVE, 0.6f, 1.0f);
                    }
                });

        // ── voix de proximité : V = push-to-talk ──────────────────────
        var pttKey = net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper.registerKeyBinding(
                new net.minecraft.client.option.KeyBinding("key.harbor.voice_ptt",
                        org.lwjgl.glfw.GLFW.GLFW_KEY_V, "key.category.harbor"));
        ClientPerf.tick("voice-ptt", client -> {
            Voice.setTalking(client.world != null && pttKey.isPressed());
            if (client.world != null && client.world.getTime() % 40 == 0) Voice.tickCleanup();
        });
        receiver(gg.echelon.harbor.network.VoiceDownPayload.ID,
                (payload, ctx) -> Voice.receive(payload));

        // overlay vocal : pilules tête de skin + barres de niveau
        ClientPerf.hud("voice-overlay", 
                (ctx, tick) -> VoiceOverlay.render(ctx));

        // ── emotes (roue touche G) + bulles de chat au-dessus des têtes ──
        var emoteKey = net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper.registerKeyBinding(
                new net.minecraft.client.option.KeyBinding("key.harbor.emotes",
                        org.lwjgl.glfw.GLFW.GLFW_KEY_G, "key.category.harbor"));
        ClientPerf.tick("kb-emote", client -> {
            while (emoteKey.wasPressed()) {
                if (client.currentScreen == null) client.setScreen(new EmoteWheelScreen());
            }
        });
        receiver(gg.echelon.harbor.network.EmoteShowPayload.ID,
                (payload, ctx) -> ctx.client().execute(() ->
                        gg.echelon.harbor.client.fx.OverheadFx.emote(payload.player(), payload.id())));
        receiver(gg.echelon.harbor.network.ChatBubblePayload.ID,
                (payload, ctx) -> ctx.client().execute(() ->
                        gg.echelon.harbor.client.fx.OverheadFx.chat(payload.player(), payload.message())));

        // ── cosmétiques : état perso (ouvre l'écran) + diffusion des équipés ──
        receiver(gg.echelon.harbor.network.CosmeticsDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen instanceof CosmeticsScreen cs) cs.update(payload);
                    else ctx.client().setScreen(new CosmeticsScreen(payload));
                }));
        receiver(gg.echelon.harbor.network.CosmeticEquipPayload.ID,
                (payload, ctx) -> ctx.client().execute(() ->
                        gg.echelon.harbor.client.ClientCosmetics.update(payload)));

        // chat coloré : droit de colorer (rang/OP) poussé par le serveur
        receiver(gg.echelon.harbor.network.ChatPermPayload.ID,
                (payload, ctx) -> ctx.client().execute(() ->
                        gg.echelon.harbor.client.ChatColors.allowed = payload.colors()));

        // 📍 canal proche : contour lumineux autour de celui qui te parle
        receiver(gg.echelon.harbor.network.ChatSpeakerPayload.ID,
                (payload, ctx) -> ctx.client().execute(() ->
                        gg.echelon.harbor.client.fx.SpeakerFx.speak(payload.player())));

        // /rang → menu progression
        receiver(gg.echelon.harbor.network.RankDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() ->
                        ctx.client().setScreen(new RanksScreen(payload.ticks()))));

        // ── journal de bord : touche J ou /journal ────────────────────
        var logbookKey = net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper.registerKeyBinding(
                new net.minecraft.client.option.KeyBinding("key.harbor.logbook",
                        org.lwjgl.glfw.GLFW.GLFW_KEY_J, "key.category.harbor"));
        ClientPerf.tick("kb-logbook", client -> {
            while (logbookKey.wasPressed()) {
                if (client.currentScreen == null && client.getNetworkHandler() != null) {
                    ClientPlayNetworking.send(new gg.echelon.harbor.network.LogbookActionPayload(1));
                }
            }
        });
        receiver(gg.echelon.harbor.network.LogbookDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen instanceof LogbookScreen ls) ls.update(payload);
                    else ctx.client().setScreen(new LogbookScreen(payload));
                }));

        // ── portefeuille : /money ─────────────────────────────────────
        receiver(gg.echelon.harbor.network.WalletPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen instanceof WalletScreen ws) ws.update(payload);
                    else ctx.client().setScreen(new WalletScreen(payload));
                }));

        // ── profil : teinte + skin, diffusé pour TOUS les joueurs ────
        receiver(gg.echelon.harbor.network.ProfilePayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    ClientProfiles.set(payload);
                    // seul le paquet de /profil ouvre l'écran ; les diffusions
                    // passives (autres joueurs) ne font qu'alimenter le cache
                    if (payload.open() && ctx.client().player != null
                            && payload.player().equals(ctx.client().player.getUuid())) {
                        ctx.client().setScreen(new ProfileScreen());
                    }
                }));

        // ── succès : /succes ou /achievements ────────────────────────
        receiver(gg.echelon.harbor.network.AchievementsDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    // le cache alimente aussi l'onglet SUCCÈS de l'arbre de quêtes
                    ClientAchievements.set(payload);
                    // l'écran est déjà ouvert : on ne fait qu'alimenter le cache,
                    // sinon /succes rouvrirait l'écran et perdrait la sélection
                    if (ctx.client().currentScreen instanceof QuestTreeScreen) { /* cache seul */ }
                    // /succes ouvre l'arbre DIRECTEMENT sur l'onglet SUCCÈS
                    else ctx.client().setScreen(new QuestTreeScreen(null, 1));
                }));

        // ── bestiaire des créatures : /bestiaire mobs ou /creatures ──
        receiver(gg.echelon.harbor.network.MobDexDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen instanceof MobDexScreen ms) ms.update(payload);
                    else if (payload.open()) ctx.client().setScreen(new MobDexScreen(payload));
                }));

        // boussole hub → écran de raccourcis (grille de destinations)
        receiver(gg.echelon.harbor.network.HubOpenPayload.ID,
                (payload, ctx) -> ctx.client().execute(() ->
                        ctx.client().setScreen(new HubScreen(payload.unlocked()))));

        // loto (/loto) : état complet → ouvre/rafraîchit l'écran ; numéro tiré → anim
        receiver(gg.echelon.harbor.network.LotoStatePayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen instanceof LotoScreen ls) ls.update(payload);
                    else ctx.client().setScreen(new LotoScreen(payload));
                }));
        receiver(gg.echelon.harbor.network.LotoDrawPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen instanceof LotoScreen ls) ls.onDraw(payload);
                }));

        // lucky block : le serveur a DÉJÀ tiré l'issue, l'écran ne fait que la
        // révéler (machine à sous). Refuser d'ouvrir si un écran est en cours
        // évite d'éjecter le joueur d'un coffre ; l'effet s'applique quand même.
        receiver(gg.echelon.harbor.network.LuckySpinPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen == null)
                        ctx.client().setScreen(new LuckySlotScreen(payload));
                }));

        // lucky block NITRO : jumeau à CINQ rouleaux, paquet séparé du doré.
        // Même invariant : l'issue est déjà tirée serveur, l'écran ne fait que
        // la révéler, et l'effet s'applique même si on n'ouvre pas l'écran.
        receiver(gg.echelon.harbor.network.NitroSpinPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen == null)
                        ctx.client().setScreen(new NitroSlotScreen(payload));
                }));

        // lucky block : CATALOGUE des issues (clic droit sur le bloc posé). Le
        // paquet ne transporte QUE les poids — jamais l'issue en cours, donc
        // aucun spoiler possible même en plein tirage.
        receiver(gg.echelon.harbor.network.LuckyCatalogPayload.ID,
                (payload, ctx) -> ctx.client().execute(() ->
                        ctx.client().setScreen(new LuckyCatalogScreen(
                                payload.weights(), payload.jobWeights(), payload.tab()))));

        // boutique du serveur (/shop) : catalogue complet → ouvre l'écran ;
        // résultat de transaction → solde faisant autorité + retour sonore
        receiver(gg.echelon.harbor.network.ShopDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen instanceof ShopScreen ss) ss.apply(payload);
                    else ctx.client().setScreen(new ShopScreen(payload));
                }));
        receiver(gg.echelon.harbor.network.ShopResultPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen instanceof ShopScreen ss) ss.onResult(payload);
                }));

        // wiki / guide in-game (/wiki, /guide, /aide, ou carte « Guide » du hub)
        receiver(gg.echelon.harbor.network.WikiOpenPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen instanceof WikiScreen ws) ws.open(payload.category());
                    else ctx.client().setScreen(new WikiScreen(payload.category()));
                }));

        // registre des voyages / carte de zone (Phase 2) : ouvre/rafraîchit selon
        // le flag d'écran, et met à jour le cap du HUD sur la 1re région active
        receiver(gg.echelon.harbor.network.VoyagesDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    VoyageHud.setTargetRegion(payload.active().isEmpty()
                            ? -1 : payload.active().get(0).region());
                    if (payload.screen() == 1) {
                        if (ctx.client().currentScreen instanceof VoyageMapScreen ms) ms.update(payload);
                        else if (payload.open()) ctx.client().setScreen(new VoyageMapScreen(payload));
                    } else {
                        if (ctx.client().currentScreen instanceof VoyagesScreen vs) vs.update(payload);
                        else if (payload.open()) ctx.client().setScreen(new VoyagesScreen(payload));
                    }
                }));

        // /coque → écran des paliers de coque (Phase 3) : ouvre/rafraîchit
        receiver(gg.echelon.harbor.network.HullDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen instanceof HullScreen hs) hs.update(payload);
                    else if (payload.open()) ctx.client().setScreen(new HullScreen(payload));
                }));

        // /comptoir + /reputation → écran comptoir (cargo + factions), Phase 3
        receiver(gg.echelon.harbor.network.ComptoirDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen instanceof ComptoirScreen cs) cs.update(payload);
                    else if (payload.open()) ctx.client().setScreen(new ComptoirScreen(payload));
                }));

        // /bourse → écran d'échange CoinZ↔émeraude↔PR (Phase 5)
        receiver(gg.echelon.harbor.network.BourseDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen instanceof BourseScreen bs) bs.update(payload);
                    else if (payload.open()) ctx.client().setScreen(new BourseScreen(payload));
                }));

        // /classements → écran des classements agrégés (lecture seule, Phase 5)
        receiver(gg.echelon.harbor.network.LeaderboardsDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen instanceof LeaderboardsScreen ls) ls.update(payload);
                    else ctx.client().setScreen(new LeaderboardsScreen(payload));
                }));

        // HUD cargo lourd (Phase 3) : indicateur SDF discret, sync serveur
        receiver(gg.echelon.harbor.network.CargoHudPayload.ID,
                (payload, ctx) -> { cargoCount = payload.count(); cargoCap = payload.cap(); });
        ClientPerf.hud("cargo-hud", 
                (ctx, tick) -> renderCargoHud(ctx));

        // /firestreak → série de CONNEXIONS : alimente le HUD, et ouvre l'écran
        // seulement si le serveur l'a demandé (open=true).
        FirestreakHud.init();
        receiver(gg.echelon.harbor.network.FirestreakDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    FirestreakHud.accept(payload);
                    if (ctx.client().currentScreen instanceof FirestreakScreen fs) fs.update(payload);
                    else if (payload.open()) ctx.client().setScreen(new FirestreakScreen(payload));
                }));

        // /vote → écran des sites de vote
        receiver(gg.echelon.harbor.network.VoteDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    // rafraîchit l'écran s'il est déjà ouvert (le serveur repousse
                    // l'état après chaque vote validé), sinon l'ouvre.
                    if (ctx.client().currentScreen instanceof VoteScreen vs) vs.update(payload);
                    else if (payload.open()) ctx.client().setScreen(new VoteScreen(payload));
                }));

        // /quetes, /daily → objectifs du jour (open=false : simple refresh)
        receiver(gg.echelon.harbor.network.QuestsDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen instanceof QuestsScreen qs) qs.update(payload);
                    else if (payload.open()) ctx.client().setScreen(new QuestsScreen(payload));
                }));

        // /quetes → ARBRE de la ligne de quêtes (pilier 2)
        receiver(gg.echelon.harbor.network.QuestLinePayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen instanceof QuestTreeScreen qt) qt.update(payload);
                    else if (payload.open()) ctx.client().setScreen(new QuestTreeScreen(payload));
                }));

        // /kits → caisses de ravitaillement
        receiver(gg.echelon.harbor.network.KitsDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen instanceof KitsScreen ks) ks.update(payload);
                    else ctx.client().setScreen(new KitsScreen(payload));
                }));

        // /metiers → les 5 métiers (niveaux, jauges, paliers)
        receiver(gg.echelon.harbor.network.JobsDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    JobTooltipStyle.apply(payload);   // niveaux → ligne de déblocage des tooltips
                    if (ctx.client().currentScreen instanceof JobsScreen js) js.update(payload);
                    else if (payload.open()) ctx.client().setScreen(new JobsScreen(payload));
                }));

        // /labo, bloc laboratoire → améliorations à niveaux (façon CoC).
        // open()=false : simple refresh — on ne force JAMAIS l'ouverture (une
        // fin de recherche pousse un payload même écran fermé).
        receiver(gg.echelon.harbor.network.LabDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    LabClientState.apply(payload);   // portée de grappin effective (WaypointFx)
                    if (ctx.client().currentScreen instanceof LaboScreen ls) ls.update(payload);
                    // l'écran d'améliorations du radeau lit les mêmes pistes
                    else if (ctx.client().currentScreen instanceof RaftUpgradeScreen ru) ru.update(payload);
                    // /labo ouvre désormais l'écran d'améliorations : mêmes
                    // pistes, une seule DA à maintenir (LaboScreen reste en
                    // place mais n'est plus la porte d'entrée).
                    else if (payload.open()) ctx.client().setScreen(new RaftUpgradeScreen(payload));
                }));

        // /accessoires, /curios → 5 emplacements Baubles/Curios. open()=false :
        // simple refresh (aussi poussé à la connexion pour les lunettes de plongée).
        receiver(gg.echelon.harbor.network.AccessoriesDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    AccessoriesClientState.apply(payload);
                    if (ctx.client().currentScreen instanceof AccessoriesScreen as) as.update(payload);
                    else if (payload.open()) ctx.client().setScreen(new AccessoriesScreen(payload));
                }));

        // /coinz → portefeuille (solde, classement, envoi)
        receiver(gg.echelon.harbor.network.CoinzUiPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen instanceof CoinzScreen cs) cs.update(payload);
                    else ctx.client().setScreen(new CoinzScreen(payload));
                }));

        // onglet BOUTIQUE premium du portefeuille (état vip/vip_plus + retours d'achat)
        // DÉSACTIVÉ avec `PremiumShop.init()` (Harbor.java) : type déclaré là-bas,
        // l'enregistrer sans lui empêche le client de démarrer.
        // receiver(gg.echelon.harbor.network.PremiumShopUiPayload.ID,
        //         (payload, ctx) -> ctx.client().execute(() -> {
        //             if (ctx.client().currentScreen instanceof CoinzScreen cs) cs.updateShop(payload);
        //         }));

        // /warps → carte marine
        receiver(gg.echelon.harbor.network.WarpsDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() ->
                        ctx.client().setScreen(new WarpsScreen(payload))));

        // /homes → journal de bord
        receiver(gg.echelon.harbor.network.HomesDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() ->
                        ctx.client().setScreen(new HomesScreen(payload))));

        // bananier : rendu croisillon avec transparence
        net.fabricmc.fabric.api.blockrenderlayer.v1.BlockRenderLayerMap.INSTANCE.putBlock(
                gg.echelon.harbor.HarborBlocks.BANANA_PALM,
                net.minecraft.client.render.RenderLayer.getCutout());

        // redstone verte : fil plat avec transparence
        net.fabricmc.fabric.api.blockrenderlayer.v1.BlockRenderLayerMap.INSTANCE.putBlock(
                gg.echelon.harbor.HarborBlocks.GREEN_REDSTONE,
                net.minecraft.client.render.RenderLayer.getCutout());

        // échelles rapides : plan croisillon transparent comme l'échelle vanilla
        net.fabricmc.fabric.api.blockrenderlayer.v1.BlockRenderLayerMap.INSTANCE.putBlock(
                gg.echelon.harbor.game.HarborLadders.IRON_LADDER,
                net.minecraft.client.render.RenderLayer.getCutout());
        net.fabricmc.fabric.api.blockrenderlayer.v1.BlockRenderLayerMap.INSTANCE.putBlock(
                gg.echelon.harbor.game.HarborLadders.GOLD_LADDER,
                net.minecraft.client.render.RenderLayer.getCutout());
        net.fabricmc.fabric.api.blockrenderlayer.v1.BlockRenderLayerMap.INSTANCE.putBlock(
                gg.echelon.harbor.game.HarborLadders.DIAMOND_LADDER,
                net.minecraft.client.render.RenderLayer.getCutout());

        // spikes minerais : pointes basses avec transparence
        for (net.minecraft.block.Block spike : gg.echelon.harbor.HarborSpikes.SPIKES) {
            net.fabricmc.fabric.api.blockrenderlayer.v1.BlockRenderLayerMap.INSTANCE.putBlock(
                    spike, net.minecraft.client.render.RenderLayer.getCutout());
        }

        // armure Zircon : touche Z = changer de mode
        var zirconKey = net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper.registerKeyBinding(
                new net.minecraft.client.option.KeyBinding("key.harbor.zircon",
                        org.lwjgl.glfw.GLFW.GLFW_KEY_Z, "key.category.harbor"));
        ClientPerf.tick("kb-zircon", client -> {
            while (zirconKey.wasPressed()) {
                if (client.player != null) {
                    ClientPlayNetworking.send(gg.echelon.harbor.network.ZirconModePayload.INSTANCE);
                }
            }
        });

        // ── soif : HUD gouttes SDF (rrect) au-dessus de la faim ───────
        receiver(gg.echelon.harbor.network.ThirstPayload.ID,
                (payload, ctx) -> {
                    if (payload.thirst() < clientThirst - 0.01f) thirstLossAt = System.currentTimeMillis();
                    clientThirst = payload.thirst();
                    clientSalt = payload.salt();
                });
        ClientPerf.hud("hud-thirst", (ctx, tick) -> {
            var mc = net.minecraft.client.MinecraftClient.getInstance();
            if (mc.player == null || mc.options.hudHidden || mc.player.isCreative()
                    || mc.player.isSpectator()) return;
            int sw2 = ctx.getScaledWindowWidth(), sh2 = ctx.getScaledWindowHeight();
            // Rangée de faim VANILLA = sh-39 ; les bulles d'air vanilla montent
            // à sh-49 exactement dans les mêmes conditions que ci-dessous. La
            // soif se pose donc un étage au-dessus de la faim, et deux quand
            // les bulles sont là (convention des mods de survie).
            int y = sh2 - 49;
            boolean bubbles = mc.player.isSubmergedIn(net.minecraft.registry.tag.FluidTags.WATER)
                    || mc.player.getAir() < mc.player.getMaxAir();
            if (bubbles) y -= 10;   // laisse la place aux bulles vanilla

            // la jauge affichée glisse vers la vraie valeur (animation de perte)
            shownThirst += (clientThirst - shownThirst) * 0.12f;
            if (Math.abs(clientThirst - shownThirst) < 0.02f) shownThirst = clientThirst;
            // flash blanc bref sur la goutte qui vient de se vider
            float flash = Math.max(0f, 1f - (System.currentTimeMillis() - thirstLossAt) / 600f);

            // SEL : les gouttes virent au vert saumâtre proportionnellement à la
            // salinité — le joueur voit d'un coup d'œil pourquoi sa jauge fond
            // (et le repère 🧂 en bout de rangée nomme la cause).
            float sal = Math.max(0f, Math.min(1f, clientSalt / 20f));
            int dropR = (int) (0x3D + (0x55 - 0x3D) * sal);
            int dropG = (int) (0x9B + (0x8C - 0x9B) * sal);
            int dropB = (int) (0xE8 + (0x3A - 0xE8) * sal);
            int drop = (dropR << 16) | (dropG << 8) | dropB;

            for (int i = 0; i < 10; i++) {
                float x2 = sw2 / 2f + 91 - 8 - i * 8;
                float lvl = Math.max(0f, Math.min(1f, shownThirst / 2f - i));   // 1 goutte = 2 points

                // fond : goutte creuse, discrète
                HarborShaders.rrect(ctx, x2 + 1, y + 1.5f, 5f, 5f, 2.5f, 0x30FFFFFF);
                HarborShaders.rrect(ctx, x2 + 2.5f, y - 0.5f, 2f, 3f, 1f, 0x30FFFFFF);

                if (lvl > 0f) {
                    // remplissage : cercle qui rétrécit avec le niveau (perte lisible)
                    float s = 3f + 2f * lvl;                       // 3→5 px de corps
                    float off = (5f - s) / 2f;
                    int body = (lvl >= 1f ? 0xFF000000 : 0xC0000000) | drop;
                    HarborShaders.rrect(ctx, x2 + 1 + off, y + 1.5f + off, s, s, s / 2f, body, 0.6f, 0f);
                    if (lvl >= 1f) {   // pointe de la goutte, seulement pleine
                        HarborShaders.rrect(ctx, x2 + 2.5f, y - 0.5f, 2f, 3f, 1f, body);
                        // reflet
                        HarborShaders.rrect(ctx, x2 + 2f, y + 2.4f, 1.4f, 1.4f, 0.7f, 0x90DFF1FF);
                    }
                }

                // anneau blanc sur la goutte au bord de la jauge quand on vient de perdre
                if (flash > 0f && Math.abs(shownThirst / 2f - i - 1f) < 1f) {
                    int a = (int) (flash * 200) << 24 | 0xFFFFFF;
                    HarborShaders.outline(ctx, x2 + 0.5f, y - 1f, 6f, 8f, 3f, 1f, a);
                }
            }

            // repère SEL : petite pastille + jauge à gauche des gouttes, visible
            // uniquement quand il y a du sel (aucun bruit visuel sinon)
            if (clientSalt > 0.05f) {
                // (pas de glyphe emoji ici : la police Harbor n'est pas garantie
                //  de le porter — un carré de remplacement serait pire que rien)
                float sx = sw2 / 2f + 91 - 8 - 10 * 8 - 9;
                HarborShaders.rrect(ctx, sx, y + 0.5f, 6f, 6f, 3f, 0x99000000);
                HarborShaders.rrect(ctx, sx + 1f, y + 5.5f - 4f * sal, 4f, 4f * sal, 1.5f, 0xFF7FA24A);
            }
        });

        // faux joueur (bot) : rendu modèle joueur + skin Mojang
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                gg.echelon.harbor.Harbor.BOT,
                gg.echelon.harbor.client.render.BotRenderer::new);

        gg.echelon.harbor.client.HarborArsenalClient.init();   // rendu de la bombe de calamar
        gg.echelon.harbor.client.HarborArrowsClient.init();     // rendu des 15 flèches Harbor

        // boulet de canon : rendu item enflammé
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                gg.echelon.harbor.Harbor.CANNONBALL,
                ctx -> new net.minecraft.client.render.entity.FlyingItemEntityRenderer<>(ctx));

        // noix de coco lancée : rendu item qui tourne
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                gg.echelon.harbor.Harbor.COCONUT_PROJECTILE,
                ctx -> new net.minecraft.client.render.entity.FlyingItemEntityRenderer<>(ctx));

        // trait élémentaire zircon (arc/bâton) : icône item en vol — PLACEHOLDER, pas de beam dédié
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                gg.echelon.harbor.Harbor.ZIRCON_BOLT,
                ctx -> new net.minecraft.client.render.entity.FlyingItemEntityRenderer<>(ctx));

        // crochet lancé : rendu item qui TOURNOIE en vol (rotation X continue),
        // puis se stabilise une fois planté / au retour
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                gg.echelon.harbor.Harbor.HOOK_PROJECTILE,
                ctx -> new net.minecraft.client.render.entity.FlyingItemEntityRenderer<gg.echelon.harbor.entity.HookProjectileEntity>(ctx) {
                    @Override
                    public void render(gg.echelon.harbor.entity.HookProjectileEntity entity, float yaw,
                                       float tickDelta, net.minecraft.client.util.math.MatrixStack matrices,
                                       net.minecraft.client.render.VertexConsumerProvider consumers, int light) {
                        if (entity.isSpinning()) {
                            matrices.push();
                            matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_X
                                    .rotationDegrees((entity.age + tickDelta) * 25f));
                            super.render(entity, yaw, tickDelta, matrices, consumers, light);
                            matrices.pop();
                        } else {
                            super.render(entity, yaw, tickDelta, matrices, consumers, light);
                        }
                    }
                });

        // bouchon de la canne à trois hameçons : tournoie en vol, plonge quand ça mord
        // (zéro allocation par frame : que des matrices de la pile, pas de new)
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                gg.echelon.harbor.Harbor.TRIPLE_BOBBER,
                ctx -> new net.minecraft.client.render.entity.FlyingItemEntityRenderer<gg.echelon.harbor.entity.TripleBobberEntity>(ctx, 0.6f, true) {
                    @Override
                    public void render(gg.echelon.harbor.entity.TripleBobberEntity entity, float yaw,
                                       float tickDelta, net.minecraft.client.util.math.MatrixStack matrices,
                                       net.minecraft.client.render.VertexConsumerProvider consumers, int light) {
                        matrices.push();
                        if (entity.isFlying()) {
                            matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_X
                                    .rotationDegrees((entity.age + tickDelta) * 22f));
                        } else if (entity.isHooked()) {
                            // ça mord : le bouchon plonge et remonte (sinusoïde courte)
                            matrices.translate(0,
                                    -0.12f * net.minecraft.util.math.MathHelper.sin(
                                            (entity.age + tickDelta) * 0.9f) - 0.08f, 0);
                        }
                        super.render(entity, yaw, tickDelta, matrices, consumers, light);
                        matrices.pop();
                    }
                });

        // console offshore
        receiver(gg.echelon.harbor.network.OffshoreDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen instanceof OffshoreScreen os) os.update(payload);
                    else ctx.client().setScreen(new OffshoreScreen(payload));
                }));

        // HUD flottant offshore : sync léger vers les joueurs proches
        receiver(gg.echelon.harbor.network.OffshoreHudPayload.ID,
                (payload, ctx) -> ctx.client().execute(() ->
                        gg.echelon.harbor.client.fx.OffshoreHud.put(payload.pos(), payload.level(),
                                payload.barrels(), payload.capacity(), payload.ratePerMin(), payload.full())));

        // clan : contour lumineux sur les coéquipiers (à travers les murs)
        // DÉSACTIVÉ avec `Clans.init()` — même raison que ClanUiPayload plus
        // haut : le type est déclaré côté serveur dans `Clans.init()`, et
        // l'enregistrer sans lui empêche le client de démarrer.
        // receiver(gg.echelon.harbor.network.ClanMatesPayload.ID,
        //         (payload, ctx) -> ctx.client().execute(() ->
        //                 gg.echelon.harbor.client.fx.OverheadFx.CLAN_MATES =
        //                         new java.util.HashSet<>(payload.mates())));
        ClientPerf.tick("clan-mates", client -> {
            if (client.world == null || client.world.getTime() % 20 != 0) return;
            var mates = gg.echelon.harbor.client.fx.OverheadFx.CLAN_MATES;
            for (var pl : client.world.getPlayers()) {
                boolean mate = mates.contains(pl.getUuid()) && pl != client.player;
                if (pl.isGlowing() != mate && !pl.hasStatusEffect(net.minecraft.entity.effect.StatusEffects.GLOWING)) {
                    pl.setGlowing(mate);   // purement visuel, côté client
                }
            }
        });

        // ── le joueur tangue avec les petites vagues ──────────────────
        ClientPerf.tick("swim-tick", client -> {
            var p = client.player;
            if (p == null || client.world == null) return;
            if (!p.isTouchingWater() || p.hasVehicle() || p.getAbilities().flying) return;
            double eps = 1.5;
            double hx = gg.echelon.harbor.game.Waves.height(client.world, p.getX() + eps, p.getZ())
                    - gg.echelon.harbor.game.Waves.height(client.world, p.getX() - eps, p.getZ());
            double hz = gg.echelon.harbor.game.Waves.height(client.world, p.getX(), p.getZ() + eps)
                    - gg.echelon.harbor.game.Waves.height(client.world, p.getX(), p.getZ() - eps);
            double lift = gg.echelon.harbor.game.Waves.height(client.world, p.getX(), p.getZ());
            var v = p.getVelocity();
            // pente = dérive douce ; houle = petit soulèvement en surface
            p.setVelocity(v.add(-hx * 0.0045, p.isSubmergedInWater() ? 0 : lift * 0.004, -hz * 0.0045));
        });

        // portails de donjon : sync serveur → état client, rendu monde
        receiver(PortalSyncPayload.ID, (payload, ctx) ->
                ctx.client().execute(() -> {
                    List<ClientPortals.P> list = new ArrayList<>(payload.portals().size());
                    for (PortalSyncPayload.Entry e : payload.portals()) {
                        list.add(new ClientPortals.P(e.pos(), e.yaw(), e.name(), e.difficulty(), e.charge()));
                    }
                    ClientPortals.LIST = list;
                }));
        ClientPerf.tick("discord-rpc", client -> {
            // Discord Rich Presence (toutes les 5 s)
            if (client.world != null && client.player != null
                    && client.world.getTime() % 100 == 0) {
                var p2 = client.player;
                String details;
                String state;
                String region = gg.echelon.harbor.game.SeaRegions.name(p2.getX(), p2.getZ());
                if (p2.getY() < -20) {
                    details = "☠ Explore un donjon pirate";
                    state = "Quelque part sous la mer…";
                } else if (p2.isSubmergedInWater()) {
                    details = "🤿 Plonge vers les fonds";
                    state = region;
                } else {
                    details = "⚓ Vit sur son raft";
                    state = region;
                }
                DiscordRPC.update(details, state);
            } else if (client.world == null && client.player == null) {
                DiscordRPC.update("Dans le port", "Menu principal");
            }
            if (client.world != null) {
                // S'ACCROCHER : face à un rebord d'1 bloc, on se hisse dessus
                var mp = client.player;
                if (mp != null && mp.horizontalCollision
                        && client.options.forwardKey.isPressed()
                        && (mp.isOnGround() || mp.isTouchingWater())
                        && System.nanoTime() - lastMantleNanos > 500_000_000L) {
                    var look = mp.getRotationVec(1f);
                    var dir = net.minecraft.util.math.Direction.getFacing(look.x, 0, look.z);
                    var feet = mp.getBlockPos();
                    var wall = feet.offset(dir);
                    var w = client.world;
                    boolean ledge = w.getBlockState(wall).isSolidBlock(w, wall)
                            && !w.getBlockState(wall.up()).isSolidBlock(w, wall.up())
                            && !w.getBlockState(wall.up(2)).isSolidBlock(w, wall.up(2));
                    if (ledge) {
                        lastMantleNanos = System.nanoTime();
                        mp.setVelocity(mp.getVelocity().x + look.x * 0.12,
                                mp.isTouchingWater() ? 0.52 : 0.46,
                                mp.getVelocity().z + look.z * 0.12);
                        mp.playSound(net.minecraft.sound.SoundEvents.ENTITY_PLAYER_ATTACK_SWEEP, 0.3f, 1.5f);
                    }
                }

                // gilet de flottaison : remonte à la surface tout seul (sneak = plonger)
                var pp = client.player;
                if (pp != null && !pp.isSneaking() && pp.isTouchingWater()
                        && pp.getEquippedStack(net.minecraft.entity.EquipmentSlot.CHEST)
                                .getItem() == gg.echelon.harbor.HarborBlocks.FLOAT_VEST
                        && pp.isSubmergedInWater()) {
                    pp.addVelocity(0, 0.055, 0);
                }
            }
        });

        // CLIC GAUCHE = viser (maintien, géré par GunFeel.adsHeld),
        // CLIC DROIT = tir, R = recharge (consomme des munitions)
        var reloadKey = net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper.registerKeyBinding(
                new net.minecraft.client.option.KeyBinding("key.harbor.reload",
                        net.minecraft.client.util.InputUtil.Type.KEYSYM,
                        org.lwjgl.glfw.GLFW.GLFW_KEY_R, "key.category.harbor"));
        ClientPerf.tick("gun-hold", client -> {
            if (client.player == null || client.currentScreen != null) return;
            if (!(client.player.getMainHandStack().getItem() instanceof gg.echelon.harbor.item.PirateGunItem gun)) return;
            if (client.options.useKey.isPressed()
                    && !client.player.getItemCooldownManager().isCoolingDown(gun)) {
                ClientPlayNetworking.send(new gg.echelon.harbor.network.FirePayload(GunFeel.ads > 0.6f));
                lastShotNanos = System.nanoTime();
            }
            while (reloadKey.wasPressed()) {
                ClientPlayNetworking.send(new gg.echelon.harbor.network.ReloadPayload());
            }
        });
        // arme en main : le clic droit ne doit pas interagir avec les blocs (portes…)
        net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.register((player, world, hand, hit) ->
                player.getMainHandStack().getItem() instanceof gg.echelon.harbor.item.PirateGunItem
                        ? net.minecraft.util.ActionResult.FAIL : net.minecraft.util.ActionResult.PASS);
        // arme en main = clic gauche réservé à la visée : ni casse de bloc, ni coup de crosse
        net.fabricmc.fabric.api.event.player.AttackBlockCallback.EVENT.register((player, world, hand, pos, dir) ->
                player.getMainHandStack().getItem() instanceof gg.echelon.harbor.item.PirateGunItem
                        ? net.minecraft.util.ActionResult.FAIL : net.minecraft.util.ActionResult.PASS);
        net.fabricmc.fabric.api.event.player.AttackEntityCallback.EVENT.register((player, world, hand, entity, hit) ->
                player.getMainHandStack().getItem() instanceof gg.echelon.harbor.item.PirateGunItem
                        ? net.minecraft.util.ActionResult.FAIL : net.minecraft.util.ActionResult.PASS);

        receiver(gg.echelon.harbor.network.DungeonDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> ctx.client().setScreen(new DungeonsScreen(payload))));
        // /tour : le serveur pousse l'état de la Tour de combat → écran dédié
        // DÉSACTIVÉ avec `CombatTower.init()` (Harbor.java) : type déclaré là-bas,
        // l'enregistrer sans lui empêche le client de démarrer.
        // receiver(gg.echelon.harbor.network.TowerDataPayload.ID,
        //         (payload, ctx) -> ctx.client().execute(() -> ctx.client().setScreen(new TowerScreen(payload))));
        receiver(gg.echelon.harbor.network.EcheloniumDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> ctx.client().setScreen(new EcheloniumScreen(payload))));
        receiver(gg.echelon.harbor.network.MarketDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    // l'écran DÉJÀ ouvert gagne : un achat/une publication ne doit
                    // jamais faire basculer le joueur d'une vue à l'autre.
                    if (ctx.client().currentScreen instanceof HdvScreen hs) hs.update(payload);
                    else if (ctx.client().currentScreen instanceof MarketScreen ms) ms.update(payload);
                    else if (payload.hdv()) ctx.client().setScreen(new HdvScreen(payload));
                    else ctx.client().setScreen(new MarketScreen(payload));
                }));
        // PHASE 5 : arbre de recherche + bestiaire (ouvre/rafraîchit selon le flag)
        receiver(gg.echelon.harbor.network.ResearchDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen instanceof ResearchScreen rs) rs.update(payload);
                    else if (payload.open()) ctx.client().setScreen(new ResearchScreen(payload));
                }));
        // enclume en émeraude : ouvre ou rafraîchit (l'écran relit l'inventaire local)
        receiver(gg.echelon.harbor.network.EmeraldAnvilDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen instanceof EmeraldAnvilScreen es) es.refresh();
                    else if (payload.open()) ctx.client().setScreen(new EmeraldAnvilScreen());
                }));
        receiver(gg.echelon.harbor.network.BestiaryDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen instanceof BestiaryScreen bs) bs.update(payload);
                    else if (payload.open()) ctx.client().setScreen(new BestiaryScreen(payload));
                }));

        ClientPerf.world("portails", PortalRenderer::render);
        // aperçu de pose SUR L'EAU (bac de culture / filet) : cadre comme sur un bloc
        ClientPerf.world("world-anon", context -> {
            var client = net.minecraft.client.MinecraftClient.getInstance();
            var p = client.player;
            if (p == null) return;
            var held = p.getMainHandStack().getItem();
            boolean onTop = held == gg.echelon.harbor.HarborBlocks.SEA_PLANTER_ITEM
                    || held == gg.echelon.harbor.HarborBlocks.FISHING_NET_ITEM;
            if (!onTop && !(held instanceof net.minecraft.item.BlockItem)) return;
            // PERF : un raycast monde complet À CHAQUE FRAME, dès que le joueur
            // tient n'importe quel BlockItem. Le raycast vanilla du tick a déjà
            // produit le même résultat dans crosshairTarget (c'est la règle déjà
            // suivie par WailaHud : « JAMAIS de raycast maison »).
            if (!(client.crosshairTarget instanceof net.minecraft.util.hit.BlockHitResult bhr)) return;
            var pos = bhr.getBlockPos();
            if (!client.world.getFluidState(pos).isIn(net.minecraft.registry.tag.FluidTags.WATER)) return;
            // bac/filet : au-dessus de la surface ; bloc vanilla : remplace l'eau (ponton)
            var place = onTop ? pos.up() : pos;
            if (onTop && !client.world.getBlockState(place).isAir()) return;
            if (!onTop && !client.world.getFluidState(place.up()).isEmpty()) return;

            var matrices = context.matrixStack();
            var cam = context.camera().getPos();
            matrices.push();
            matrices.translate(place.getX() - cam.x, place.getY() - cam.y, place.getZ() - cam.z);
            var vc = context.consumers().getBuffer(net.minecraft.client.render.RenderLayer.getLightning());
            var mat = matrices.peek().getPositionMatrix();
            float hgt = held == gg.echelon.harbor.HarborBlocks.FISHING_NET_ITEM ? 0.1f
                    : held == gg.echelon.harbor.HarborBlocks.SEA_PLANTER_ITEM ? 0.625f : 1.0f;
            float g = 0.006f;
            float[][] edges = {
                {0,0,0, 1,0,0}, {0,0,1, 1,0,1}, {0,hgt,0, 1,hgt,0}, {0,hgt,1, 1,hgt,1},
                {0,0,0, 0,0,1}, {1,0,0, 1,0,1}, {0,hgt,0, 0,hgt,1}, {1,hgt,0, 1,hgt,1},
                {0,0,0, 0,hgt,0}, {1,0,0, 1,hgt,0}, {0,0,1, 0,hgt,1}, {1,0,1, 1,hgt,1}};
            for (float[] e2 : edges) {
                float ox = e2[3] - e2[0] != 0 ? 0 : g, oy = e2[4] - e2[1] != 0 ? 0 : g, oz = e2[5] - e2[2] != 0 ? 0 : g;
                vc.vertex(mat, e2[0] - ox, e2[1] - oy, e2[2] - oz).color(1f, 1f, 1f, 0.85f);
                vc.vertex(mat, e2[3] - ox, e2[4] - oy, e2[5] - oz).color(1f, 1f, 1f, 0.85f);
                vc.vertex(mat, e2[3] + ox, e2[4] + oy, e2[5] + oz).color(1f, 1f, 1f, 0.85f);
                vc.vertex(mat, e2[0] + ox, e2[1] + oy, e2[2] + oz).color(1f, 1f, 1f, 0.85f);
            }
            // voile fantôme léger sur le dessus (lisibilité de la surface visée)
            vc.vertex(mat, 0, hgt, 0).color(0.4f, 1f, 0.7f, 0.12f);
            vc.vertex(mat, 0, hgt, 1).color(0.4f, 1f, 0.7f, 0.12f);
            vc.vertex(mat, 1, hgt, 1).color(0.4f, 1f, 0.7f, 0.12f);
            vc.vertex(mat, 1, hgt, 0).color(0.4f, 1f, 0.7f, 0.12f);
            matrices.pop();
        });

        ClientPerf.world("hook-rope", gg.echelon.harbor.client.fx.HookRopeFx::render);
        ClientPerf.world("wave-fx", gg.echelon.harbor.client.fx.WaveFx::render);
        ClientPerf.world("voice-bubble", gg.echelon.harbor.client.fx.VoiceBubbleFx::render);
        ClientPerf.world("healthbar", gg.echelon.harbor.client.fx.HealthBarFx::render);

        // ── COMBAT DE MÊLÉE : feel d'impact reçu du serveur ───────────────
        // hitstop + shake (MeleeFeel) + chiffres flottants (MeleeDamageFx)
        receiver(gg.echelon.harbor.network.MeleeHitPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    MeleeFeel.onHit(payload.crit(), payload.heavy(), payload.combo());
                    gg.echelon.harbor.client.fx.MeleeDamageFx.add(
                            payload.victimId(), payload.damage(), payload.crit());
                }));
        ClientPerf.world("melee-dmg", gg.echelon.harbor.client.fx.MeleeDamageFx::render);
        // jauge de combo : petit compteur qui pulse près du réticule (rrect SDF)
        ClientPerf.hud("combo-hud", 
                (ctx, tick) -> gg.echelon.harbor.client.fx.ComboHud.render(ctx));
        // badge ×N au-dessus des mobs stickés (spawner custom)
        ClientPerf.world("stack-hud", gg.echelon.harbor.client.fx.StackHud::render);
        receiver(gg.echelon.harbor.network.StackSizePayload.ID,
                (payload, ctx) -> ctx.client().execute(() ->
                        gg.echelon.harbor.client.fx.StackHud.handle(payload)));
        ClientPerf.world("offshore-hud", gg.echelon.harbor.client.fx.OffshoreHud::render);
        ClientPerf.world("waterspout", gg.echelon.harbor.client.fx.WaterspoutFx::render);
        ClientPerf.world("sky-fx", gg.echelon.harbor.client.fx.SkyFx::render);
        ClientPerf.world("lightning-fx", gg.echelon.harbor.client.fx.LightningFx::render);
        receiver(gg.echelon.harbor.network.LightningPayload.ID,
                (payload, ctx) -> ctx.client().execute(() ->
                        gg.echelon.harbor.client.fx.LightningFx.handle(payload)));
        // crates : anim roulette en world-space (panneau billboard au-dessus du bloc)
        receiver(gg.echelon.harbor.network.CrateOpenPayload.ID,
                (payload, ctx) -> ctx.client().execute(() ->
                        gg.echelon.harbor.client.fx.CrateFx.handle(payload)));
        ClientPerf.world("crate-fx", gg.echelon.harbor.client.fx.CrateFx::render);
        ClientPerf.world("overhead-fx", gg.echelon.harbor.client.fx.OverheadFx::render);
        ClientPerf.world("speaker-fx", gg.echelon.harbor.client.fx.SpeakerFx::render);
        ClientPerf.world("fire-fx", gg.echelon.harbor.client.fx.FireFx::render);
        receiver(gg.echelon.harbor.network.FireZonePayload.ID,
                (payload, ctx) -> ctx.client().execute(() ->
                        gg.echelon.harbor.client.fx.FireFx.add(payload.x(), payload.y(), payload.z(), payload.durationTicks())));
        ClientPerf.translucent("OCEAN", gg.echelon.harbor.client.fx.OceanRenderer::render);
        // armure zircon : l'icône d'inventaire prend la couleur du thème porté
        ZirconDyeClient.init();
        // bâton zircon : le RAYON (hitscan — rien à rendre sans ce paquet)
        gg.echelon.harbor.client.fx.ZirconBeamFx.init();
        // lumières colorées : scan + auras additives
        gg.echelon.harbor.client.fx.ColoredLightFx.init();
        gg.echelon.harbor.client.fx.GreenRedstoneColors.init();   // fil vert : rampe de teinte 0→15
        ClientPerf.translucent("colored-light", gg.echelon.harbor.client.fx.ColoredLightFx::render);
        // lampe de plongée : détection tenu/immergé + faisceau (fog+lightmap via mixins)
        gg.echelon.harbor.client.fx.DivingLampFx.init();
        ClientPerf.translucent("diving-lamp", gg.echelon.harbor.client.fx.DivingLampFx::render);
        receiver(gg.echelon.harbor.network.BossWavePayload.ID,
                (payload, ctx) -> ctx.client().execute(() ->
                        gg.echelon.harbor.client.fx.WaveFx.add(payload.x(), payload.y(), payload.z(), payload.difficulty())));
        receiver(gg.echelon.harbor.network.SeaEventPayload.ID,
                (payload, ctx) -> ctx.client().execute(() ->
                        gg.echelon.harbor.client.fx.OceanRenderer.addEvent(payload.type(),
                                payload.x(), payload.z(), payload.dirX(), payload.dirZ(), payload.durationTicks())));

        // harpon : mesh + poisson embroché qui frétille au bout
        float[][] harpoonMesh = gg.echelon.harbor.client.render.MeshRenderer.load("harpoon");
        net.minecraft.util.Identifier harpoonTex =
                net.minecraft.util.Identifier.of("harbor", "textures/item/harpoon_palette.png");
        net.fabricmc.fabric.api.client.rendering.v1.BuiltinItemRendererRegistry.INSTANCE.register(
                gg.echelon.harbor.HarborBlocks.HARPOON,
                (stack, mode, matrices, consumers, light, overlay) -> {
                    matrices.push();
                    switch (mode) {
                        case FIRST_PERSON_RIGHT_HAND, FIRST_PERSON_LEFT_HAND -> {
                            matrices.translate(mode == net.minecraft.client.render.model.json.ModelTransformationMode.FIRST_PERSON_LEFT_HAND ? 0.28f : 0.72f, 0.38f, 0.32f);
                            matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Y.rotationDegrees(4));
                            matrices.scale(0.8f, 0.8f, 0.8f);
                        }
                        case GUI -> {
                            matrices.translate(0.5f, 0.5f, 0.5f);
                            matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Y.rotationDegrees(90));
                            matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Z.rotationDegrees(-45));
                            matrices.scale(0.34f, 0.34f, 0.34f);
                        }
                        case GROUND -> {
                            matrices.translate(0.5f, 0.25f, 0.5f);
                            matrices.scale(0.4f, 0.4f, 0.4f);
                        }
                        default -> {
                            matrices.translate(0.5f, 0.55f, 0.55f);
                            matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_X.rotationDegrees(60));
                            matrices.scale(0.6f, 0.6f, 0.6f);
                        }
                    }
                    gg.echelon.harbor.client.render.MeshRenderer.renderRaw(
                            matrices, consumers, light, harpoonMesh, harpoonTex, false);

                    // poisson sur la pointe (-Z), il frétille
                    var data = stack.get(net.minecraft.component.DataComponentTypes.CUSTOM_DATA);
                    String fish = data != null ? data.copyNbt().getString("fish") : "";
                    if (!fish.isEmpty()) {
                        double t = System.nanoTime() / 1e9;
                        matrices.translate(0, 0.03f, -1.0f);
                        matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Y.rotationDegrees(90));
                        matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Z.rotationDegrees(
                                (float) Math.sin(t * 7) * 12f));
                        matrices.scale(0.62f, 0.62f, 0.62f);
                        net.minecraft.client.MinecraftClient.getInstance().getItemRenderer().renderItem(
                                new net.minecraft.item.ItemStack(gg.echelon.harbor.item.HarpoonItem.itemFor(fish)),
                                net.minecraft.client.render.model.json.ModelTransformationMode.FIXED,
                                light, overlay, matrices, consumers, null, 0);
                    }
                    matrices.pop();
                });

        // fusil-harpon : même principe, posé comme une arbalète, poisson au bout
        float[][] gunMesh = gg.echelon.harbor.client.render.MeshRenderer.load("harpoon_gun");
        net.minecraft.util.Identifier gunTex =
                net.minecraft.util.Identifier.of("harbor", "textures/item/harpoon_gun_palette.png");
        net.fabricmc.fabric.api.client.rendering.v1.BuiltinItemRendererRegistry.INSTANCE.register(
                gg.echelon.harbor.HarborBlocks.HARPOON_GUN,
                (stack, mode, matrices, consumers, light, overlay) -> {
                    matrices.push();
                    switch (mode) {
                        case FIRST_PERSON_RIGHT_HAND, FIRST_PERSON_LEFT_HAND -> {
                            matrices.translate(mode == net.minecraft.client.render.model.json.ModelTransformationMode.FIRST_PERSON_LEFT_HAND ? 0.28f : 0.70f, 0.40f, 0.42f);
                            matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Y.rotationDegrees(3));
                            matrices.scale(0.85f, 0.85f, 0.85f);
                        }
                        case GUI -> {
                            matrices.translate(0.5f, 0.5f, 0.5f);
                            matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Y.rotationDegrees(90));
                            matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Z.rotationDegrees(-40));
                            matrices.scale(0.38f, 0.38f, 0.38f);
                        }
                        case GROUND -> {
                            matrices.translate(0.5f, 0.25f, 0.5f);
                            matrices.scale(0.42f, 0.42f, 0.42f);
                        }
                        default -> {
                            matrices.translate(0.5f, 0.55f, 0.55f);
                            matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_X.rotationDegrees(65));
                            matrices.scale(0.6f, 0.6f, 0.6f);
                        }
                    }
                    gg.echelon.harbor.client.render.MeshRenderer.renderRaw(
                            matrices, consumers, light, gunMesh, gunTex, false);
                    var gdata = stack.get(net.minecraft.component.DataComponentTypes.CUSTOM_DATA);
                    String gfish = gdata != null ? gdata.copyNbt().getString("fish") : "";
                    if (!gfish.isEmpty()) {
                        double t = System.nanoTime() / 1e9;
                        matrices.translate(0, 0.05f, -0.88f);
                        matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Y.rotationDegrees(90));
                        matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Z.rotationDegrees(
                                (float) Math.sin(t * 7) * 12f));
                        matrices.scale(0.62f, 0.62f, 0.62f);
                        net.minecraft.client.MinecraftClient.getInstance().getItemRenderer().renderItem(
                                new net.minecraft.item.ItemStack(gg.echelon.harbor.item.HarpoonItem.itemFor(gfish)),
                                net.minecraft.client.render.model.json.ModelTransformationMode.FIXED,
                                light, overlay, matrices, consumers, null, 0);
                    }
                    matrices.pop();
                });

        // armes pirates : rendu mesh partagé
        registerHeldMesh(gg.echelon.harbor.HarborBlocks.TROMBLON, "tromblon", "tromblon_palette", 0.8f);
        registerHeldMesh(gg.echelon.harbor.HarborBlocks.PIRATE_PISTOL, "pirate_pistol", "pirate_pistol_palette", 0.75f);
        // nouveaux archétypes : mêmes meshes, échelles différenciées
        // mousquet long : SON propre mesh 3D (sniper), plus il est long, plus l'échelle est grande
        registerHeldMesh(gg.echelon.harbor.HarborBlocks.LONG_MUSKET, "sniper", "sniper", 0.95f);
        registerHeldMesh(gg.echelon.harbor.HarborBlocks.CRANK_SMG, "pirate_pistol", "tromblon_palette", 0.65f);
        registerHeldMesh(gg.echelon.harbor.HarborBlocks.ESPINGOLE, "tromblon", "tromblon_palette", 0.85f);
        registerHeldMesh(gg.echelon.harbor.HarborBlocks.REVOLVER, "pirate_pistol", "pirate_pistol_palette", 0.8f);
        registerHeldMesh(gg.echelon.harbor.HarborBlocks.BURST_CARBINE, "tromblon", "pirate_pistol_palette", 0.75f);
        // fusil à pompe à filet : mesh/palette du tromblon en attendant sa texture
        registerHeldMesh(gg.echelon.harbor.HarborNewItems.NET_SHOTGUN, "tromblon", "tromblon_palette", 0.9f);

        registerHeldMesh(gg.echelon.harbor.HarborBlocks.RUM_BOTTLE, "rum_bottle", "rum_bottle_palette", 0.7f, true);
        // nouveaux modèles 3D (Meshy) — canon tenu en main, grappin, chapeau
        registerHeldMesh(gg.echelon.harbor.HarborBlocks.CANNON_ITEM, "cannon", "cannon_item", 0.9f);
        registerHeldMesh(gg.echelon.harbor.HarborBlocks.RAFT_HOOK, "raft_hook", "raft_hook_palette", 0.7f);
        registerHeldMesh(gg.echelon.harbor.HarborBlocks.RAFT_HOOK_STONE, "harpoon", "harpoon_palette_stone", 0.7f);
        registerHeldMesh(gg.echelon.harbor.HarborBlocks.RAFT_HOOK_IRON, "harpoon", "harpoon_palette_iron", 0.7f);
        registerHeldMesh(gg.echelon.harbor.HarborBlocks.RAFT_HOOK_GOLD, "harpoon", "harpoon_palette_gold", 0.7f);
        registerHeldMesh(gg.echelon.harbor.HarborBlocks.RAFT_HOOK_DIAMOND, "harpoon", "harpoon_palette_diamond", 0.7f);
        registerHeldMesh(gg.echelon.harbor.HarborBlocks.RAFT_HOOK_ECHELONIUM, "harpoon", "harpoon_palette_echelonium", 0.7f);
        gg.echelon.harbor.HarborBlocks.THEME_HOOKS.forEach((tid, item) ->
                registerHeldMesh(item, "harpoon", "harpoon_palette_" + tid, 0.7f));
        registerHeldMesh(gg.echelon.harbor.HarborBlocks.PIRATE_HAT, "pirate_hat", "pirate_hat", 0.8f);
        // gourde d'eau douce : petit objet tenu, mesh propre
        registerHeldMesh(gg.echelon.harbor.HarborBlocks.CANTEEN, "canteen", "canteen", 0.7f);
        // marteau Ex Nihilo haut de gamme : le mesh "doré" branché sur le marteau diamant
        // (palier le plus élevé — pas de variante "gold" côté items, on mappe donc le sommet actuel)
        registerHeldMesh(gg.echelon.harbor.HarborExNihilo.HAMMER_DIAMOND, "hammer_gold", "hammer_gold", 0.8f);
        // projectile bouteille : mesh qui vrille en l'air
        float[][] bottleMesh = gg.echelon.harbor.client.render.MeshRenderer.load("rum_bottle");
        net.minecraft.util.Identifier bottleTex =
                net.minecraft.util.Identifier.of("harbor", "textures/item/rum_bottle_palette.png");
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                gg.echelon.harbor.Harbor.RUM_BOTTLE_ENTITY,
                ctx -> new net.minecraft.client.render.entity.EntityRenderer<gg.echelon.harbor.entity.RumBottleEntity>(ctx) {
                    @Override
                    public void render(gg.echelon.harbor.entity.RumBottleEntity e, float yaw, float tickDelta,
                                       net.minecraft.client.util.math.MatrixStack matrices,
                                       net.minecraft.client.render.VertexConsumerProvider consumers, int light) {
                        super.render(e, yaw, tickDelta, matrices, consumers, light);
                        matrices.push();
                        matrices.translate(0, 0.15f, 0);
                        float a = (e.age + tickDelta) * 24f;
                        matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Y.rotationDegrees(a));
                        matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_X.rotationDegrees(a * 1.4f));
                        matrices.scale(0.9f, 0.9f, 0.9f);
                        gg.echelon.harbor.client.render.MeshRenderer.renderRaw(
                                matrices, consumers, light, bottleMesh, bottleTex, false);
                        matrices.pop();
                    }
                    @Override
                    public net.minecraft.util.Identifier getTexture(gg.echelon.harbor.entity.RumBottleEntity entity) {
                        return bottleTex;
                    }
                });

        // gouvernail : mesh + roue qui tourne
        float[][] helmMesh = gg.echelon.harbor.client.render.MeshRenderer.load("helm");
        net.minecraft.util.Identifier helmTex =
                net.minecraft.util.Identifier.of("harbor", "textures/item/helm_palette.png");
        HELM_MESH = helmMesh;
        HELM_TEX = helmTex;
        net.minecraft.client.render.block.entity.BlockEntityRendererFactories.register(
                gg.echelon.harbor.HarborBlocks.HELM_BE,
                ctx -> new net.minecraft.client.render.block.entity.BlockEntityRenderer<gg.echelon.harbor.block.HelmBlockEntity>() {
                    @Override
                    public void render(gg.echelon.harbor.block.HelmBlockEntity be, float tickDelta,
                                       net.minecraft.client.util.math.MatrixStack matrices,
                                       net.minecraft.client.render.VertexConsumerProvider consumers,
                                       int light, int overlay) {
                        matrices.push();
                        matrices.translate(0.5f, 0f, 0.5f);
                        var facing = be.getCachedState().get(net.minecraft.state.property.Properties.HORIZONTAL_FACING);
                        matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Y.rotationDegrees(-facing.asRotation()));
                        // à l'ancre : la roue oscille doucement (le courant)
                        double t = System.nanoTime() / 1e9;
                        matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Z.rotationDegrees(
                                (float) Math.sin(t * 0.8 + be.getPos().asLong() % 7) * 6f));
                        gg.echelon.harbor.client.render.MeshRenderer.renderRaw(
                                matrices, consumers, light, helmMesh, helmTex, false);
                        matrices.pop();
                    }
                });
        registerHeldMesh(gg.echelon.harbor.HarborBlocks.HELM_ITEM, "helm", "helm_palette", 0.55f);

        // tombe flottante : un baril qui bobe/tangue sur la houle
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                gg.echelon.harbor.Harbor.GRAVE,
                ctx -> new net.minecraft.client.render.entity.EntityRenderer<gg.echelon.harbor.entity.GraveEntity>(ctx) {
                    @Override
                    public void render(gg.echelon.harbor.entity.GraveEntity e, float yaw, float tickDelta,
                                       net.minecraft.client.util.math.MatrixStack matrices,
                                       net.minecraft.client.render.VertexConsumerProvider consumers, int light) {
                        super.render(e, yaw, tickDelta, matrices, consumers, light);
                        matrices.push();
                        double t = System.nanoTime() / 1e9 + e.getId() * 0.7;
                        matrices.translate(0, 0.05 + 0.06 * Math.sin(t * 1.6), 0);
                        matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Y.rotationDegrees(e.getId() * 47 % 360));
                        matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_X.rotationDegrees((float) Math.sin(t * 1.2) * 6f));
                        matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Z.rotationDegrees((float) Math.sin(t * 1.5 + 1) * 6f));
                        var brm = net.minecraft.client.MinecraftClient.getInstance().getBlockRenderManager();
                        matrices.translate(-0.5, 0, -0.5);
                        brm.renderBlockAsEntity(net.minecraft.block.Blocks.BARREL.getDefaultState(),
                                matrices, consumers, 0xF000F0, net.minecraft.client.render.OverlayTexture.DEFAULT_UV);
                        matrices.pop();
                    }
                    @Override
                    public net.minecraft.util.Identifier getTexture(gg.echelon.harbor.entity.GraveEntity entity) {
                        return net.minecraft.util.Identifier.of("minecraft", "textures/block/barrel_side.png");
                    }
                });

        // mimic : le baril à dents (même modèle texturé que le débris + la gueule)
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                gg.echelon.harbor.Harbor.MIMIC,
                gg.echelon.harbor.client.render.MimicRenderer::new);

        // débris flottants : blocs vanilla qui tanguent sur l'eau
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                gg.echelon.harbor.Harbor.DRIFT,
                ctx -> new net.minecraft.client.render.entity.EntityRenderer<gg.echelon.harbor.entity.DriftEntity>(ctx) {
                    @Override
                    public void render(gg.echelon.harbor.entity.DriftEntity e, float yaw, float tickDelta,
                                       net.minecraft.client.util.math.MatrixStack matrices,
                                       net.minecraft.client.render.VertexConsumerProvider consumers, int light) {
                        super.render(e, yaw, tickDelta, matrices, consumers, light);
                        matrices.push();
                        double t = System.nanoTime() / 1e9 + e.getId() * 0.7;
                        matrices.translate(0, 0.05 + 0.06 * Math.sin(t * 1.6), 0);
                        matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Y.rotationDegrees(e.getId() * 47 % 360));
                        matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_X.rotationDegrees((float) Math.sin(t * 1.2) * 5f));
                        matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Z.rotationDegrees((float) Math.sin(t * 1.5 + 1) * 5f));
                        if (gg.echelon.harbor.client.render.DriftVariantRender.handles(e.variant())) {
                            gg.echelon.harbor.client.render.DriftVariantRender.render(
                                    e.variant(), matrices, consumers, light);
                            matrices.pop();
                            return;
                        }
                        var brm = net.minecraft.client.MinecraftClient.getInstance().getBlockRenderManager();
                        matrices.translate(-0.5, 0, -0.5);
                        var state = switch (e.variant()) {
                            case 1 -> net.minecraft.block.Blocks.BARREL.getDefaultState();
                            case 2 -> net.minecraft.block.Blocks.DRIED_KELP_BLOCK.getDefaultState();
                            case 3 -> net.minecraft.block.Blocks.OAK_LOG.getDefaultState()
                                    .with(net.minecraft.state.property.Properties.AXIS,
                                            net.minecraft.util.math.Direction.Axis.X);
                            default -> net.minecraft.block.Blocks.OAK_PLANKS.getDefaultState();
                        };
                        brm.renderBlockAsEntity(state, matrices, consumers, light,
                                net.minecraft.client.render.OverlayTexture.DEFAULT_UV);
                        if (e.variant() == 0) {   // caisse : une demi-caisse posée dessus
                            matrices.translate(0.2, 1.0, 0.2);
                            matrices.scale(0.6f, 0.6f, 0.6f);
                            brm.renderBlockAsEntity(net.minecraft.block.Blocks.OAK_PLANKS.getDefaultState(),
                                    matrices, consumers, light, net.minecraft.client.render.OverlayTexture.DEFAULT_UV);
                        }
                        matrices.pop();
                    }
                    @Override
                    public net.minecraft.util.Identifier getTexture(gg.echelon.harbor.entity.DriftEntity entity) {
                        return net.minecraft.util.Identifier.of("minecraft", "textures/block/oak_planks.png");
                    }
                });


        // bac de culture : la plante vanilla pousse dedans (rendue par stade)
        net.minecraft.client.render.block.entity.BlockEntityRendererFactories.register(
                gg.echelon.harbor.HarborBlocks.SEA_PLANTER_BE,
                ctx -> new net.minecraft.client.render.block.entity.BlockEntityRenderer<gg.echelon.harbor.block.SeaPlanterBlockEntity>() {
                    @Override
                    public void render(gg.echelon.harbor.block.SeaPlanterBlockEntity be, float tickDelta,
                                       net.minecraft.client.util.math.MatrixStack matrices,
                                       net.minecraft.client.render.VertexConsumerProvider consumers,
                                       int light, int overlay) {
                        if (be.crop.isEmpty()) return;
                        int a7 = Math.min(7, be.growth * 7 / 100);
                        int a3 = Math.min(3, be.growth * 3 / 100);
                        var state = switch (be.crop) {
                            case "minecraft:carrot" -> net.minecraft.block.Blocks.CARROTS.getDefaultState()
                                    .with(net.minecraft.state.property.Properties.AGE_7, a7);
                            case "minecraft:potato" -> net.minecraft.block.Blocks.POTATOES.getDefaultState()
                                    .with(net.minecraft.state.property.Properties.AGE_7, a7);
                            case "minecraft:beetroot_seeds" -> net.minecraft.block.Blocks.BEETROOTS.getDefaultState()
                                    .with(net.minecraft.state.property.Properties.AGE_3, a3);
                            case "minecraft:melon_seeds" -> net.minecraft.block.Blocks.MELON_STEM.getDefaultState()
                                    .with(net.minecraft.state.property.Properties.AGE_7, a7);
                            case "minecraft:pumpkin_seeds" -> net.minecraft.block.Blocks.PUMPKIN_STEM.getDefaultState()
                                    .with(net.minecraft.state.property.Properties.AGE_7, a7);
                            case "minecraft:nether_wart" -> net.minecraft.block.Blocks.NETHER_WART.getDefaultState()
                                    .with(net.minecraft.state.property.Properties.AGE_3, a3);
                            default -> net.minecraft.block.Blocks.WHEAT.getDefaultState()
                                    .with(net.minecraft.state.property.Properties.AGE_7, a7);
                        };
                        matrices.push();
                        matrices.translate(0, 0.65, 0);
                        net.minecraft.client.MinecraftClient.getInstance().getBlockRenderManager()
                                .renderBlockAsEntity(state, matrices, consumers, light, overlay);
                        matrices.pop();
                    }
                });
        // filet : les prises flottent dedans
        net.minecraft.client.render.block.entity.BlockEntityRendererFactories.register(
                gg.echelon.harbor.HarborBlocks.FISHING_NET_BE,
                ctx -> new net.minecraft.client.render.block.entity.BlockEntityRenderer<gg.echelon.harbor.block.FishingNetBlockEntity>() {
                    @Override
                    public void render(gg.echelon.harbor.block.FishingNetBlockEntity be, float tickDelta,
                                       net.minecraft.client.util.math.MatrixStack matrices,
                                       net.minecraft.client.render.VertexConsumerProvider consumers,
                                       int light, int overlay) {
                        double t = System.nanoTime() / 1e9 + be.getPos().asLong() % 13;
                        for (int i = 0; i < be.catchCount(); i++) {
                            matrices.push();
                            matrices.translate(0.28 + (i % 2) * 0.44, 0.14 + 0.03 * Math.sin(t * 2 + i),
                                    0.28 + (i / 2) * 0.44);
                            matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_X.rotationDegrees(90));
                            matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Z.rotationDegrees(
                                    i * 63 + (float) Math.sin(t * 3 + i) * 8f));
                            matrices.scale(0.45f, 0.45f, 0.45f);
                            net.minecraft.client.MinecraftClient.getInstance().getItemRenderer().renderItem(
                                    be.getStack(i),
                                    net.minecraft.client.render.model.json.ModelTransformationMode.FIXED,
                                    light, overlay, matrices, consumers, null, 0);
                            matrices.pop();
                        }
                    }
                });

        // ── cosmétiques joueur : chapeau + cape PAR-DESSUS l'armure ──────
        // On greffe un FeatureRenderer sur le renderer de joueur existant
        // (callback Fabric). Il dessine après l'armure → le cosmétique passe
        // au-dessus, ce qui est le comportement voulu.
        net.fabricmc.fabric.api.client.rendering.v1.LivingEntityFeatureRendererRegistrationCallback.EVENT.register(
                (entityType, renderer, helper, ctx) -> {
                    if (renderer instanceof net.minecraft.client.render.entity.PlayerEntityRenderer p) {
                        helper.register(new gg.echelon.harbor.client.render.HatFeature(p));
                        // cape cosmétique = vrai rig de cape vanilla (géométrie + physique)
                        helper.register(new gg.echelon.harbor.client.render.CapeCosmeticFeature(p));
                    }
                });

        // boss : Capitaine Maudit (mesh fantôme animé)
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                gg.echelon.harbor.Harbor.CAPTAIN, gg.echelon.harbor.client.render.CaptainRenderer::new);
        // requin
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                gg.echelon.harbor.Harbor.SHARK, gg.echelon.harbor.client.render.SharkRenderer::new);

        // ── 12 mobs aquatiques (faune Harbor) : mesh générique + ondulation ──
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                gg.echelon.harbor.Harbor.CHEST_TURTLE, ctx -> new gg.echelon.harbor.client.render.SeaFaunaRenderer<>(
                        ctx, "chest_turtle", "chest_turtle", 0.35f, 2.5f, 3f, 0.6f));
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                gg.echelon.harbor.Harbor.JELLYFISH, ctx -> new gg.echelon.harbor.client.render.SeaFaunaRenderer<>(
                        ctx, "jellyfish", "jellyfish", 0.45f, 1.5f, 4f, 0.4f));
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                gg.echelon.harbor.Harbor.SARDINE_SCHOOL, ctx -> new gg.echelon.harbor.client.render.SeaFaunaRenderer<>(
                        ctx, "sardine", "sardine", 0.25f, 6f, 8f, 0.3f));
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                gg.echelon.harbor.Harbor.MANTA_RAY, ctx -> new gg.echelon.harbor.client.render.SeaFaunaRenderer<>(
                        ctx, "manta_ray", "manta_ray", 0.2f, 2f, 4f, 0.9f));
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                gg.echelon.harbor.Harbor.HULL_CRAB, ctx -> new gg.echelon.harbor.client.render.SeaFaunaRenderer<>(
                        ctx, "hull_crab", "hull_crab", 0.25f, 3f, 3f, 0.4f));
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                gg.echelon.harbor.Harbor.PUFFER_GLOBE, ctx -> new gg.echelon.harbor.client.render.SeaFaunaRenderer<>(
                        ctx, "puffer_globe", "puffer_globe", 0.25f, 5f, 5f, 0.35f));
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                gg.echelon.harbor.Harbor.SWORDFISH, ctx -> new gg.echelon.harbor.client.render.SeaFaunaRenderer<>(
                        ctx, "swordfish", "swordfish", 0.25f, 5f, 4f, 0.6f));
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                gg.echelon.harbor.Harbor.MORAY, ctx -> new gg.echelon.harbor.client.render.SeaFaunaRenderer<>(
                        ctx, "moray", "moray", 0.25f, 6f, 6f, 0.4f));
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                gg.echelon.harbor.Harbor.SIRENID, ctx -> new gg.echelon.harbor.client.render.SeaFaunaRenderer<>(
                        ctx, "sirenid", "sirenid", 0.7f, 3f, 4f, 0.7f));
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                gg.echelon.harbor.Harbor.KRAKEN_JUVENILE, ctx -> new gg.echelon.harbor.client.render.SeaFaunaRenderer<>(
                        ctx, "kraken_juvenile", "kraken_juvenile", 0.5f, 1.8f, 6f, 0.7f));
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                gg.echelon.harbor.Harbor.HERBIVORE_SHARK, ctx -> new gg.echelon.harbor.client.render.SeaFaunaRenderer<>(
                        ctx, "herbivore_shark", "herbivore_shark", 0.45f, 4f, 5f, 0.8f));
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                gg.echelon.harbor.Harbor.BULL_SHARK, ctx -> new gg.echelon.harbor.client.render.SeaFaunaRenderer<>(
                        ctx, "bull_shark", "bull_shark", 0.5f, 4f, 5f, 0.95f));

        // poissons des profondeurs : cod vanilla + peau sombre + photophores émissifs
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                gg.echelon.harbor.Harbor.LANTERNFISH,
                ctx -> new gg.echelon.harbor.client.render.DeepFishRenderer(ctx, "lanternfish", 1.0f));
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                gg.echelon.harbor.Harbor.ABYSS_ANGLER,
                ctx -> new gg.echelon.harbor.client.render.DeepFishRenderer(ctx, "abyss_angler", 2.1f));

        // monstres aquatiques : modèles vanilla, peaux Harbor
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                gg.echelon.harbor.Harbor.SEA_CREEPER,
                ctx -> new net.minecraft.client.render.entity.CreeperEntityRenderer(ctx) {
                    {
                        addFeature(new gg.echelon.harbor.client.render.AquaticFinsFeature<>(this,
                                gg.echelon.harbor.client.render.AquaticFinsFeature.Kind.CREEPER,
                                mdl -> mdl.getPart().getChild("body"),
                                mdl -> mdl.getPart().getChild("head")));
                    }
                    private final net.minecraft.util.Identifier TEX =
                            net.minecraft.util.Identifier.of("harbor", "textures/entity/sea_creeper.png");
                    @Override
                    public net.minecraft.util.Identifier getTexture(net.minecraft.entity.mob.CreeperEntity e) {
                        return TEX;
                    }
                });
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                gg.echelon.harbor.Harbor.SEA_ARCHER,
                ctx -> new net.minecraft.client.render.entity.SkeletonEntityRenderer(ctx) {
                    {
                        addFeature(new gg.echelon.harbor.client.render.AquaticFinsFeature<>(this,
                                gg.echelon.harbor.client.render.AquaticFinsFeature.Kind.ARCHER,
                                mdl -> ((net.minecraft.client.render.entity.model.BipedEntityModel<?>) mdl).body,
                                mdl -> ((net.minecraft.client.render.entity.model.BipedEntityModel<?>) mdl).head));
                    }
                    private final net.minecraft.util.Identifier TEX =
                            net.minecraft.util.Identifier.of("harbor", "textures/entity/sea_archer.png");
                    @Override
                    public net.minecraft.util.Identifier getTexture(
                            net.minecraft.entity.mob.AbstractSkeletonEntity e) {
                        return TEX;
                    }
                });
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                gg.echelon.harbor.Harbor.SEA_ENDERMAN,
                ctx -> new net.minecraft.client.render.entity.EndermanEntityRenderer(ctx) {
                    {
                        addFeature(new gg.echelon.harbor.client.render.AquaticFinsFeature<>(this,
                                gg.echelon.harbor.client.render.AquaticFinsFeature.Kind.ENDERMAN,
                                mdl -> ((net.minecraft.client.render.entity.model.BipedEntityModel<?>) mdl).body,
                                mdl -> ((net.minecraft.client.render.entity.model.BipedEntityModel<?>) mdl).head));
                    }
                    private final net.minecraft.util.Identifier TEX =
                            net.minecraft.util.Identifier.of("harbor", "textures/entity/sea_enderman.png");
                    @Override
                    public net.minecraft.util.Identifier getTexture(net.minecraft.entity.mob.EndermanEntity e) {
                        return TEX;
                    }
                });

        // mine marine : boule noire à pointes, œil rouge qui clignote
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                gg.echelon.harbor.Harbor.MINE,
                ctx -> new net.minecraft.client.render.entity.EntityRenderer<gg.echelon.harbor.entity.MineEntity>(ctx) {
                    @Override
                    public net.minecraft.util.Identifier getTexture(gg.echelon.harbor.entity.MineEntity e) {
                        return net.minecraft.util.Identifier.of("minecraft", "textures/block/black_concrete.png");
                    }
                    @Override
                    public void render(gg.echelon.harbor.entity.MineEntity e, float yaw, float tickDelta,
                                       net.minecraft.client.util.math.MatrixStack matrices,
                                       net.minecraft.client.render.VertexConsumerProvider consumers, int light) {
                        super.render(e, yaw, tickDelta, matrices, consumers, light);
                        double t = System.nanoTime() / 1e9 + e.getId() * 0.9;
                        matrices.push();
                        matrices.translate(0, 0.45 + 0.05 * Math.sin(t * 1.4), 0);
                        matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Y
                                .rotationDegrees((float) (t * 9 % 360)));
                        // corps : bloc noir tourné en losange
                        matrices.push();
                        matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_X.rotationDegrees(45));
                        matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Z.rotationDegrees(45));
                        matrices.scale(0.62f, 0.62f, 0.62f);
                        matrices.translate(-0.5, -0.5, -0.5);
                        net.minecraft.client.MinecraftClient.getInstance().getBlockRenderManager()
                                .renderBlockAsEntity(net.minecraft.block.Blocks.BLACK_CONCRETE.getDefaultState(),
                                        matrices, consumers, light, net.minecraft.client.render.OverlayTexture.DEFAULT_UV);
                        matrices.pop();
                        // pointes : petites barres sombres sur 6 axes
                        var vc = consumers.getBuffer(net.minecraft.client.render.RenderLayer.getLightning());
                        var m = matrices.peek().getPositionMatrix();
                        float blink = (float) (0.5 + 0.5 * Math.sin(t * 6));
                        for (int axis = 0; axis < 3; axis++) {
                            for (int sgn = -1; sgn <= 1; sgn += 2) {
                                float px = axis == 0 ? sgn * 0.52f : 0, py = axis == 1 ? sgn * 0.52f : 0,
                                        pz = axis == 2 ? sgn * 0.52f : 0;
                                float s = 0.05f, l = 0.16f;
                                vc.vertex(m, px - s, py - s, pz).color(0.12f, 0.12f, 0.14f, 1f);
                                vc.vertex(m, px + s, py - s, pz).color(0.12f, 0.12f, 0.14f, 1f);
                                vc.vertex(m, px + s * 0.2f + (axis == 0 ? sgn * l : 0),
                                        py + s * 0.2f + (axis == 1 ? sgn * l : 0),
                                        pz + (axis == 2 ? sgn * l : 0)).color(0.2f, 0.05f, 0.05f, 1f);
                                vc.vertex(m, px - s * 0.2f + (axis == 0 ? sgn * l : 0),
                                        py - s * 0.2f + (axis == 1 ? sgn * l : 0),
                                        pz + (axis == 2 ? sgn * l : 0)).color(0.2f, 0.05f, 0.05f, 1f);
                            }
                        }
                        // œil rouge clignotant
                        float g = 0.25f + 0.75f * blink;
                        float es = 0.10f + 0.03f * blink;
                        vc.vertex(m, -es, 0.30f, -0.55f).color(g, 0.02f, 0.02f, 1f);
                        vc.vertex(m, es, 0.30f, -0.55f).color(g, 0.02f, 0.02f, 1f);
                        vc.vertex(m, es, 0.30f + 2 * es, -0.55f).color(g, 0.02f, 0.02f, 1f);
                        vc.vertex(m, -es, 0.30f + 2 * es, -0.55f).color(g, 0.02f, 0.02f, 1f);
                        matrices.pop();
                    }
                });
        // kraken
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                gg.echelon.harbor.Harbor.KRAKEN, gg.echelon.harbor.client.render.KrakenRenderer::new);

        // baril de poudre : mesh sur le bloc + rendu inventaire/main
        net.minecraft.client.render.block.entity.BlockEntityRendererFactories.register(
                gg.echelon.harbor.HarborBlocks.EXPLOSIVE_BARREL_BE,
                ctx -> new gg.echelon.harbor.client.render.BarrelRenderer());
        net.fabricmc.fabric.api.client.rendering.v1.BuiltinItemRendererRegistry.INSTANCE.register(
                gg.echelon.harbor.HarborBlocks.EXPLOSIVE_BARREL_ITEM,
                (stack, mode, matrices, consumers, light, overlay) -> {
                    matrices.push();
                    switch (mode) {
                        case GUI -> {
                            matrices.translate(0.5f, 0.06f, 0.5f);
                            matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_X.rotationDegrees(25));
                            matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Y.rotationDegrees(45));
                            matrices.scale(0.85f, 0.85f, 0.85f);
                        }
                        case GROUND -> {
                            matrices.translate(0.5f, 0.1f, 0.5f);
                            matrices.scale(0.5f, 0.5f, 0.5f);
                        }
                        case FIRST_PERSON_RIGHT_HAND, FIRST_PERSON_LEFT_HAND -> {
                            matrices.translate(0.55f, 0.25f, 0.65f);
                            matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Y.rotationDegrees(30));
                            matrices.scale(0.55f, 0.55f, 0.55f);
                        }
                        default -> {
                            matrices.translate(0.5f, 0.3f, 0.5f);
                            matrices.scale(0.55f, 0.55f, 0.55f);
                        }
                    }
                    gg.echelon.harbor.client.render.MeshRenderer.renderRaw(matrices, consumers, light,
                            gg.echelon.harbor.client.render.BarrelRenderer.MESH,
                            gg.echelon.harbor.client.render.BarrelRenderer.TEX, false);
                    matrices.pop();
                });

        // canon de bord : mesh pirate 3D posé au sol, orientable finement (BER)
        net.minecraft.client.render.block.entity.BlockEntityRendererFactories.register(
                gg.echelon.harbor.HarborBlocks.CANNON_BE,
                ctx -> new gg.echelon.harbor.client.render.CannonRenderer());

        // grue de récupération : mât + bras + câble + crochet dessinés par le BER
        net.minecraft.client.render.block.entity.BlockEntityRendererFactories.register(
                gg.echelon.harbor.HarborCrane.CRANE_BE,
                ctx -> new gg.echelon.harbor.client.render.CraneRenderer());

        // automatisation : pièces mobiles des 3 machines (tête de forage,
        // rouleaux du concasseur, lame de la scie) — bâtis en modèles JSON.
        net.minecraft.client.render.block.entity.BlockEntityRendererFactories.register(
                gg.echelon.harbor.HarborAutomation.DRILL_BE,
                ctx -> new gg.echelon.harbor.client.render.DrillRenderer());
        net.minecraft.client.render.block.entity.BlockEntityRendererFactories.register(
                gg.echelon.harbor.HarborAutomation.CRUSHER_BE,
                ctx -> new gg.echelon.harbor.client.render.CrusherRenderer());
        net.minecraft.client.render.block.entity.BlockEntityRendererFactories.register(
                gg.echelon.harbor.HarborAutomation.SAWMILL_BE,
                ctx -> new gg.echelon.harbor.client.render.SawmillRenderer());

        // coffres-minerais : vrai modèle de coffre MC 3D (base+couvercle+loquet)
        // texturé avec la matière du minerai, couvercle animé à l'ouverture (BER).
        net.minecraft.client.render.block.entity.BlockEntityRendererFactories.register(
                gg.echelon.harbor.HarborChests.CHEST_BE,
                gg.echelon.harbor.client.render.OreChestRenderer::new);

        // crate à clé : coffre au trésor 3D sur le bloc + couvercle animé (BER),
        // et rendu du coffre en main/inventaire.
        net.minecraft.client.render.block.entity.BlockEntityRendererFactories.register(
                gg.echelon.harbor.HarborBlocks.CRATE_BE,
                ctx -> new gg.echelon.harbor.client.render.CrateRenderer());
        net.fabricmc.fabric.api.client.rendering.v1.BuiltinItemRendererRegistry.INSTANCE.register(
                gg.echelon.harbor.HarborBlocks.CRATE_ITEM,
                (stack, mode, matrices, consumers, light, overlay) -> {
                    matrices.push();
                    switch (mode) {
                        case GUI -> {
                            matrices.translate(0.5f, 0.14f, 0.5f);
                            matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_X.rotationDegrees(30));
                            matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Y.rotationDegrees(-135));
                            matrices.scale(0.62f, 0.62f, 0.62f);
                        }
                        case GROUND -> {
                            matrices.translate(0.5f, 0.16f, 0.5f);
                            matrices.scale(0.5f, 0.5f, 0.5f);
                        }
                        case FIRST_PERSON_RIGHT_HAND, FIRST_PERSON_LEFT_HAND -> {
                            matrices.translate(0.5f, 0.3f, 0.5f);
                            matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Y.rotationDegrees(-135));
                            matrices.scale(0.55f, 0.55f, 0.55f);
                        }
                        default -> {
                            matrices.translate(0.5f, 0.34f, 0.5f);
                            matrices.scale(0.55f, 0.55f, 0.55f);
                        }
                    }
                    gg.echelon.harbor.client.render.MeshRenderer.renderRaw(matrices, consumers, light,
                            gg.echelon.harbor.client.render.CrateRenderer.MESH,
                            gg.echelon.harbor.client.render.CrateRenderer.TEX, false);
                    matrices.pop();
                });
    }
}
