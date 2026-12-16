package com.github.denrzv.repertorytranslator.adapter.out.report;

import com.github.denrzv.repertorytranslator.application.execution.RunExportService;
import com.github.denrzv.repertorytranslator.application.execution.RunExportWriter;
import com.github.denrzv.repertorytranslator.application.importing.InputRejected;
import com.github.denrzv.repertorytranslator.domain.source.NativeId;
import com.github.denrzv.repertorytranslator.domain.source.TypedValue;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.List;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Minimal deterministic JSONL writer for successful translation candidates. Rows are written to a temporary file
 * beside the output, forced to disk and published with a hard link that fails when the destination exists; no
 * rename ever replaces an existing file. The temporary file is always removed.
 */
public final class JsonlRunExportWriter implements RunExportWriter {

    /** The row format version declared as the first field of every exported row. */
    public static final String FORMAT = "repertory-run-export-v1";
    private static final byte NEWLINE = '\n';
    private static final String OUTPUT_EXISTS = "the output exists: ";

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final SecureRandom random = new SecureRandom();

    @Override
    public String write(Path output, List<RunExportService.Row> rows, Runnable beforePublish) {
        Path temporary = output.resolveSibling("." + output.getFileName() + "."
                + Long.toUnsignedString(random.nextLong(), 36) + ".tmp");
        try {
            String sha256 = writeFile(temporary, rows);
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
                // The export result stands; a leftover hidden temporary file is not an output file.
            }
        }
    }

    private String writeFile(Path temporary, List<RunExportService.Row> rows) {
        MessageDigest digest = sha256();
        try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.CREATE_NEW,
                StandardOpenOption.WRITE)) {
            OutputStream out = new BufferedOutputStream(Channels.newOutputStream(channel), 1 << 16);
            for (RunExportService.Row row : rows) {
                byte[] bytes = mapper.writeValueAsBytes(row(row));
                out.write(bytes);
                out.write(NEWLINE);
                digest.update(bytes);
                digest.update(NEWLINE);
            }
            out.flush();
            channel.force(true);
        } catch (FileAlreadyExistsException e) {
            throw new InputRejected(OUTPUT_EXISTS + temporary, e);
        } catch (IOException | UncheckedIOException e) {
            throw new InputRejected("the run export cannot be written", e);
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private ObjectNode row(RunExportService.Row row) {
        RunExportService.Candidate c = row.candidate();
        ObjectNode node = mapper.createObjectNode();
        node.put("format", FORMAT);
        node.put("candidateId", c.candidateId());
        node.put("runId", c.runId());
        node.put("planId", c.planId());
        node.put("planDigest", c.planDigest());
        node.put("snapshotRef", c.snapshotRef());
        node.put("rowKey", c.rowKey());
        nativeId(node, c.nativeId());
        node.put("targetLanguage", c.targetLanguage());
        node.put("targetText", c.targetText());
        nullable(node, "targetPath", row.targetPath());
        node.put("origin", c.origin().name());
        node.put("quality", c.quality().name());
        ArrayNode qualityFlags = node.putArray("qualityFlags");
        row.qualityFlags().forEach(flag -> qualityFlags.add(flag.name()));
        node.put("redistribution", c.redistribution().name());
        nullable(node, "provider", c.provider() == null ? null : c.provider().id());
        nullable(node, "model", c.modelType());
        nullable(node, "contractVersion", c.contractVersion());
        nullable(node, "settingsFingerprint", c.settingsFingerprint());
        nullable(node, "requestId", c.requestId());
        if (c.attemptSequence() == null) {
            node.putNull("attemptSequence");
        } else {
            node.put("attemptSequence", c.attemptSequence());
        }
        node.put("workItemPosition", c.workItemPosition());
        node.put("effectiveInputId", c.effectiveInputId());
        node.put("unitId", c.unitId());
        ArrayNode evidence = node.putArray("evidenceIds");
        c.evidenceIds().forEach(evidence::add);
        node.put("createdAt", c.createdAt());
        return node;
    }

    private static void nativeId(ObjectNode node, NativeId nativeId) {
        switch (nativeId.value()) {
            case TypedValue.Int(long number) -> node.put("nativeId", number);
            case TypedValue.Text(String text) -> node.put("nativeId", text);
            case TypedValue.Null ignored -> throw new IllegalStateException("a native ID cannot be null");
        }
    }

    private static void nullable(ObjectNode node, String field, String value) {
        if (value == null) {
            node.putNull(field);
        } else {
            node.put(field, value);
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
