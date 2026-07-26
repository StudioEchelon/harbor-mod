package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * C2S : action de l'écran /perms. TOUT est revérifié côté serveur (permission
 * harbor.perms.manage ou op) — le client n'est jamais cru sur parole.
 * op — 0 refresh · 1 group.create · 2 group.delete · 3 group.setprefix ·
 * 4 group.setweight · 5 group.parent.add · 6 group.parent.remove ·
 * 7 group.node.grant · 8 group.node.unset · 9 group.node.deny ·
 * 10 user.group.set · 11 user.group.add · 12 user.group.remove ·
 * 13 user.settemp (arg2 = "groupe|durée") · 14 user.node.grant · 15 user.node.unset ·
 * 16 open (demande d'ouverture de l'écran).
 */
public record PermsActionPayload(byte op, String arg, String arg2) implements CustomPayload {

    public static final Id<PermsActionPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "perms_action"));

    public static final PacketCodec<RegistryByteBuf, PermsActionPayload> CODEC = PacketCodec.of(
            (p, buf) -> { buf.writeByte(p.op); buf.writeString(p.arg, 64); buf.writeString(p.arg2, 96); },
            buf -> new PermsActionPayload(buf.readByte(), buf.readString(64), buf.readString(96)));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
