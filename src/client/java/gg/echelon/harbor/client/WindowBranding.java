package gg.echelon.harbor.client;

import net.minecraft.client.MinecraftClient;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWImage;
import org.lwjgl.stb.STBImage;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * IDENTITÉ DE LA FENÊTRE — titre "Harbor" (posé aussi par {@code WindowTitleMixin}
 * pour tenir face aux ré-écritures du jeu) + icône du projet dans la barre des
 * tâches / le dock.
 *
 * <p>L'icône passe par GLFW directement ({@code glfwSetWindowIcon}) plutôt que
 * par {@code Window.setIcon(ResourcePack, Icons)} : on décode nos PNG carrés
 * pré-générés (assets/harbor/icons/) en RGBA via STB (déjà embarqué par LWJGL),
 * on remplit un {@link GLFWImage.Buffer} et on laisse GLFW choisir la bonne
 * taille selon l'OS. GLFW copie les pixels, on libère juste après.</p>
 */
public final class WindowBranding {

    /** titre affiché dans la barre de fenêtre. */
    public static final String TITLE = "Harbor — Raft × Sea of Thieves";
    /** tailles carrées disponibles (voir génération PIL dans assets/harbor/icons). */
    private static final int[] SIZES = {16, 32, 48, 256};

    private static boolean applied = false;

    private WindowBranding() {}

    /** appelé une seule fois, dès que la fenêtre existe (premier tick client). */
    public static void apply(MinecraftClient client) {
        if (applied || client == null || client.getWindow() == null) return;
        applied = true;
        long handle = client.getWindow().getHandle();
        try {
            GLFW.glfwSetWindowTitle(handle, TITLE);   // effet immédiat avant le 1er setTitle du jeu
        } catch (Throwable ignored) {}
        applyIcon(handle);
    }

    private static void applyIcon(long handle) {
        List<ByteBuffer> pixelBufs = new ArrayList<>();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            GLFWImage.Buffer icons = GLFWImage.malloc(SIZES.length, stack);
            int count = 0;
            for (int size : SIZES) {
                ByteBuffer png = readResource("/assets/harbor/icons/icon_" + size + ".png");
                if (png == null) continue;
                IntBuffer w = stack.mallocInt(1), h = stack.mallocInt(1), c = stack.mallocInt(1);
                ByteBuffer pixels = STBImage.stbi_load_from_memory(png, w, h, c, 4);
                MemoryUtil.memFree(png);
                if (pixels == null) continue;
                pixelBufs.add(pixels);
                icons.position(count).width(w.get(0)).height(h.get(0)).pixels(pixels);
                count++;
            }
            if (count == 0) return;
            icons.position(0).limit(count);
            GLFW.glfwSetWindowIcon(handle, icons);   // GLFW copie les données
        } catch (Throwable t) {
            gg.echelon.harbor.Harbor.LOGGER.warn("[Harbor] icône de fenêtre non appliquée : {}", t.toString());
        } finally {
            for (ByteBuffer b : pixelBufs) STBImage.stbi_image_free(b);
        }
    }

    /** lit un PNG du classpath dans un ByteBuffer natif (requis par STB). */
    private static ByteBuffer readResource(String path) {
        try (InputStream in = WindowBranding.class.getResourceAsStream(path)) {
            if (in == null) return null;
            byte[] bytes = in.readAllBytes();
            ByteBuffer buf = MemoryUtil.memAlloc(bytes.length);
            buf.put(bytes).flip();
            return buf;
        } catch (Exception e) {
            return null;
        }
    }
}
