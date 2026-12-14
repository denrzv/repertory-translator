package com.github.denrzv.repertorytranslator.support;

import com.github.denrzv.repertorytranslator.domain.source.graph.CanonicalEncoder;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;

/**
 * The synthetic 4-label smoke fixture: a 2-label EN tree and a 2-label DE tree (a dataset has one source language),
 * loaded from the classpath only and each verified by a pinned SHA-256.
 */
public final class SmokeTree {

    /** One pinned tree. */
    public record Part(String dataset, String resource, String sha256) {

        /** The resource bytes, whatever they are. */
        public byte[] bytes() {
            try (InputStream in = SmokeTree.class.getResourceAsStream(resource)) {
                if (in == null) {
                    throw new IllegalStateException("missing " + resource);
                }
                return in.readAllBytes();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        /** Whether the bytes are the pinned fixture. */
        public boolean verified(byte[] bytes) {
            return sha256.equals(CanonicalEncoder.hex(CanonicalEncoder.newSha256().digest(bytes)));
        }
    }

    public static final Part EN = new Part("provider-smoke-en", "/providers/smoke-tree-en.jsonl",
            "f739e088a4bc71c8609c69043513c6fd353acc874fe8adfa135bedbab28b7209");
    public static final Part DE = new Part("provider-smoke-de", "/providers/smoke-tree-de.jsonl",
            "2a09f78aacd0b25ee862d5e2a4a4fd8029a495be43b96ffbe71e1c593a893d8f");
    public static final List<Part> PARTS = List.of(EN, DE);

    private SmokeTree() {
    }
}
