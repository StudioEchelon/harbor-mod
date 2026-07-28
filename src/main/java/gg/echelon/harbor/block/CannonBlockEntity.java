package gg.echelon.harbor.block;

import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.game.Cannons;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.network.listener.ClientPlayPacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.s2c.play.BlockEntityUpdateS2CPacket;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;

/**
 * État du canon posé.
 *
 * <p><b>Visée LIBRE</b> : orientation (yaw 0-360 float) + élévation (pitch
 * float, {@link #PITCH_MIN}..{@link #PITCH_MAX}), écrites en continu par le
 * serveur pendant qu'un joueur tient le POSTE DE TIR (cf. {@link Cannons}).
 * Persistées en NBT et synchronisées au client pour le {@code CannonRenderer}
 * — le canon se rend « comme une entité », pas par crans de 90°.
 *
 * <p><b>Soute</b> : un compteur par type de munition ({@link Cannons#AMMO_COUNT}),
 * le type sélectionné, et le stock de poudre. {@link #readyAt} est un INSTANT du
 * monde (pas un compte à rebours tické) : le rechargement survit donc au
 * déchargement de chunk sans qu'aucun ticker ne tourne pour rien.
 */
public class CannonBlockEntity extends BlockEntity {

    private float yaw = 0f;      // 0-360°, orientation du tube autour de l'axe vertical
    private float pitch = 22f;   // élévation : 0 = tir tendu, ~60 = mortier

    public static final float PITCH_MIN = -8f;
    public static final float PITCH_MAX = 60f;

    private final int[] ammo = new int[Cannons.AMMO_COUNT];
    private int selected = 0;
    private int powder = 0;
    /** temps monde à partir duquel le canon peut retirer. */
    private long readyAt = 0L;

    public CannonBlockEntity(BlockPos pos, BlockState state) {
        super(HarborBlocks.CANNON_BE, pos, state);
    }

    public float getYaw()   { return yaw; }
    public float getPitch() { return pitch; }

    /** Fixe le cap absolu (pose, ou visée libre depuis le poste de tir). */
    public void setYaw(float deg) {
        yaw = MathHelper.wrapDegrees(deg);
        if (yaw < 0) yaw += 360f;
        sync();
    }

    /** Fixe l'élévation absolue, bornée (visée libre). */
    public void setPitch(float deg) {
        pitch = MathHelper.clamp(deg, PITCH_MIN, PITCH_MAX);
        sync();
    }

    /** Visée libre : cap + élévation en un seul sync (1 paquet, pas 2). */
    public void aim(float yawDeg, float pitchDeg) {
        float y = MathHelper.wrapDegrees(yawDeg);
        if (y < 0) y += 360f;
        yaw = y;
        pitch = MathHelper.clamp(pitchDeg, PITCH_MIN, PITCH_MAX);
        sync();
    }

    /** Tourne le canon d'un petit pas fin (peut être négatif). */
    public void rotateBy(float deltaDeg) { setYaw(yaw + deltaDeg); }

    /** Ajuste l'élévation, bornée [PITCH_MIN, PITCH_MAX]. */
    public void tiltBy(float deltaDeg) { setPitch(pitch + deltaDeg); }

    // ── soute ──────────────────────────────────────────────────────────
    public int[] ammo() { return ammo; }
    public int ammo(int type) { return type < 0 || type >= ammo.length ? 0 : ammo[type]; }
    public int selected() { return MathHelper.clamp(selected, 0, Cannons.AMMO_COUNT - 1); }
    public int powder() { return powder; }

    public void setSelected(int t) { selected = MathHelper.clamp(t, 0, Cannons.AMMO_COUNT - 1); sync(); }

    /** ajoute {@code n} munitions ; renvoie la quantité RÉELLEMENT rangée. */
    public int addAmmo(int type, int n) {
        if (type < 0 || type >= ammo.length) return 0;
        int room = Math.max(0, Cannons.MAX_PER_TYPE - ammo[type]);
        int put = Math.min(room, n);
        ammo[type] += put;
        if (put > 0) sync();
        return put;
    }

    /** retire {@code n} munitions ; renvoie la quantité RÉELLEMENT sortie. */
    public int takeAmmo(int type, int n) {
        if (type < 0 || type >= ammo.length) return 0;
        int got = Math.min(ammo[type], n);
        ammo[type] -= got;
        if (got > 0) sync();
        return got;
    }

    public int addPowder(int n) {
        int put = Math.min(Math.max(0, Cannons.MAX_POWDER - powder), n);
        powder += put;
        if (put > 0) sync();
        return put;
    }

    public int takePowder(int n) {
        int got = Math.min(powder, n);
        powder -= got;
        if (got > 0) sync();
        return got;
    }

    /** ticks restants avant de pouvoir retirer (0 = prêt). */
    public int reloadLeft() {
        if (world == null) return 0;
        return (int) Math.max(0L, readyAt - world.getTime());
    }

    public void startReload(int ticks) {
        if (world != null) { readyAt = world.getTime() + ticks; sync(); }
    }

    private void sync() {
        markDirty();
        if (world != null && !world.isClient) {
            world.updateListeners(pos, getCachedState(), getCachedState(), 3);
        }
    }

    // ── persistance ────────────────────────────────────────────────────
    @Override
    protected void writeNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup lookup) {
        super.writeNbt(nbt, lookup);
        nbt.putFloat("yaw", yaw);
        nbt.putFloat("pitch", pitch);
        nbt.putIntArray("ammo", ammo.clone());
        nbt.putInt("sel", selected);
        nbt.putInt("powder", powder);
        nbt.putLong("readyAt", readyAt);
    }

    @Override
    protected void readNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup lookup) {
        super.readNbt(nbt, lookup);
        yaw = nbt.getFloat("yaw");
        pitch = nbt.contains("pitch") ? nbt.getFloat("pitch") : 22f;
        int[] a = nbt.getIntArray("ammo");
        for (int i = 0; i < ammo.length; i++) ammo[i] = i < a.length ? a[i] : 0;
        selected = nbt.getInt("sel");
        powder = nbt.getInt("powder");
        readyAt = nbt.getLong("readyAt");
    }

    // ── synchro client (rendu) ───────────────────────────────────────────
    @Override
    public Packet<ClientPlayPacketListener> toUpdatePacket() {
        return BlockEntityUpdateS2CPacket.create(this);
    }

    @Override
    public NbtCompound toInitialChunkDataNbt(RegistryWrapper.WrapperLookup lookup) {
        return createNbt(lookup);
    }
}
