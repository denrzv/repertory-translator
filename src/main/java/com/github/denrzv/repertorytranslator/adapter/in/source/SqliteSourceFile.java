package com.github.denrzv.repertorytranslator.adapter.in.source;

import com.github.denrzv.repertorytranslator.application.importing.InputRejected;
import com.github.denrzv.repertorytranslator.domain.source.graph.CanonicalEncoder;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

/**
 * Read-only handling shared by SQLite source adapters: sidecar checks beside the real file, a hashed private
 * copy, and opening only that copy read-only and immutable with {@code query_only}.
 */
public final class SqliteSourceFile {

    private static final List<String> SIDECAR_SUFFIXES = List.of("-wal", "-shm", "-journal");
    private static final String IMMUTABLE_SUFFIX = "?mode=ro&immutable=1";

    private SqliteSourceFile() {
    }

    /** Looks for sidecar files beside the real file, so a symbolic link to a WAL-mode database is also rejected. */
    public static void checkStable(Path input) {
        Path real;
        try {
            real = input.toRealPath();
        } catch (IOException e) {
            throw new InputRejected("the input file cannot be resolved", e);
        }
        for (String suffix : SIDECAR_SUFFIXES) {
            Path sidecar = real.resolveSibling(real.getFileName() + suffix);
            if (Files.exists(sidecar, LinkOption.NOFOLLOW_LINKS)) {
                throw new InputRejected("the source is not a stable snapshot: a " + suffix + " file exists beside it");
            }
        }
    }

    /** Copies the input byte by byte into the managed temporary file and returns the digest of those bytes. */
    public static String copy(Path input, Path copy) {
        MessageDigest digest = CanonicalEncoder.newSha256();
        byte[] buffer = new byte[1 << 16];
        try (InputStream in = Files.newInputStream(input, StandardOpenOption.READ);
                OutputStream out = Files.newOutputStream(copy, StandardOpenOption.WRITE,
                        StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS)) {
            for (int read = in.read(buffer); read >= 0; read = in.read(buffer)) {
                digest.update(buffer, 0, read);
                out.write(buffer, 0, read);
            }
        } catch (IOException e) {
            throw new InputRejected("the input file cannot be copied for reading", e);
        }
        return CanonicalEncoder.hex(digest.digest());
    }

    /** Opens the private copy read-only and immutable and disables writes through SQL. */
    public static Connection openImmutable(Path copy) throws SQLException {
        Connection connection = DriverManager.getConnection(
                "jdbc:sqlite:" + copy.toAbsolutePath().toUri().toString().replaceFirst("^file:///", "file:/")
                        + IMMUTABLE_SUFFIX);
        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA query_only = ON");
            return connection;
        } catch (SQLException e) {
            connection.close();
            throw e;
        }
    }
}
