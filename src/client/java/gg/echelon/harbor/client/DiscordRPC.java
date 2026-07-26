package gg.echelon.harbor.client;

import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Discord Rich Presence en IPC pur (pas de lib externe).
 * macOS/Linux : socket unix $TMPDIR/discord-ipc-N. Échoue en silence si
 * Discord n'est pas lancé, retente toutes les 30 s.
 *
 * ⚠ CLIENT_ID : crée une application "Harbor" sur discord.com/developers,
 * colle son Application ID ici, et upload une image "logo" dans Rich Presence → Art Assets.
 */
public final class DiscordRPC {

    private static final String CLIENT_ID = "1430907294547447889";   // ← remplace par ton App ID

    private static SocketChannel channel;
    private static long lastAttempt = 0;
    private static long startEpoch = System.currentTimeMillis() / 1000;
    private static String lastPayload = "";

    private DiscordRPC() {}

    private static boolean connect() {
        if (channel != null && channel.isOpen()) return true;
        long now = System.currentTimeMillis();
        if (now - lastAttempt < 30_000) return false;
        lastAttempt = now;
        String tmp = System.getenv("TMPDIR");
        if (tmp == null) tmp = "/tmp/";
        for (int i = 0; i < 10; i++) {
            Path p = Path.of(tmp, "discord-ipc-" + i);
            if (!Files.exists(p)) continue;
            try {
                SocketChannel ch = SocketChannel.open(StandardProtocolFamily.UNIX);
                ch.connect(UnixDomainSocketAddress.of(p));
                channel = ch;
                frame(0, "{\"v\":1,\"client_id\":\"" + CLIENT_ID + "\"}");
                readFrame();   // attend le READY avant d'envoyer une activité
                System.out.println("[Harbor RPC] connecté à " + p);
                return true;
            } catch (Exception ignored) {}
        }
        return false;
    }

    private static void readFrame() {
        try {
            ByteBuffer head = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
            while (head.hasRemaining()) if (channel.read(head) < 0) return;
            head.flip(); head.getInt();
            int len = head.getInt();
            ByteBuffer body = ByteBuffer.allocate(len);
            while (body.hasRemaining()) if (channel.read(body) < 0) return;
        } catch (Exception ignored) {}
    }

    private static void frame(int op, String json) {
        try {
            byte[] data = json.getBytes(StandardCharsets.UTF_8);
            ByteBuffer buf = ByteBuffer.allocate(8 + data.length).order(ByteOrder.LITTLE_ENDIAN);
            buf.putInt(op).putInt(data.length).put(data).flip();
            channel.write(buf);
        } catch (Exception e) {
            try { channel.close(); } catch (Exception ignored) {}
            channel = null;
        }
    }

    // désactivable depuis le launcher Echelon (config/echelon-launcher.json)
    private static Boolean enabledCache;

    private static boolean enabled() {
        if (enabledCache == null) {
            enabledCache = true;
            try {
                var p = net.fabricmc.loader.api.FabricLoader.getInstance()
                        .getGameDir().resolve("config/echelon-launcher.json");
                if (java.nio.file.Files.exists(p)) {
                    String s = java.nio.file.Files.readString(p).replace(" ", "");
                    if (s.contains("\"rich_presence\":false")) enabledCache = false;
                }
            } catch (Exception ignored) {
            }
        }
        return enabledCache;
    }

    /** Met à jour la présence (no-op si identique, désactivé ou Discord absent). */
    public static void update(String details, String state) {
        if (!enabled()) return;
        String payload = details + "|" + state;
        if (payload.equals(lastPayload)) return;
        if (!connect()) return;
        lastPayload = payload;
        System.out.println("[Harbor RPC] " + details + " / " + state);
        String json = "{\"cmd\":\"SET_ACTIVITY\",\"nonce\":\"" + System.nanoTime() + "\",\"args\":{"
                + "\"pid\":" + ProcessHandle.current().pid() + ",\"activity\":{"
                + "\"details\":\"" + esc(details) + "\","
                + "\"state\":\"" + esc(state) + "\","
                + "\"timestamps\":{\"start\":" + startEpoch + "},"
                + "\"assets\":{\"large_image\":\"logo\",\"large_text\":\"Don Shot\"}"
                + "}}}";
        frame(1, json);
        readFrame();   // vide la réponse pour ne pas saturer le buffer
    }

    private static String esc(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
