package com.github.denrzv.repertorytranslator.bootstrap.logging;

import java.io.PrintWriter;
import java.io.Writer;

/**
 * A {@link PrintWriter} that masks credentials before text reaches the target writer. Text is buffered until a
 * line is complete, so a credential written in several fragments is still recognized as a whole. {@link #flush()}
 * emits only complete lines; {@link #drain()} and {@link #close()} also emit a remaining partial line.
 */
public final class RedactingWriter extends PrintWriter {

    private final Writer target;
    private final StringBuilder pending = new StringBuilder();

    public RedactingWriter(Writer target) {
        super(target, false);
        this.target = target;
    }

    @Override
    public void write(int c) {
        synchronized (lock) {
            pending.append((char) c);
            emitCompleteLines();
        }
    }

    @Override
    public void write(char[] buf, int off, int len) {
        synchronized (lock) {
            pending.append(buf, off, len);
            emitCompleteLines();
        }
    }

    @Override
    public void write(String s, int off, int len) {
        synchronized (lock) {
            pending.append(s, off, off + len);
            emitCompleteLines();
        }
    }

    @Override
    public void println() {
        write(System.lineSeparator());
    }

    @Override
    public void flush() {
        synchronized (lock) {
            try {
                target.flush();
            } catch (java.io.IOException e) {
                setError();
            }
        }
    }

    /** Emits any buffered partial line (redacted) and flushes the target without closing it. */
    public void drain() {
        synchronized (lock) {
            if (!pending.isEmpty()) {
                emit(pending.toString());
                pending.setLength(0);
            }
            flush();
        }
    }

    @Override
    public void close() {
        synchronized (lock) {
            drain();
            super.close();
        }
    }

    private void emitCompleteLines() {
        int end = pending.lastIndexOf("\n");
        if (end < 0) {
            return;
        }
        emit(pending.substring(0, end + 1));
        pending.delete(0, end + 1);
    }

    private void emit(String text) {
        try {
            target.write(Redactor.redact(text));
        } catch (java.io.IOException e) {
            setError();
        }
    }
}
