package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * S2C : état du FIRESTREAK (série de CONNEXIONS — à ne pas confondre avec la
 * série de VOTES, qui a son propre payload {@link VoteDataPayload}).
 *
 * <p>Alimente à la fois le HUD ({@code FirestreakHud}) et l'écran
 * ({@code FirestreakScreen}). <b>Tout est calculé serveur</b> : le jour dans le
 * cycle, le barème des 9 paliers et le temps restant avant la bascule de 5 h.
 * Le client ne décide de rien, il affiche.</p>
 *
 * <p>{@code open} = false : simple rafraîchissement (envoi à la connexion pour
 * alimenter le HUD), n'ouvre pas l'écran de force.</p>
 */
public record FirestreakDataPayload(int streak, int best, int totalDays,
                                    int cycleDay, boolean claimedToday,
                                    long resetMs, boolean open,
                                    List<Day> days) implements CustomPayload {

    /** un palier du cycle. {@code day} = 1..9. */
    public record Day(int day, int gold, int xp, int keys, int coinz) {}

    public static final Id<FirestreakDataPayload> ID =
            new Id<>(Identifier.of(Harbor.MOD_ID, "firestreak_data"));

    public static final PacketCodec<RegistryByteBuf, FirestreakDataPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeVarInt(p.streak);
                buf.writeVarInt(p.best);
                buf.writeVarInt(p.totalDays);
                buf.writeVarInt(p.cycleDay);
                buf.writeBoolean(p.claimedToday);
                buf.writeVarLong(p.resetMs);
                buf.writeBoolean(p.open);
                buf.writeVarInt(p.days.size());
                for (Day d : p.days) {
                    buf.writeVarInt(d.day());
                    buf.writeVarInt(d.gold());
                    buf.writeVarInt(d.xp());
                    buf.writeVarInt(d.keys());
                    buf.writeVarInt(d.coinz());
                }
            },
            buf -> {
                int streak = buf.readVarInt();
                int best = buf.readVarInt();
                int total = buf.readVarInt();
                int cycle = buf.readVarInt();
                boolean claimed = buf.readBoolean();
                long reset = buf.readVarLong();
                boolean open = buf.readBoolean();
                int n = buf.readVarInt();
                List<Day> list = new ArrayList<>(n);
                for (int i = 0; i < n; i++) {
                    int day = buf.readVarInt();
                    int gold = buf.readVarInt();
                    int xp = buf.readVarInt();
                    int keys = buf.readVarInt();
                    int coinz = buf.readVarInt();
                    list.add(new Day(day, gold, xp, keys, coinz));
                }
                return new FirestreakDataPayload(streak, best, total, cycle, claimed,
                        reset, open, list);
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
