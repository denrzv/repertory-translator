package com.github.denrzv.repertorytranslator.adapter.out.http;

import java.net.http.HttpResponse.BodySubscriber;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;

/**
 * Counts the bytes offered to the JDK's limiting subscriber, so an overflow can be told apart from other I/O
 * failures. The limiting subscriber stops reading at the cap; this one only observes.
 */
final class CountingSubscriber implements BodySubscriber<byte[]> {

    private final BodySubscriber<byte[]> limited;
    private final long cap;
    private volatile long count;
    private volatile boolean overflowed;

    CountingSubscriber(BodySubscriber<byte[]> limited, long cap) {
        this.limited = limited;
        this.cap = cap;
    }

    boolean overflowed() {
        return overflowed;
    }

    long count() {
        return count;
    }

    @Override
    public CompletionStage<byte[]> getBody() {
        return limited.getBody();
    }

    @Override
    public void onSubscribe(Flow.Subscription subscription) {
        limited.onSubscribe(subscription);
    }

    @Override
    public void onNext(List<ByteBuffer> buffers) {
        long added = 0;
        for (ByteBuffer buffer : buffers) {
            added += buffer.remaining();
        }
        count += added;
        if (count > cap) {
            overflowed = true;
        }
        limited.onNext(buffers);
    }

    @Override
    public void onError(Throwable throwable) {
        limited.onError(throwable);
    }

    @Override
    public void onComplete() {
        limited.onComplete();
    }
}
