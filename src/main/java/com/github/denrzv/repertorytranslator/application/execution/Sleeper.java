package com.github.denrzv.repertorytranslator.application.execution;

/** Waits between external transmissions; injected so tests never really sleep. */
@FunctionalInterface
public interface Sleeper {

    void sleep(long millis) throws InterruptedException;
}
