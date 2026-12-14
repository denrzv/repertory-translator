package com.github.denrzv.repertorytranslator.domain.provider;

import java.util.Map;

/** Timeout fields shared by the network provider sections. */
final class Timeouts {

    static final int MAX_CONNECT = 60;
    static final int MAX_SECONDS = 600;

    private Timeouts() {
    }

    static void check(String section, int connect, int request, int total) {
        ProviderSettings.range(connect, 1, MAX_CONNECT, section + ".connectTimeoutSeconds");
        ProviderSettings.range(request, 1, MAX_SECONDS, section + ".requestTimeoutSeconds");
        ProviderSettings.range(total, 1, MAX_SECONDS, section + ".totalDeadlineSeconds");
        if (total < request) {
            throw new IllegalArgumentException(section + ".totalDeadlineSeconds must not be below"
                    + " requestTimeoutSeconds");
        }
    }

    static void put(Map<String, String> fields, int connect, int request, int total, long responseCap) {
        fields.put("connectTimeoutSeconds", Integer.toString(connect));
        fields.put("requestTimeoutSeconds", Integer.toString(request));
        fields.put("totalDeadlineSeconds", Integer.toString(total));
        fields.put("responseCapBytes", Long.toString(responseCap));
    }
}
