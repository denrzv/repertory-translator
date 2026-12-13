package com.github.denrzv.repertorytranslator.adapter.out.bundle;

import com.github.denrzv.repertorytranslator.application.importing.InputRejected;
import com.github.denrzv.repertorytranslator.application.interchange.BundleRecord;
import com.github.denrzv.repertorytranslator.application.interchange.MemoryBundles;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The JSONL memory bundle (design D7): a header, records in evidence ID order and a trailer with the record count
 * and the SHA-256 of every preceding byte. Lines end with {@code \n}. The output is written to a temporary file
 * beside it and published with a hard link, which fails when the destination exists; a rename is never used
 * because it may replace an existing file.
 */
public final class JsonlMemoryBundles implements MemoryBundles {

    private static final byte NEWLINE = '\n';
    private static final String OUTPUT_EXISTS = "the output exists: ";
    private static final Set<String> TRAILER = Set.of(BundleFields.RECORDS, BundleFields.SHA256);

    private final ObjectMapper mapper = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();
    private final SecureRandom random = new SecureRandom();

    @Override
    public String write(Path output, long count, RecordSource records, Runnable beforePublish) {
        Path temporary = output.resolveSibling("." + output.getFileName() + "."
                + Long.toUnsignedString(random.nextLong(), 36) + ".tmp");
        try {
            String sha256 = writeFile(temporary, count, records);
            beforePublish.run();
            try {
                Files.createLink(output, temporary);
            } catch (FileAlreadyExistsException e) {
                throw new InputRejected(OUTPUT_EXISTS + output, e);
            } catch (UnsupportedOperationException | IOException e) {
                throw new InputRejected("the output cannot be published with a hard link: " + output, e);
            }
            return sha256;
        } finally {
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException ignored) {
                // A leftover hidden temporary file is reported by nothing; the export result stands.
            }
        }
    }

    private String writeFile(Path temporary, long count, RecordSource records) {
        MessageDigest digest = sha256();
        long[] written = {0};
        try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.CREATE_NEW,
                StandardOpenOption.WRITE)) {
            OutputStream out = new BufferedOutputStream(Channels.newOutputStream(channel), 1 << 16);
            line(out, digest, header(count));
            records.forEach(rec -> {
                written[0]++;
                line(out, digest, RecordCodec.encode(mapper, rec));
            });
            if (written[0] != count) {
                throw new IllegalStateException("the record count changed while writing the bundle");
            }
            ObjectNode trailer = mapper.createObjectNode();
            trailer.put(BundleFields.RECORDS, count);
            trailer.put(BundleFields.SHA256, HexFormat.of().formatHex(digest.digest()));
            line(out, sha256(), trailer);
            out.flush();
            channel.force(true);
        } catch (FileAlreadyExistsException e) {
            throw new InputRejected(OUTPUT_EXISTS + temporary, e);
        } catch (IOException | UncheckedIOException e) {
            throw new InputRejected("the bundle cannot be written", e);
        }
        return fileSha256(temporary);
    }

    private ObjectNode header(long count) {
        ObjectNode header = mapper.createObjectNode();
        header.put(BundleFields.FORMAT, FORMAT);
        header.put(BundleFields.FORMAT_VERSION, FORMAT_VERSION);
        BundleVersions.HEADER.forEach(header::put);
        header.put(BundleFields.RECORDS, count);
        return header;
    }

    private void line(OutputStream out, MessageDigest digest, ObjectNode node) {
        byte[] bytes = mapper.writeValueAsBytes(node);
        try {
            out.write(bytes);
            out.write(NEWLINE);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        digest.update(bytes);
        digest.update(NEWLINE);
    }

    @Override
    public long read(Path bundle, Consumer<BundleRecord> consumer) {
        long records = verifyFraming(bundle);
        String[] previousId = {null};
        long[] count = {0};
        forEachLine(bundle, (text, number, last) -> {
            if (last) {
                return;
            }
            JsonNode node = parse(text, number);
            if (number == 1) {
                checkHeader(node, records);
                return;
            }
            BundleRecord rec = RecordCodec.decode(node, number);
            String id = rec.evidence().evidenceId();
            if (previousId[0] != null && previousId[0].compareTo(id) >= 0) {
                throw new InputRejected("bundle line " + number + (previousId[0].equals(id)
                        ? " repeats the evidence ID " + id : " is not in evidence ID order"));
            }
            previousId[0] = id;
            count[0]++;
            consumer.accept(rec);
        });
        return count[0];
    }

    /** Checks the BOM, line endings, UTF-8, the trailer, its record count and the digest; returns the count. */
    private long verifyFraming(Path bundle) {
        MessageDigest digest = sha256();
        String[] trailer = {null};
        long[] lines = {0};
        forEachLine(bundle, (text, number, last) -> {
            lines[0] = number;
            if (last) {
                trailer[0] = text;
            } else {
                byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
                digest.update(bytes);
                digest.update(NEWLINE);
            }
        });
        if (lines[0] < 2) {
            throw new InputRejected("the bundle lacks a header or a trailer");
        }
        StrictObject node = new StrictObject(parse(trailer[0], lines[0]), lines[0], TRAILER);
        if (!node.string(BundleFields.SHA256).equals(HexFormat.of().formatHex(digest.digest()))) {
            throw new InputRejected("the bundle digest does not match");
        }
        long records = node.integer(BundleFields.RECORDS);
        if (records != lines[0] - 2) {
            throw new InputRejected("the bundle record count does not match");
        }
        return records;
    }

    private static void checkHeader(JsonNode json, long records) {
        Set<String> fields = new java.util.HashSet<>(BundleVersions.HEADER.keySet());
        fields.add(BundleFields.FORMAT);
        fields.add(BundleFields.FORMAT_VERSION);
        fields.add(BundleFields.RECORDS);
        checkFormat(json);
        StrictObject header = new StrictObject(json, 1, fields);
        header.string(BundleFields.FORMAT);
        if (header.integer(BundleFields.FORMAT_VERSION) != FORMAT_VERSION) {
            throw header.invalid("has an unsupported format version");
        }
        for (Map.Entry<String, String> version : BundleVersions.HEADER.entrySet()) {
            if (!header.string(version.getKey()).equals(version.getValue())) {
                throw new InputRejected("the bundle uses an unsupported " + version.getKey());
            }
        }
        if (header.integer(BundleFields.RECORDS) != records) {
            throw new InputRejected("the bundle record count does not match");
        }
    }

    /** Names an unknown format or an unsupported format version before any other header check. */
    private static void checkFormat(JsonNode json) {
        if (json == null || !json.isObject()) {
            return;
        }
        JsonNode format = json.get(BundleFields.FORMAT);
        if (format != null && !FORMAT.equals(format.asString(""))) {
            throw new InputRejected("the input is not a memory bundle (unknown format)");
        }
        JsonNode version = json.get(BundleFields.FORMAT_VERSION);
        if (version != null && version.isIntegralNumber() && version.asLong() != FORMAT_VERSION) {
            throw new InputRejected("unsupported bundle format version " + version.asLong());
        }
    }

    private JsonNode parse(String text, long line) {
        try {
            return mapper.readTree(text);
        } catch (JacksonException e) {
            throw new InputRejected("bundle line " + line + " is not valid JSON or repeats a field");
        }
    }

    /** Receives one decoded line without its newline; {@code last} marks the final line. */
    @FunctionalInterface
    private interface LineConsumer {
        void accept(String text, long number, boolean last);
    }

    /** Streams lines with one line of lookahead, rejecting a BOM, a missing final newline, CR and bad UTF-8. */
    private static void forEachLine(Path bundle, LineConsumer consumer) {
        try (InputStream in = new BufferedInputStream(Files.newInputStream(bundle), 1 << 16)) {
            ByteArrayOutputStream current = new ByteArrayOutputStream();
            String pending = null;
            long number = 0;
            boolean first = true;
            int b;
            while ((b = in.read()) >= 0) {
                if (b != NEWLINE) {
                    current.write(b);
                    continue;
                }
                byte[] bytes = current.toByteArray();
                current.reset();
                if (first && bytes.length >= 3 && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB
                        && (bytes[2] & 0xFF) == 0xBF) {
                    throw new InputRejected("the bundle starts with a byte order mark");
                }
                first = false;
                if (pending != null) {
                    consumer.accept(pending, number, false);
                }
                number++;
                pending = decode(bytes, number);
            }
            if (current.size() > 0) {
                throw new InputRejected("the last bundle line does not end with a newline");
            }
            if (pending != null) {
                consumer.accept(pending, number, true);
            }
        } catch (IOException e) {
            throw new InputRejected("the bundle cannot be read", e);
        }
    }

    private static String decode(byte[] bytes, long number) {
        if (bytes.length > 0 && bytes[bytes.length - 1] == '\r') {
            throw new InputRejected("bundle line " + number + " ends with a carriage return");
        }
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            throw new InputRejected("bundle line " + number + " is not valid UTF-8");
        }
    }

    private static String fileSha256(Path file) {
        MessageDigest digest = sha256();
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buffer = new byte[1 << 16];
            for (int read = in.read(buffer); read >= 0; read = in.read(buffer)) {
                digest.update(buffer, 0, read);
            }
        } catch (IOException e) {
            throw new InputRejected("the bundle cannot be read back", e);
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
