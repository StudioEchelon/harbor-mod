package gg.echelon.harbor.util;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Écriture atomique des fichiers de persistance.
 *
 * <p>Toutes les sauvegardes du mod passent par ici : on écrit d'abord dans un
 * fichier temporaire voisin, on le vide sur le disque, puis on le déplace sur la
 * cible via {@link StandardCopyOption#ATOMIC_MOVE}. Un crash ou une coupure ne
 * peut donc plus laisser qu'un fichier cible <em>intact</em> (ancien ou nouveau)
 * — jamais un fichier tronqué qui rechargerait une map vide.
 *
 * <p>Repli : certains systèmes de fichiers (partages réseau, quelques cas
 * Windows) refusent le déplacement atomique. On retombe alors sur
 * {@link StandardCopyOption#REPLACE_EXISTING}, qui reste bien plus sûr qu'un
 * {@code writeString} direct sur la cible.
 *
 * <p>Ne convient PAS aux écritures en ajout (journaux) : le motif
 * temporaire-puis-renommage remplace le fichier entier.
 */
public final class SafeIO {

    private SafeIO() {}

    /** ce qu'on sait faire d'un flux de sortie (NBT compressé, gzip…). */
    @FunctionalInterface
    public interface StreamWriter {
        void write(OutputStream out) throws IOException;
    }

    /** écrit du texte UTF-8 de façon atomique. */
    public static void writeString(Path target, String content) throws IOException {
        writeString(target, content, StandardCharsets.UTF_8);
    }

    /** écrit du texte de façon atomique dans l'encodage donné. */
    public static void writeString(Path target, String content, Charset charset) throws IOException {
        write(target, out -> out.write(content.getBytes(charset)));
    }

    /**
     * écrit un flux binaire de façon atomique (NBT compressé, gzip…).
     * Le flux fourni au {@link StreamWriter} vise le fichier temporaire.
     */
    public static void write(Path target, StreamWriter writer) throws IOException {
        Path dir = target.getParent();
        if (dir != null) Files.createDirectories(dir);

        Path tmp = (dir == null ? Path.of(target.getFileName() + ".tmp")
                : dir.resolve(target.getFileName() + ".tmp"));
        try {
            try (OutputStream out = Files.newOutputStream(tmp)) {
                writer.write(out);
                out.flush();
            }
            move(tmp, target);
        } catch (IOException e) {
            try { Files.deleteIfExists(tmp); } catch (IOException ignored) { }
            throw e;
        }
    }

    private static void move(Path tmp, Path target) throws IOException {
        try {
            Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException | UnsupportedOperationException e) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
