package gg.echelon.harbor.game;

import gg.echelon.harbor.network.ToastPayload;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.network.ServerPlayerEntity;

/**
 * Petit relais des TOASTS SDF « moddés » (confirmations d'action près de la
 * hotbar). Le serveur décide et pousse, le client affiche
 * ({@link gg.echelon.harbor.network.ToastPayload}). Accents DA Harbor :
 * vert {@link #GREEN}, teal {@link #TEAL}, or {@link #GOLD}, rouge {@link #RED}.
 */
public final class Notices {

    public static final int GREEN = 0x5AE68C, TEAL = 0x54C8E6, GOLD = 0xFFD060,
            RED = 0xE0645A, LILAC = 0xC88AFF;

    private Notices() {}

    public static void init() {
        PayloadTypeRegistry.playS2C().register(ToastPayload.ID, ToastPayload.CODEC);
    }

    public static void toast(ServerPlayerEntity pl, String icon, String key, int accent) {
        ServerPlayNetworking.send(pl, new ToastPayload(icon, key, accent));
    }

    public static void toast(ServerPlayerEntity pl, String icon, String key, String arg, int accent) {
        ServerPlayNetworking.send(pl, new ToastPayload(icon, key, arg, accent));
    }
}
