package gg.echelon.harbor.client;

import gg.echelon.harbor.client.fx.PortalRenderer;
import gg.echelon.harbor.network.PortalSyncPayload;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;

import java.util.ArrayList;
import java.util.List;

public class HarborClient implements ClientModInitializer {

    /** niveau de soif 0-20 sync serveur (HUD gouttes). */
    public static volatile float clientThirst = 20f;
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

    /**
     * structures des rafts-entités visibles (sync par RaftDataPayload).
     *
     * <p>PERF : à plusieurs milliers de blocs on ne peut plus parcourir des
     * {@code List<BlockPos>} et faire un {@code push()/pop()} de MatrixStack
     * par bloc à chaque frame (allocations massives). On précalcule UNE fois
     * par sync :</p>
     * <ul>
     *   <li>{@code vx/vy/vz/vst} : la COQUE — les blocs entièrement entourés
     *       de cubes opaques sont retirés, ils ne sont jamais visibles de
     *       l'extérieur (-60 à -80 % sur une structure massive) ;</li>
     *   <li>{@code idx} : position → indice, pour tuer les {@code indexOf}
     *       O(n) du raycast d'édition.</li>
     * </ul>
     */
    public record ClientRaft(java.util.List<net.minecraft.util.math.BlockPos> rel,
                             java.util.List<net.minecraft.block.BlockState> states,
                             java.util.Map<Long, Integer> deck,
                             java.util.Set<net.minecraft.util.math.BlockPos> cells,
                             java.util.Map<net.minecraft.util.math.BlockPos, Integer> idx,
                             int[] vx, int[] vy, int[] vz,
                             net.minecraft.block.BlockState[] vst,
                             int[] hx, int[] hy, int[] hz,
                             net.minecraft.block.BlockState[] hst,
                             gg.echelon.harbor.client.render.RaftMesh mesh) {}

    /**
     * lightmap baké dans les maillages : ciel plein, lumière de bloc nulle.
     * Un radeau est en pleine mer — et le TEXTURE de lightmap évolue avec
     * l'heure du jour, donc la nuit assombrit correctement sans re-bake.
     */
    private static final int RAFT_LIGHT =
            net.minecraft.client.render.LightmapTextureManager.pack(0, 15);

    /** un voisin opaque et plein cache totalement la face qu'il touche. */
    private static boolean occludes(net.minecraft.block.BlockState s) {
        return s != null && s.isOpaque() && !s.isAir()
                && !(s.getBlock() instanceof gg.echelon.harbor.block.HelmBlock);
    }

    /**
     * construit la vue de rendu cullée + l'index + (re)bake le maillage.
     * Appelé une fois par sync réseau, JAMAIS par frame.
     *
     * @param previous vue précédente du même radeau : son {@link gg.echelon.harbor.client.render.RaftMesh}
     *                 est réutilisé, ce qui permet au bake de ne refaire que les
     *                 sections dont le contenu a changé.
     */
    private static ClientRaft buildClientRaft(java.util.List<net.minecraft.util.math.BlockPos> rel,
                                              java.util.List<net.minecraft.block.BlockState> states,
                                              ClientRaft previous) {
        ClientRaft base = buildClientRaft(rel, states);
        var mesh = previous != null && previous.mesh() != null
                ? previous.mesh() : new gg.echelon.harbor.client.render.RaftMesh();
        var cellMap = new java.util.HashMap<net.minecraft.util.math.BlockPos, net.minecraft.block.BlockState>();
        for (int i = 0; i < Math.min(rel.size(), states.size()); i++) cellMap.put(rel.get(i), states.get(i));
        try {
            mesh.update(cellMap, RAFT_LIGHT);
        } catch (Throwable t) {
            // FALLBACK : si le bake échoue, on garde le rendu immédiat cullé
            gg.echelon.harbor.Harbor.LOGGER.error("raft: bake du maillage échoué, repli sur le rendu immédiat", t);
            try { mesh.close(); } catch (Throwable ignored) {}
            return base;
        }
        return new ClientRaft(base.rel(), base.states(), base.deck(), base.cells(), base.idx(),
                base.vx(), base.vy(), base.vz(), base.vst(),
                base.hx(), base.hy(), base.hz(), base.hst(), mesh);
    }

    /** variante sans maillage (fallback immédiat). */
    private static ClientRaft buildClientRaft(java.util.List<net.minecraft.util.math.BlockPos> rel,
                                              java.util.List<net.minecraft.block.BlockState> states) {
        int n = Math.min(rel.size(), states.size());
        var cells = new java.util.HashMap<net.minecraft.util.math.BlockPos, net.minecraft.block.BlockState>(n * 2);
        var idx = new java.util.HashMap<net.minecraft.util.math.BlockPos, Integer>(n * 2);
        var deck = new java.util.HashMap<Long, Integer>();
        for (int i = 0; i < n; i++) {
            var r = rel.get(i);
            cells.put(r, states.get(i));
            idx.put(r, i);
            deck.merge(colKey(r.getX(), r.getZ()), r.getY(), Math::max);
        }
        int[] vx = new int[n], vy = new int[n], vz = new int[n];
        var vst = new net.minecraft.block.BlockState[n];
        int k = 0;
        var hxL = new java.util.ArrayList<net.minecraft.util.math.BlockPos>();
        var hstL = new java.util.ArrayList<net.minecraft.block.BlockState>();
        var probe = new net.minecraft.util.math.BlockPos.Mutable();
        for (int i = 0; i < n; i++) {
            var r = rel.get(i);
            var st = states.get(i);
            if (st == null || st.isAir()) continue;
            if (st.getBlock() instanceof gg.echelon.harbor.block.HelmBlock) {
                hxL.add(r); hstL.add(st);
                continue;
            }
            boolean hidden = true;
            for (var d : net.minecraft.util.math.Direction.values()) {
                probe.set(r.getX() + d.getOffsetX(), r.getY() + d.getOffsetY(), r.getZ() + d.getOffsetZ());
                if (!occludes(cells.get(probe))) { hidden = false; break; }
            }
            if (hidden) continue;   // enfoui : invisible depuis l'extérieur
            vx[k] = r.getX(); vy[k] = r.getY(); vz[k] = r.getZ(); vst[k] = st;
            k++;
        }
        int[] hx = new int[hxL.size()], hy = new int[hxL.size()], hz = new int[hxL.size()];
        for (int i = 0; i < hxL.size(); i++) {
            hx[i] = hxL.get(i).getX(); hy[i] = hxL.get(i).getY(); hz[i] = hxL.get(i).getZ();
        }
        return new ClientRaft(rel, states, deck, cells.keySet(), idx,
                java.util.Arrays.copyOf(vx, k), java.util.Arrays.copyOf(vy, k),
                java.util.Arrays.copyOf(vz, k), java.util.Arrays.copyOf(vst, k),
                hx, hy, hz, hstL.toArray(new net.minecraft.block.BlockState[0]), null);
    }
    public static final java.util.Map<Integer, ClientRaft> CLIENT_RAFTS = new java.util.HashMap<>();

    private static long colKey(int x, int z) { return ((long) x << 32) | (z & 0xFFFFFFFFL); }

    // ── PONT VIRTUEL : marcher sur le raft pendant qu'il navigue ──────
    private static int walkRaftId = -1;
    private static net.minecraft.util.math.Vec3d walkLocal = null;

    private static net.minecraft.util.math.Vec3d rot(net.minecraft.util.math.Vec3d v, float yawDeg) {
        double r = Math.toRadians(yawDeg);
        double c = Math.cos(r), s2 = Math.sin(r);
        return new net.minecraft.util.math.Vec3d(v.x * c - v.z * s2, v.y, v.x * s2 + v.z * c);
    }

    /** colle le joueur au pont : il hérite translation + rotation du raft, marche et saute dessus. */
    private static void tickDeckWalk(net.minecraft.client.MinecraftClient client) {
        var p = client.player;
        if (p == null || p.hasVehicle() || p.getAbilities().flying || p.isSpectator()) {
            walkRaftId = -1; walkLocal = null;
            return;
        }
        gg.echelon.harbor.entity.RaftEntity raft = null;
        for (var e : client.world.getEntitiesByClass(gg.echelon.harbor.entity.RaftEntity.class,
                p.getBoundingBox().expand(40), en -> true)) {
            raft = e;
            break;
        }
        if (raft == null || !CLIENT_RAFTS.containsKey(raft.getId())) {
            walkRaftId = -1; walkLocal = null;
            return;
        }
        ClientRaft data = CLIENT_RAFTS.get(raft.getId());
        // filet de sécurité : si le payload est arrivé avant l'entité, les
        // cellules de collision n'ont pas été posées — rattrapage ici
        if (raft.collisionCells().isEmpty() && !data.rel().isEmpty()) {
            raft.setClientCells(java.util.List.copyOf(data.rel()));
        }
        float yaw = raft.getYaw();
        net.minecraft.util.math.Vec3d raftPos = raft.getPos();

        // héritage du mouvement du raft (translation + rotation) depuis le tick précédent
        if (walkRaftId == raft.getId() && walkLocal != null) {
            net.minecraft.util.math.Vec3d target = raftPos.add(rot(walkLocal, yaw));
            net.minecraft.util.math.Vec3d prevWorld = p.getPos();
            // le déplacement PROPRE du joueur ce tick est déjà dans sa position ;
            // on ajoute seulement le delta du raft
            net.minecraft.util.math.Vec3d prevTarget = walkPrevTarget != null ? walkPrevTarget : target;
            net.minecraft.util.math.Vec3d delta = target.subtract(prevTarget);
            if (delta.lengthSquared() < 4) {   // garde-fou téléportation
                p.setPosition(prevWorld.x + delta.x, prevWorld.y + delta.y, prevWorld.z + delta.z);
            }
        }

        // sol virtuel : colonne du pont sous les pieds
        net.minecraft.util.math.Vec3d local = rot(p.getPos().subtract(raftPos), -yaw);
        int bx = (int) Math.round(local.x), bz = (int) Math.round(local.z);
        Integer top = data.deck().get(colKey(bx, bz));
        boolean attached = false;
        if (top != null) {
            double deckY = raftPos.y + top + 1;
            double feet = p.getY();
            // fenêtre LARGE : le raft monte/descend la houle (et les chutes
            // d'eau !) plus vite que la gravité du joueur — l'ancienne fenêtre
            // étroite (-1.0/+1.6) le ratait et on passait à travers le pont.
            if (feet > deckY - 3.0 && feet < deckY + 2.0) {
                attached = true;
                // collé au pont : dessus proche OU pont qui remonte à travers
                // nous (snap vers le haut), tant qu'on ne saute pas activement
                if (feet <= deckY + 0.6 && p.getVelocity().y <= 0.15) {
                    p.setPosition(p.getX(), deckY, p.getZ());
                    p.setVelocity(p.getVelocity().x, 0, p.getVelocity().z);
                    p.setOnGround(true);
                    p.fallDistance = 0;
                }
            }
        }

        if (attached) {
            walkRaftId = raft.getId();
            walkLocal = rot(p.getPos().subtract(raftPos), -yaw);
            walkPrevTarget = raftPos.add(rot(walkLocal, yaw));
        } else {
            walkRaftId = -1; walkLocal = null; walkPrevTarget = null;
        }
    }

    private static net.minecraft.util.math.Vec3d walkPrevTarget = null;

    // ── ÉDITION EN MER : raycast des blocs virtuels du raft ──────────
    public record VHit(gg.echelon.harbor.entity.RaftEntity raft,
                       net.minecraft.util.math.BlockPos cell,
                       net.minecraft.util.math.BlockPos prevCell) {}

    public static VHit virtualHit = null;
    private static long lastEditNanos = 0;
    static float[][] HELM_MESH = null;
    static net.minecraft.util.Identifier HELM_TEX = null;
    /** rotation de roue par raft : [dernier yaw, angle de roue]. */
    private static final java.util.Map<Integer, float[]> WHEEL_SPIN = new java.util.HashMap<>();
    /** pente lissée {sx, sz} par raft : inclinaison réelle sur la houle. */
    private static final java.util.Map<Integer, float[]> RAFT_TILT = new java.util.HashMap<>();

    private static VHit raycastVirtual(net.minecraft.client.MinecraftClient client) {
        var p = client.player;
        var cam = client.gameRenderer.getCamera().getPos();
        var look = p.getRotationVec(1f);
        for (var raft : client.world.getEntitiesByClass(gg.echelon.harbor.entity.RaftEntity.class,
                p.getBoundingBox().expand(40), en -> true)) {
            ClientRaft data = CLIENT_RAFTS.get(raft.getId());
            if (data == null) continue;
            float yaw = raft.getYaw();
            var raftPos = raft.getPos();
            var oL = rot(cam.subtract(raftPos), -yaw);
            var dL = rot(look, -yaw);
            net.minecraft.util.math.BlockPos prev = null;
            for (double t = 0.3; t < 5.5; t += 0.045) {
                double px2 = oL.x + dL.x * t, py2 = oL.y + dL.y * t, pz2 = oL.z + dL.z * t;
                var cell = new net.minecraft.util.math.BlockPos(
                        (int) Math.round(px2), (int) Math.floor(py2), (int) Math.round(pz2));
                if (data.cells().contains(cell)) {
                    return new VHit(raft, cell, prev != null ? prev : cell.up());
                }
                prev = cell;
            }
        }
        return null;
    }

    private static void tickRaftEdit(net.minecraft.client.MinecraftClient client) {
        virtualHit = null;
        var p = client.player;
        if (p == null || client.currentScreen != null || CLIENT_RAFTS.isEmpty()) return;
        if (p.getMainHandStack().getItem() instanceof gg.echelon.harbor.item.PirateGunItem) return;
        virtualHit = raycastVirtual(client);
        if (virtualHit == null) return;
        long now = System.nanoTime();
        if (now - lastEditNanos < 250_000_000L) return;

        // gouvernail virtuel : clic droit = prendre la barre
        int cellIdx = -1;
        ClientRaft crd = CLIENT_RAFTS.get(virtualHit.raft().getId());
        if (crd != null) cellIdx = crd.idx().getOrDefault(virtualHit.cell(), -1);   // O(1), plus d'indexOf O(n)
        boolean isHelm = cellIdx >= 0
                && crd.states().get(cellIdx).getBlock() instanceof gg.echelon.harbor.block.HelmBlock;
        if (isHelm && client.options.useKey.isPressed()) {
            ClientPlayNetworking.send(new gg.echelon.harbor.network.RaftEditPayload(
                    virtualHit.raft().getId(), virtualHit.cell(), (byte) 2));
            lastEditNanos = now;
            return;
        }

        // conteneurs & planteurs virtuels : clic droit (sans sneak) = interagir
        // pendant le voyage — le serveur ouvre l'inventaire branché sur le NBT
        // embarqué du raft. Sneak+clic = poser un bloc contre, comme vanilla.
        boolean isInteractive = cellIdx >= 0 && !p.isSneaking()
                && (crd.states().get(cellIdx).getBlock() instanceof net.minecraft.block.ChestBlock
                    || crd.states().get(cellIdx).getBlock() instanceof net.minecraft.block.BarrelBlock
                    || crd.states().get(cellIdx).getBlock() instanceof gg.echelon.harbor.block.HarborChestBlock
                    || crd.states().get(cellIdx).getBlock() instanceof gg.echelon.harbor.block.SeaPlanterBlock);
        if (isInteractive && client.options.useKey.isPressed()) {
            ClientPlayNetworking.send(new gg.echelon.harbor.network.RaftEditPayload(
                    virtualHit.raft().getId(), virtualHit.cell(), (byte) 3));
            p.swingHand(net.minecraft.util.Hand.MAIN_HAND);
            lastEditNanos = now;
            return;
        }

        if (client.options.attackKey.isPressed()) {
            ClientPlayNetworking.send(new gg.echelon.harbor.network.RaftEditPayload(
                    virtualHit.raft().getId(), virtualHit.cell(), (byte) 1));
            p.swingHand(net.minecraft.util.Hand.MAIN_HAND);
            lastEditNanos = now;
        } else if (client.options.useKey.isPressed()
                && p.getMainHandStack().getItem() instanceof net.minecraft.item.BlockItem) {
            ClientPlayNetworking.send(new gg.echelon.harbor.network.RaftEditPayload(
                    virtualHit.raft().getId(), virtualHit.prevCell(), (byte) 0));
            p.swingHand(net.minecraft.util.Hand.MAIN_HAND);
            lastEditNanos = now;
        }
    }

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
        HarborShaders.init();
        RisoOverlay.init();   // grain riso plein écran sur les écrans Harbor (DA timbre)
        forceGuiScale();

        // fiches d'action visuelles : pipeline vanilla (getTooltipData mixin →
        // notre TooltipData → composant de rendu). Le tooltip custom Harbor
        // appelle ActionTooltipComponent.render directement.
        net.fabricmc.fabric.api.client.rendering.v1.TooltipComponentCallback.EVENT.register(data ->
                data instanceof gg.echelon.harbor.client.tooltip.TooltipActions.FicheData fd
                        ? new gg.echelon.harbor.client.tooltip.ActionTooltipComponent(fd.fiche())
                        : null);

        // titre + icône de la fenêtre = identité Harbor (posé au premier tick,
        // dès que la fenêtre GLFW existe ; le titre est ensuite tenu par
        // WindowTitleMixin face aux ré-écritures du jeu).
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK
                .register(client -> WindowBranding.apply(client));

        // Interface de clan : /clan pousse l'état complet. Si l'écran est déjà
        // ouvert on le rafraîchit sur place (le serveur renvoie toutes les 2 s
        // tant qu'il est affiché) ; sinon on l'ouvre.
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.registerGlobalReceiver(
                gg.echelon.harbor.network.ClanUiPayload.ID, (payload, context) ->
                        context.client().execute(() -> {
                            if (context.client().currentScreen instanceof ClanScreen cs) cs.update(payload);
                            else context.client().setScreen(new ClanScreen(payload));
                        }));
        // écran /perms : rafraîchi sur place si déjà ouvert, sinon ouvert.
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.registerGlobalReceiver(
                gg.echelon.harbor.network.PermsUiPayload.ID, (payload, context) ->
                        context.client().execute(() -> {
                            if (context.client().currentScreen instanceof PermsScreen ps) ps.update(payload);
                            else if (payload.open()) context.client().setScreen(new PermsScreen(payload));
                        }));
        // panneau /staff : rafraîchi sur place si déjà ouvert, sinon ouvert.
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.registerGlobalReceiver(
                gg.echelon.harbor.network.StaffUiPayload.ID, (payload, context) ->
                        context.client().execute(() -> {
                            if (context.client().currentScreen instanceof StaffScreen ss) ss.update(payload);
                            else if (payload.open()) context.client().setScreen(new StaffScreen(payload));
                        }));
        // écran /battlepass : rafraîchi sur place si déjà ouvert, sinon ouvert.
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.registerGlobalReceiver(
                gg.echelon.harbor.network.BattlePassUiPayload.ID, (payload, context) ->
                        context.client().execute(() -> {
                            if (context.client().currentScreen instanceof BattlePassScreen bps) bps.update(payload);
                            else if (payload.open()) context.client().setScreen(new BattlePassScreen(payload));
                        }));
        gg.echelon.harbor.client.render.HarborArmorRender.init();   // silhouettes 3D des sets d'armure
        HarborChestsClient.init();   // écran des coffres progressifs
        HarborMachinesClient.init();  // écran générique des machines (grill, tamis, creuset…)
        HarborRanchClient.init();     // BER du vivier (créatures qui nagent, sans entité) — Phase 1 ranch
        gg.echelon.harbor.client.HarborRaidersClient.initClient();   // rendus mouette/glouton
        // Codex du marin (équivalent NEI) : touche H
        var codexKey = net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper.registerKeyBinding(
                new net.minecraft.client.option.KeyBinding("key.harbor.codex",
                        org.lwjgl.glfw.GLFW.GLFW_KEY_H, "key.category.harbor"));
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (codexKey.wasPressed()) {
                if (client.currentScreen == null) client.setScreen(new CodexScreen(false));
            }
        });

        // ── changement de langue : touche dédiée → écran langue vanilla ──
        var langKey = net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper.registerKeyBinding(
                new net.minecraft.client.option.KeyBinding("key.harbor.language",
                        org.lwjgl.glfw.GLFW.GLFW_KEY_L, "key.category.harbor"));
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(client -> {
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
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (roomsKey.wasPressed()) {
                if (client.currentScreen == null) client.setScreen(new VoiceRoomsScreen());
            }
        });
        // ── MÉMOIRE GPU : un maillage baké de radeau occupe de la VRAM.
        // Sans ça, chaque radeau ancré/déchargé fuit ses VertexBuffers —
        // critique sur un Mac 8 Go. Gate sur %20 : pas de scan par tick.
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (client.world == null || CLIENT_RAFTS.isEmpty()) return;
            if ((client.world.getTime() % 20) != 0) return;
            CLIENT_RAFTS.entrySet().removeIf(en -> {
                if (client.world.getEntityById(en.getKey()) instanceof gg.echelon.harbor.entity.RaftEntity) return false;
                if (en.getValue().mesh() != null) en.getValue().mesh().close();
                WHEEL_SPIN.remove(en.getKey());
                return true;
            });
        });
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT.register((h, c) -> {
            for (ClientRaft r : CLIENT_RAFTS.values()) if (r.mesh() != null) r.mesh().close();
            CLIENT_RAFTS.clear();
            WHEEL_SPIN.clear();
        });

        OceanEventHud.init();
        WorldEventHud.init();  // PHASE 4 : bannière + boussole des événements de monde (Fort/Navire/Kraken)
        VoyageHud.init();      // cap/distance vers la zone du contrat suivi (Phase 2)
        ClanEventHud.init();   // scoreboard des événements de clan (haut droite)
        ScoreboardHud.init();  // scoreboard HUD custom de l'état joueur (haut droite, touche N)
        TabListHud.init();     // liste des joueurs Harbor (touche Tab, remplace le vanilla)
        WailaHud.init();       // panneau d'identification de la cible visée (équivalent WAILA)
        TpRequestHud.init();   // panneau SDF des demandes de TP (/tpa) + raccourcis V/B
        ToastHud.init();       // toasts SDF des confirmations (home, heal, gamemode…) + AFK
        gg.echelon.harbor.client.fx.GraveWaypointFx.init();   // faisceau + marqueur écran des tombes
        gg.echelon.harbor.client.fx.BuildCuiFx.init();   // CUI de l'outil de build (boîte de sélection 3D)
        // GUI de l'outil de build : rafraîchie sur place si ouverte, sinon ouverte (drapeau open)
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.registerGlobalReceiver(
                gg.echelon.harbor.network.BuildUiPayload.ID, (payload, context) ->
                        context.client().execute(() -> {
                            if (context.client().currentScreen instanceof BuildToolScreen bs) bs.update(payload);
                            else if (payload.open()) context.client().setScreen(new BuildToolScreen(payload));
                        }));
        UnderSheetFx.init();   // voile « sous l'eau » dans la poche entre eau vanilla et nappe de houle
        gg.echelon.harbor.client.fx.ThanksHud.init();  // remerciement de soutien (achat boutique / vote)
        gg.echelon.harbor.client.HarborSubmarineClient.init();
        gg.echelon.harbor.client.fx.SonarFx.init();   // sonar sous-marin (ondes + radar)
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.WeatherPayload.ID,
                (payload, ctx) -> gg.echelon.harbor.client.WeatherFx.handle(payload));
        net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback.EVENT.register(
                (ctx2, tick) -> gg.echelon.harbor.client.WeatherFx.renderHud(ctx2));
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client2) -> gg.echelon.harbor.client.WeatherFx.reset());
        // NUITS VARIABLES : état décidé serveur (voile/vignette : NightOverlayMixin)
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.NightPayload.ID,
                (payload, ctx) -> gg.echelon.harbor.client.NightFx.handle(payload));
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client2) -> gg.echelon.harbor.client.NightFx.reset());
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.RaftCrewPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen instanceof RaftScreen rs) rs.update(payload);
                    else ctx.client().setScreen(new RaftScreen(payload));
                }));
        // structure du radeau → miniature 3D vivante de l'écran /raft
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.RaftPreviewPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen instanceof RaftScreen rs) rs.updatePreview(payload);
                }));
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.VoiceRoomsPayload.ID,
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
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(client -> {
            Voice.setTalking(client.world != null && pttKey.isPressed());
            if (client.world != null && client.world.getTime() % 40 == 0) Voice.tickCleanup();
        });
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.VoiceDownPayload.ID,
                (payload, ctx) -> Voice.receive(payload));

        // overlay vocal : pilules tête de skin + barres de niveau
        net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback.EVENT.register(
                (ctx, tick) -> VoiceOverlay.render(ctx));

        // ── emotes (roue touche G) + bulles de chat au-dessus des têtes ──
        var emoteKey = net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper.registerKeyBinding(
                new net.minecraft.client.option.KeyBinding("key.harbor.emotes",
                        org.lwjgl.glfw.GLFW.GLFW_KEY_G, "key.category.harbor"));
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (emoteKey.wasPressed()) {
                if (client.currentScreen == null) client.setScreen(new EmoteWheelScreen());
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.EmoteShowPayload.ID,
                (payload, ctx) -> ctx.client().execute(() ->
                        gg.echelon.harbor.client.fx.OverheadFx.emote(payload.player(), payload.id())));
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.ChatBubblePayload.ID,
                (payload, ctx) -> ctx.client().execute(() ->
                        gg.echelon.harbor.client.fx.OverheadFx.chat(payload.player(), payload.message())));

        // ── cosmétiques : état perso (ouvre l'écran) + diffusion des équipés ──
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.CosmeticsDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen instanceof CosmeticsScreen cs) cs.update(payload);
                    else ctx.client().setScreen(new CosmeticsScreen(payload));
                }));
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.CosmeticEquipPayload.ID,
                (payload, ctx) -> ctx.client().execute(() ->
                        gg.echelon.harbor.client.ClientCosmetics.update(payload)));

        // chat coloré : droit de colorer (rang/OP) poussé par le serveur
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.ChatPermPayload.ID,
                (payload, ctx) -> ctx.client().execute(() ->
                        gg.echelon.harbor.client.ChatColors.allowed = payload.colors()));

        // 📍 canal proche : contour lumineux autour de celui qui te parle
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.ChatSpeakerPayload.ID,
                (payload, ctx) -> ctx.client().execute(() ->
                        gg.echelon.harbor.client.fx.SpeakerFx.speak(payload.player())));

        // /rang → menu progression
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.RankDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() ->
                        ctx.client().setScreen(new RanksScreen(payload.ticks()))));

        // ── journal de bord : touche J ou /journal ────────────────────
        var logbookKey = net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper.registerKeyBinding(
                new net.minecraft.client.option.KeyBinding("key.harbor.logbook",
                        org.lwjgl.glfw.GLFW.GLFW_KEY_J, "key.category.harbor"));
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (logbookKey.wasPressed()) {
                if (client.currentScreen == null && client.getNetworkHandler() != null) {
                    ClientPlayNetworking.send(new gg.echelon.harbor.network.LogbookActionPayload(1));
                }
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.LogbookDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen instanceof LogbookScreen ls) ls.update(payload);
                    else ctx.client().setScreen(new LogbookScreen(payload));
                }));

        // boussole hub → écran de raccourcis (grille de destinations)
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.HubOpenPayload.ID,
                (payload, ctx) -> ctx.client().execute(() ->
                        ctx.client().setScreen(new HubScreen(payload.unlocked()))));

        // wiki / guide in-game (/wiki, /guide, /aide, ou carte « Guide » du hub)
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.WikiOpenPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen instanceof WikiScreen ws) ws.open(payload.category());
                    else ctx.client().setScreen(new WikiScreen(payload.category()));
                }));

        // registre des voyages / carte de zone (Phase 2) : ouvre/rafraîchit selon
        // le flag d'écran, et met à jour le cap du HUD sur la 1re région active
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.VoyagesDataPayload.ID,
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
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.HullDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen instanceof HullScreen hs) hs.update(payload);
                    else if (payload.open()) ctx.client().setScreen(new HullScreen(payload));
                }));

        // /comptoir + /reputation → écran comptoir (cargo + factions), Phase 3
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.ComptoirDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen instanceof ComptoirScreen cs) cs.update(payload);
                    else if (payload.open()) ctx.client().setScreen(new ComptoirScreen(payload));
                }));

        // /bourse → écran d'échange CoinZ↔émeraude↔PR (Phase 5)
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.BourseDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen instanceof BourseScreen bs) bs.update(payload);
                    else if (payload.open()) ctx.client().setScreen(new BourseScreen(payload));
                }));

        // /classements → écran des classements agrégés (lecture seule, Phase 5)
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.LeaderboardsDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen instanceof LeaderboardsScreen ls) ls.update(payload);
                    else ctx.client().setScreen(new LeaderboardsScreen(payload));
                }));

        // HUD cargo lourd (Phase 3) : indicateur SDF discret, sync serveur
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.CargoHudPayload.ID,
                (payload, ctx) -> { cargoCount = payload.count(); cargoCap = payload.cap(); });
        net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback.EVENT.register(
                (ctx, tick) -> renderCargoHud(ctx));

        // /vote → écran des sites de vote
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.VoteDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() ->
                        ctx.client().setScreen(new VoteScreen(payload.votes()))));

        // /kits → caisses de ravitaillement
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.KitsDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen instanceof KitsScreen ks) ks.update(payload);
                    else ctx.client().setScreen(new KitsScreen(payload));
                }));

        // /warps → carte marine
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.WarpsDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() ->
                        ctx.client().setScreen(new WarpsScreen(payload))));

        // /homes → journal de bord
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.HomesDataPayload.ID,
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
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (zirconKey.wasPressed()) {
                if (client.player != null) {
                    ClientPlayNetworking.send(gg.echelon.harbor.network.ZirconModePayload.INSTANCE);
                }
            }
        });

        // ── soif : HUD gouttes SDF (rrect) au-dessus de la faim ───────
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.ThirstPayload.ID,
                (payload, ctx) -> {
                    if (payload.thirst() < clientThirst - 0.01f) thirstLossAt = System.currentTimeMillis();
                    clientThirst = payload.thirst();
                });
        net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback.EVENT.register((ctx, tick) -> {
            var mc = net.minecraft.client.MinecraftClient.getInstance();
            if (mc.player == null || mc.options.hudHidden || mc.player.isCreative()
                    || mc.player.isSpectator()) return;
            int sw2 = ctx.getScaledWindowWidth(), sh2 = ctx.getScaledWindowHeight();
            int y = sh2 - 49;
            if (mc.player.getAir() < mc.player.getMaxAir()) y -= 10;   // laisse la place aux bulles

            // la jauge affichée glisse vers la vraie valeur (animation de perte)
            shownThirst += (clientThirst - shownThirst) * 0.12f;
            if (Math.abs(clientThirst - shownThirst) < 0.02f) shownThirst = clientThirst;
            // flash blanc bref sur la goutte qui vient de se vider
            float flash = Math.max(0f, 1f - (System.currentTimeMillis() - thirstLossAt) / 600f);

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
                    int body = lvl >= 1f ? 0xFF3D9BE8 : 0xC03D9BE8;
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
        });

        // faux joueur (bot) : rendu modèle joueur + skin Mojang
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                gg.echelon.harbor.Harbor.BOT,
                gg.echelon.harbor.client.render.BotRenderer::new);

        // boulet de canon : rendu item enflammé
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                gg.echelon.harbor.Harbor.CANNONBALL,
                ctx -> new net.minecraft.client.render.entity.FlyingItemEntityRenderer<>(ctx));

        // noix de coco lancée : rendu item qui tourne
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                gg.echelon.harbor.Harbor.COCONUT_PROJECTILE,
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

        // console offshore
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.OffshoreDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen instanceof OffshoreScreen os) os.update(payload);
                    else ctx.client().setScreen(new OffshoreScreen(payload));
                }));

        // HUD flottant offshore : sync léger vers les joueurs proches
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.OffshoreHudPayload.ID,
                (payload, ctx) -> ctx.client().execute(() ->
                        gg.echelon.harbor.client.fx.OffshoreHud.put(payload.pos(), payload.level(),
                                payload.barrels(), payload.capacity(), payload.ratePerMin(), payload.full())));

        // clan : contour lumineux sur les coéquipiers (à travers les murs)
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.ClanMatesPayload.ID,
                (payload, ctx) -> ctx.client().execute(() ->
                        gg.echelon.harbor.client.fx.OverheadFx.CLAN_MATES =
                                new java.util.HashSet<>(payload.mates())));
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(client -> {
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
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(client -> {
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
        ClientPlayNetworking.registerGlobalReceiver(PortalSyncPayload.ID, (payload, ctx) ->
                ctx.client().execute(() -> {
                    List<ClientPortals.P> list = new ArrayList<>(payload.portals().size());
                    for (PortalSyncPayload.Entry e : payload.portals()) {
                        list.add(new ClientPortals.P(e.pos(), e.yaw(), e.name(), e.difficulty(), e.charge()));
                    }
                    ClientPortals.LIST = list;
                }));
        // pont virtuel : marcher sur le raft en mouvement
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(client -> {
            // Discord Rich Presence (toutes les 5 s)
            if (client.world != null && client.player != null
                    && client.world.getTime() % 100 == 0) {
                var p2 = client.player;
                String details;
                String state;
                boolean sailing = !client.world.getEntitiesByClass(
                        gg.echelon.harbor.entity.RaftEntity.class,
                        p2.getBoundingBox().expand(48), e2 -> true).isEmpty();
                String region = gg.echelon.harbor.game.SeaRegions.name(p2.getX(), p2.getZ());
                if (sailing) {
                    details = "⛵ Dérive au gré du vent";
                    state = region;
                } else if (p2.getY() < -20) {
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
                tickDeckWalk(client);
                tickRaftEdit(client);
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
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(client -> {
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

        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.DungeonDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> ctx.client().setScreen(new DungeonsScreen(payload))));
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.EcheloniumDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> ctx.client().setScreen(new EcheloniumScreen(payload))));
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.MarketDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen instanceof MarketScreen ms) ms.update(payload);
                    else ctx.client().setScreen(new MarketScreen(payload));
                }));
        // PHASE 5 : arbre de recherche + bestiaire (ouvre/rafraîchit selon le flag)
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.ResearchDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen instanceof ResearchScreen rs) rs.update(payload);
                    else if (payload.open()) ctx.client().setScreen(new ResearchScreen(payload));
                }));
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.BestiaryDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    if (ctx.client().currentScreen instanceof BestiaryScreen bs) bs.update(payload);
                    else if (payload.open()) ctx.client().setScreen(new BestiaryScreen(payload));
                }));

        WorldRenderEvents.AFTER_ENTITIES.register(PortalRenderer::render);
        // aperçu de pose SUR L'EAU (bac de culture / filet) : cadre comme sur un bloc
        WorldRenderEvents.AFTER_ENTITIES.register(context -> {
            var client = net.minecraft.client.MinecraftClient.getInstance();
            var p = client.player;
            if (p == null) return;
            var held = p.getMainHandStack().getItem();
            boolean onTop = held == gg.echelon.harbor.HarborBlocks.SEA_PLANTER_ITEM
                    || held == gg.echelon.harbor.HarborBlocks.FISHING_NET_ITEM;
            if (!onTop && !(held instanceof net.minecraft.item.BlockItem)) return;
            var hit = p.raycast(5.0, context.tickCounter().getTickDelta(true), true);
            if (!(hit instanceof net.minecraft.util.hit.BlockHitResult bhr)) return;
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

        WorldRenderEvents.AFTER_ENTITIES.register(gg.echelon.harbor.client.fx.HookRopeFx::render);
        WorldRenderEvents.AFTER_ENTITIES.register(gg.echelon.harbor.client.fx.WaveFx::render);
        WorldRenderEvents.AFTER_ENTITIES.register(gg.echelon.harbor.client.fx.VoiceBubbleFx::render);
        WorldRenderEvents.AFTER_ENTITIES.register(gg.echelon.harbor.client.fx.HealthBarFx::render);

        // ── COMBAT DE MÊLÉE : feel d'impact reçu du serveur ───────────────
        // hitstop + shake (MeleeFeel) + chiffres flottants (MeleeDamageFx)
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.MeleeHitPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    MeleeFeel.onHit(payload.crit(), payload.heavy(), payload.combo());
                    gg.echelon.harbor.client.fx.MeleeDamageFx.add(
                            payload.victimId(), payload.damage(), payload.crit());
                }));
        WorldRenderEvents.AFTER_ENTITIES.register(gg.echelon.harbor.client.fx.MeleeDamageFx::render);
        // jauge de combo : petit compteur qui pulse près du réticule (rrect SDF)
        net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback.EVENT.register(
                (ctx, tick) -> gg.echelon.harbor.client.fx.ComboHud.render(ctx));
        // badge ×N au-dessus des mobs stickés (spawner custom)
        WorldRenderEvents.AFTER_ENTITIES.register(gg.echelon.harbor.client.fx.StackHud::render);
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.StackSizePayload.ID,
                (payload, ctx) -> ctx.client().execute(() ->
                        gg.echelon.harbor.client.fx.StackHud.handle(payload)));
        WorldRenderEvents.AFTER_ENTITIES.register(gg.echelon.harbor.client.fx.OffshoreHud::render);
        WorldRenderEvents.AFTER_ENTITIES.register(gg.echelon.harbor.client.fx.WaterspoutFx::render);
        WorldRenderEvents.AFTER_ENTITIES.register(gg.echelon.harbor.client.fx.SkyFx::render);
        WorldRenderEvents.AFTER_ENTITIES.register(gg.echelon.harbor.client.fx.LightningFx::render);
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.LightningPayload.ID,
                (payload, ctx) -> ctx.client().execute(() ->
                        gg.echelon.harbor.client.fx.LightningFx.handle(payload)));
        // crates : anim roulette en world-space (panneau billboard au-dessus du bloc)
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.CrateOpenPayload.ID,
                (payload, ctx) -> ctx.client().execute(() ->
                        gg.echelon.harbor.client.fx.CrateFx.handle(payload)));
        WorldRenderEvents.AFTER_ENTITIES.register(gg.echelon.harbor.client.fx.CrateFx::render);
        WorldRenderEvents.AFTER_ENTITIES.register(gg.echelon.harbor.client.fx.OverheadFx::render);
        WorldRenderEvents.AFTER_ENTITIES.register(gg.echelon.harbor.client.fx.SpeakerFx::render);
        WorldRenderEvents.AFTER_ENTITIES.register(gg.echelon.harbor.client.fx.FireFx::render);
        WorldRenderEvents.AFTER_ENTITIES.register(context -> {
            VHit hit = virtualHit;
            if (hit == null) return;
            var matrices = context.matrixStack();
            var cam = context.camera().getPos();
            matrices.push();
            matrices.translate(hit.raft().getX() - cam.x, hit.raft().getY() - cam.y, hit.raft().getZ() - cam.z);
            matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Y.rotationDegrees(hit.raft().getYaw()));
            matrices.translate(hit.cell().getX() - 0.5, hit.cell().getY(), hit.cell().getZ() - 0.5);
            var vc = context.consumers().getBuffer(net.minecraft.client.render.RenderLayer.getLightning());
            var mat = matrices.peek().getPositionMatrix();
            float g = 0.004f;
            // 12 arêtes en petits quads blancs
            float[][] edges = {
                {0,0,0, 1,0,0}, {0,0,1, 1,0,1}, {0,1,0, 1,1,0}, {0,1,1, 1,1,1},
                {0,0,0, 0,0,1}, {1,0,0, 1,0,1}, {0,1,0, 0,1,1}, {1,1,0, 1,1,1},
                {0,0,0, 0,1,0}, {1,0,0, 1,1,0}, {0,0,1, 0,1,1}, {1,0,1, 1,1,1}};
            for (float[] e : edges) {
                for (int k = 0; k < 2; k++) {
                    float ox = e[3] - e[0] != 0 ? 0 : g, oy = e[4] - e[1] != 0 ? 0 : g, oz = e[5] - e[2] != 0 ? 0 : g;
                    float s2 = k == 0 ? 1 : -1;
                    vc.vertex(mat, e[0] - ox * s2, e[1] - oy * s2, e[2] - oz * s2).color(1f, 1f, 1f, 0.9f);
                    vc.vertex(mat, e[3] - ox * s2, e[4] - oy * s2, e[5] - oz * s2).color(1f, 1f, 1f, 0.9f);
                    vc.vertex(mat, e[3] + ox * s2, e[4] + oy * s2, e[5] + oz * s2).color(1f, 1f, 1f, 0.9f);
                    vc.vertex(mat, e[0] + ox * s2, e[1] + oy * s2, e[2] + oz * s2).color(1f, 1f, 1f, 0.9f);
                }
            }
            matrices.pop();
        });
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.FireZonePayload.ID,
                (payload, ctx) -> ctx.client().execute(() ->
                        gg.echelon.harbor.client.fx.FireFx.add(payload.x(), payload.y(), payload.z(), payload.durationTicks())));
        WorldRenderEvents.AFTER_TRANSLUCENT.register(gg.echelon.harbor.client.fx.OceanRenderer::render);
        // lumières colorées : scan + auras additives
        gg.echelon.harbor.client.fx.ColoredLightFx.init();
        WorldRenderEvents.AFTER_TRANSLUCENT.register(gg.echelon.harbor.client.fx.ColoredLightFx::render);
        // lampe de plongée : détection tenu/immergé + faisceau (fog+lightmap via mixins)
        gg.echelon.harbor.client.fx.DivingLampFx.init();
        WorldRenderEvents.AFTER_TRANSLUCENT.register(gg.echelon.harbor.client.fx.DivingLampFx::render);
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.BossWavePayload.ID,
                (payload, ctx) -> ctx.client().execute(() ->
                        gg.echelon.harbor.client.fx.WaveFx.add(payload.x(), payload.y(), payload.z(), payload.difficulty())));
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.SeaEventPayload.ID,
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

        registerHeldMesh(gg.echelon.harbor.HarborBlocks.RUM_BOTTLE, "rum_bottle", "rum_bottle_palette", 0.7f, true);
        // nouveaux modèles 3D (Meshy) — canon tenu en main, grappin, chapeau
        registerHeldMesh(gg.echelon.harbor.HarborBlocks.CANNON_ITEM, "cannon", "cannon_item", 0.9f);
        registerHeldMesh(gg.echelon.harbor.HarborBlocks.RAFT_HOOK, "raft_hook", "raft_hook_palette", 0.7f);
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
                        if (e.variant() >= 4) {   // nouvelles variantes : quads low-poly colorés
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

        // raft-entité : réception de la structure + rendu blocs qui glisse sur l'eau
        ClientPlayNetworking.registerGlobalReceiver(gg.echelon.harbor.network.RaftDataPayload.ID,
                (payload, ctx) -> ctx.client().execute(() -> {
                    var states = new java.util.ArrayList<net.minecraft.block.BlockState>(payload.stateIds().size());
                    for (int id : payload.stateIds()) states.add(net.minecraft.block.Block.getStateFromRawId(id));
                    // culling + index + BAKE calculés ICI, une seule fois par
                    // sync réseau — jamais par frame.
                    CLIENT_RAFTS.put(payload.entityId(), buildClientRaft(
                            payload.rel(), states, CLIENT_RAFTS.get(payload.entityId())));
                    // cellules de COLLISION côté client : le moteur de collision
                    // local (RaftCollisions) doit connaître les blocs du raft
                    if (ctx.client().world != null
                            && ctx.client().world.getEntityById(payload.entityId())
                                    instanceof gg.echelon.harbor.entity.RaftEntity re) {
                        re.setClientCells(java.util.List.copyOf(payload.rel()));
                    }
                }));
        net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry.register(
                gg.echelon.harbor.Harbor.RAFT,
                ctx -> new net.minecraft.client.render.entity.EntityRenderer<gg.echelon.harbor.entity.RaftEntity>(ctx) {
                    @Override
                    public void render(gg.echelon.harbor.entity.RaftEntity e, float yaw, float tickDelta,
                                       net.minecraft.client.util.math.MatrixStack matrices,
                                       net.minecraft.client.render.VertexConsumerProvider consumers, int light) {
                        super.render(e, yaw, tickDelta, matrices, consumers, light);
                        ClientRaft data = CLIENT_RAFTS.get(e.getId());
                        if (data == null) return;
                        matrices.push();
                        // TANGAGE RÉEL : le raft s'incline selon la VRAIE pente
                        // de la houle sous lui (même math que la nappe GPU et que
                        // sa hauteur serveur) — il épouse la vague qu'il grimpe.
                        var rw = e.getWorld();
                        double rx = e.getX(), rz = e.getZ(), eps = 3.0;
                        float sx = (gg.echelon.harbor.game.Waves.height(rw, rx + eps, rz)
                                - gg.echelon.harbor.game.Waves.height(rw, rx - eps, rz)) / (float) (2 * eps);
                        float sz = (gg.echelon.harbor.game.Waves.height(rw, rx, rz + eps)
                                - gg.echelon.harbor.game.Waves.height(rw, rx, rz - eps)) / (float) (2 * eps);
                        // lissage : l'inertie d'un gros radeau (pas une bouée)
                        float[] tilt = RAFT_TILT.computeIfAbsent(e.getId(), k -> new float[2]);
                        tilt[0] += (sx - tilt[0]) * 0.10f;
                        tilt[1] += (sz - tilt[1]) * 0.10f;
                        matrices.translate(0, 0.05, 0);
                        matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_X.rotationDegrees(
                                (float) Math.toDegrees(Math.atan(-tilt[1]))));
                        matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Z.rotationDegrees(
                                (float) Math.toDegrees(Math.atan(tilt[0]))));
                        var brm = net.minecraft.client.MinecraftClient.getInstance().getBlockRenderManager();
                        float[] spin = WHEEL_SPIN.computeIfAbsent(e.getId(), k -> new float[]{e.getYaw(), 0});
                        float yd = net.minecraft.util.math.MathHelper.clamp(
                                net.minecraft.util.math.MathHelper.wrapDegrees(e.getYaw() - spin[0]), -10f, 10f);
                        spin[0] = e.getYaw();
                        spin[1] += yd * 5f;                       // la roue tourne avec le virage
                        spin[1] *= 0.995f;                        // et revient lentement au centre
                        var mesh = data.mesh();
                        if (mesh != null && !mesh.isEmpty()) {
                            // ── PASSE 1 : MAILLAGE BAKÉ. Coût par frame CONSTANT,
                            // indépendant du nombre de blocs : quelques draw calls
                            // de VertexBuffers déjà remplis. Le déplacement du
                            // radeau n'est plus qu'une matrice.
                            //
                            // On flush le batch immédiat AVANT : jamais deux
                            // VertexConsumers entrelacés.
                            if (consumers instanceof net.minecraft.client.render.VertexConsumerProvider.Immediate imm) {
                                imm.draw();
                            }
                            mesh.draw(matrices.peek().getPositionMatrix());

                            // ── PASSE 2 : les blocs non bakables (coffres,
                            // panneaux… : BlockRenderType.ENTITYBLOCK_ANIMATED),
                            // rares par nature, en rendu immédiat.
                            int[] dx = mesh.dynX, dy = mesh.dynY, dz = mesh.dynZ;
                            var dst = mesh.dynState;
                            if (dst.length > 0) {
                                matrices.push();
                                matrices.translate(-0.5, 0, -0.5);
                                int qx = 0, qy = 0, qz = 0;
                                for (int i = 0; i < dst.length; i++) {
                                    if (dst[i].getBlock() instanceof gg.echelon.harbor.block.HelmBlock) continue;
                                    matrices.translate(dx[i] - qx, dy[i] - qy, dz[i] - qz);
                                    qx = dx[i]; qy = dy[i]; qz = dz[i];
                                    brm.renderBlockAsEntity(dst[i], matrices, consumers, light,
                                            net.minecraft.client.render.OverlayTexture.DEFAULT_UV);
                                }
                                matrices.pop();
                            }
                        } else {
                            // ── FALLBACK : maillage pas encore prêt ou bake en
                            // échec → l'ancien rendu immédiat, cullé au bloc, en
                            // parcours delta (zéro alloc par frame).
                            int[] vx = data.vx(), vy = data.vy(), vz = data.vz();
                            var vst = data.vst();
                            matrices.push();
                            matrices.translate(-0.5, 0, -0.5);
                            int px = 0, py = 0, pz = 0;
                            for (int i = 0; i < vst.length; i++) {
                                matrices.translate(vx[i] - px, vy[i] - py, vz[i] - pz);
                                px = vx[i]; py = vy[i]; pz = vz[i];
                                brm.renderBlockAsEntity(vst[i], matrices, consumers, light,
                                        net.minecraft.client.render.OverlayTexture.DEFAULT_UV);
                            }
                            matrices.pop();
                        }

                        // ── PASSE 2 : les gouvernails (maillage custom, rotation)
                        if (HELM_MESH != null) {
                            int[] hx = data.hx(), hy = data.hy(), hz = data.hz();
                            var hst = data.hst();
                            for (int i = 0; i < hst.length; i++) {
                                matrices.push();
                                matrices.translate(hx[i], hy[i], hz[i]);
                                var facing = hst[i].get(net.minecraft.state.property.Properties.HORIZONTAL_FACING);
                                matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Y.rotationDegrees(-facing.asRotation()));
                                matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Z.rotationDegrees(spin[1]));
                                gg.echelon.harbor.client.render.MeshRenderer.renderRaw(
                                        matrices, consumers, light, HELM_MESH, HELM_TEX, false);
                                matrices.pop();
                            }
                        }

                        // ── COSMÉTIQUES DE RADEAU (drapeau + teinte), pilotés par
                        // le propriétaire du radeau. Repère : frame de pont incliné.
                        java.util.UUID rown = e.owner;
                        if (rown != null) {
                            float cy = mesh != null ? 1.2f : 1.2f;
                            gg.echelon.harbor.game.Cosmetics.Cosmetic flag =
                                    gg.echelon.harbor.client.ClientCosmetics.equipped(
                                            rown, gg.echelon.harbor.game.Cosmetics.Slot.RAFT_FLAG);
                            gg.echelon.harbor.game.Cosmetics.Cosmetic tint =
                                    gg.echelon.harbor.client.ClientCosmetics.equipped(
                                            rown, gg.echelon.harbor.game.Cosmetics.Slot.RAFT_TINT);
                            var vcz = consumers.getBuffer(net.minecraft.client.render.RenderLayer.getLightning());
                            float ph = (float) (System.nanoTime() / 1e9);
                            if (flag != null) {
                                int col = flag.color();
                                float fr = ((col >> 16) & 0xFF) / 255f, fg = ((col >> 8) & 0xFF) / 255f,
                                        fb = (col & 0xFF) / 255f;
                                var mm = matrices.peek().getPositionMatrix();
                                // mât fin
                                gg.echelon.harbor.client.HarborRaftCosmeticFx.pole(vcz, mm, 0f, cy, 0f, 1.5f);
                                // toile ondulante (drapeau)
                                gg.echelon.harbor.client.HarborRaftCosmeticFx.flag(vcz, mm, 0.03f, cy + 0.9f, 0f,
                                        fr, fg, fb, ph);
                            }
                            if (tint != null) {
                                int col = tint.color();
                                float tr = ((col >> 16) & 0xFF) / 255f, tg = ((col >> 8) & 0xFF) / 255f,
                                        tb = (col & 0xFF) / 255f;
                                gg.echelon.harbor.client.HarborRaftCosmeticFx.tint(
                                        consumers.getBuffer(net.minecraft.client.render.RenderLayer.getLightning()),
                                        matrices.peek().getPositionMatrix(), tr, tg, tb);
                            }
                            // particules de sillage colorées (throttle par frame)
                            gg.echelon.harbor.client.ClientCosmetics.raftParticles(e, rown);
                        }
                        matrices.pop();
                    }
                    @Override
                    public net.minecraft.util.Identifier getTexture(gg.echelon.harbor.entity.RaftEntity entity) {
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
