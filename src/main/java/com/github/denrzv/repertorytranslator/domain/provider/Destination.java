package com.github.denrzv.repertorytranslator.domain.provider;

import java.net.URI;
import java.util.Objects;

/**
 * Where a request goes: scheme, host, port, path and an optional query. Requests compare destinations exactly;
 * the prepared-payload digest covers only the path and query.
 */
public record Destination(String scheme, String host, int port, String path, String query) {

    public static final String HTTPS = "https";
    public static final int HTTPS_PORT = 443;

    public Destination {
        Objects.requireNonNull(scheme, "scheme");
        Objects.requireNonNull(host, "host");
        Objects.requireNonNull(path, "path");
        if (port < 1 || port > 65_535) {
            throw new IllegalArgumentException("invalid port " + port);
        }
    }

    /** An HTTPS destination on port 443 without a query. */
    public static Destination https(String host, String path) {
        return new Destination(HTTPS, host, HTTPS_PORT, path, null);
    }

    /** The same host with another path and query. */
    public Destination withPath(String newPath, String newQuery) {
        return new Destination(scheme, host, port, newPath, newQuery);
    }

    /** The path with its query, as digested. */
    public String pathAndQuery() {
        return query == null ? path : path + "?" + query;
    }

    public URI uri() {
        return URI.create(scheme + "://" + host + ":" + port + pathAndQuery());
    }

    @Override
    public String toString() {
        return scheme + "://" + host + ":" + port + path;
    }
}
