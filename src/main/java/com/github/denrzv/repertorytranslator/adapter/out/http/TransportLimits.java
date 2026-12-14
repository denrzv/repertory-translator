package com.github.denrzv.repertorytranslator.adapter.out.http;

import java.time.Duration;
import java.util.Objects;

/** The pinned timeouts and response cap of one adapter's transport. */
public record TransportLimits(Duration connectTimeout, Duration requestTimeout, Duration totalDeadline,
        long responseCapBytes) {

    public TransportLimits {
        Objects.requireNonNull(connectTimeout, "connectTimeout");
        Objects.requireNonNull(requestTimeout, "requestTimeout");
        Objects.requireNonNull(totalDeadline, "totalDeadline");
        if (responseCapBytes < 1) {
            throw new IllegalArgumentException("the response cap must be positive");
        }
    }

    public static TransportLimits ofSeconds(int connect, int request, int total, long responseCapBytes) {
        return new TransportLimits(Duration.ofSeconds(connect), Duration.ofSeconds(request),
                Duration.ofSeconds(total), responseCapBytes);
    }
}
