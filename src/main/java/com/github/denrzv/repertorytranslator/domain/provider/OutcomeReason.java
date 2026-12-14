package com.github.denrzv.repertorytranslator.domain.provider;

/** The reasons of failed outcomes. */
public final class OutcomeReason {

    public static final String NO_PERMIT = "NO_PERMIT";
    public static final String PERMIT_ALREADY_USED = "PERMIT_ALREADY_USED";
    public static final String PERMIT_EXPIRED = "PERMIT_EXPIRED";
    public static final String PERMIT_BINDING_MISMATCH = "PERMIT_BINDING_MISMATCH";
    public static final String AUTHORIZATION_STALE = "AUTHORIZATION_STALE";
    public static final String UNTRUSTED_DESTINATION = "UNTRUSTED_DESTINATION";
    public static final String TRANSPORT_UNSAFE = "TRANSPORT_UNSAFE";
    public static final String NO_CREDENTIAL = "NO_CREDENTIAL";
    public static final String REQUEST_TOO_LARGE = "REQUEST_TOO_LARGE";
    public static final String CONNECTION_FAILED = "CONNECTION_FAILED";
    public static final String IO_FAILURE = "IO_FAILURE";
    public static final String TIMEOUT = "TIMEOUT";
    public static final String DEADLINE_EXCEEDED = "DEADLINE_EXCEEDED";
    public static final String INTERRUPTED = "INTERRUPTED";
    public static final String UNEXPECTED_REDIRECT = "UNEXPECTED_REDIRECT";
    public static final String RESPONSE_TOO_LARGE = "RESPONSE_TOO_LARGE";
    public static final String CARDINALITY_MISMATCH = "CARDINALITY_MISMATCH";
    public static final String KEY_SET_MISMATCH = "KEY_SET_MISMATCH";
    public static final String EMPTY_TRANSLATION = "EMPTY_TRANSLATION";
    public static final String MALFORMED_JSON = "MALFORMED_JSON";
    public static final String MALFORMED_RESPONSE = "MALFORMED_RESPONSE";
    public static final String REFUSAL = "REFUSAL";
    public static final String INCOMPLETE = "INCOMPLETE";
    public static final String MOCK_FAILURE = "MOCK_FAILURE";
    public static final String GLOSSARY_LIMIT = "GLOSSARY_LIMIT";
    public static final String GLOSSARY_CREATE_UNCERTAIN = "GLOSSARY_CREATE_UNCERTAIN";
    public static final String GLOSSARY_CREATE_UNRESOLVED = "GLOSSARY_CREATE_UNRESOLVED";
    public static final String GLOSSARY_CONFLICT = "GLOSSARY_CONFLICT";
    public static final String GLOSSARY_MISMATCH = "GLOSSARY_MISMATCH";

    private OutcomeReason() {
    }

    /** The reason of an HTTP status without a more specific code. */
    public static String status(int status) {
        return "HTTP_" + status;
    }
}
