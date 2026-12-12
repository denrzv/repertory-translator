package com.github.denrzv.repertorytranslator.application.importing;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Takes the fingerprint of an input file: SHA-256, size, file key and modification time. */
public interface InputFingerprinter {

    Fingerprint fingerprint(Path input);

    /** The default implementation over {@code java.nio}. The file is only ever opened for reading. */
    static InputFingerprinter standard() {
        return input -> {
            try {
                BasicFileAttributes before = Files.readAttributes(input, BasicFileAttributes.class);
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                try (InputStream in = Files.newInputStream(input, StandardOpenOption.READ)) {
                    byte[] buffer = new byte[1 << 16];
                    for (int read = in.read(buffer); read >= 0; read = in.read(buffer)) {
                        digest.update(buffer, 0, read);
                    }
                }
                BasicFileAttributes after = Files.readAttributes(input, BasicFileAttributes.class);
                if (before.size() != after.size() || !before.lastModifiedTime().equals(after.lastModifiedTime())) {
                    throw new InputRejected("the source changed during import");
                }
                Object key = before.fileKey();
                return new Fingerprint(HexFormat.of().formatHex(digest.digest()), before.size(),
                        key == null ? null : key.toString(), before.lastModifiedTime().toInstant());
            } catch (IOException e) {
                throw new InputRejected("the input file cannot be read", e);
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException("SHA-256 is not available", e);
            }
        };
    }
}
