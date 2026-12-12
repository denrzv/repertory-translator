package fixtures.arch.application;

/** Architecture fixture: production-style code that bypasses the protected diagnostic channel. */
public final class ApplicationWritesStreams {
    public void report(RuntimeException failure) {
        System.err.println("failed");
        failure.printStackTrace();
    }
}
