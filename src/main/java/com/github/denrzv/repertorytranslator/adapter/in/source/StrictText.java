package com.github.denrzv.repertorytranslator.adapter.in.source;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/** Strict UTF-8 decoding: malformed or unmappable input is an error, never a replacement character. */
public final class StrictText {

    private StrictText() {
    }

    /** Decodes {@code bytes} as strict UTF-8, or returns null when they are not valid UTF-8. */
    public static String decodeOrNull(byte[] bytes, int offset, int length) {
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        try {
            return decoder.decode(ByteBuffer.wrap(bytes, offset, length)).toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }

    /** Decodes all of {@code bytes}, or returns null when they are not valid UTF-8. */
    public static String decodeOrNull(byte[] bytes) {
        return decodeOrNull(bytes, 0, bytes.length);
    }

    /** Returns true when {@code text} contains a high or low surrogate without its pair. */
    public static boolean hasUnpairedSurrogate(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isHighSurrogate(c)) {
                if (i + 1 >= text.length() || !Character.isLowSurrogate(text.charAt(i + 1))) {
                    return true;
                }
                i++;
            } else if (Character.isLowSurrogate(c)) {
                return true;
            }
        }
        return false;
    }
}
