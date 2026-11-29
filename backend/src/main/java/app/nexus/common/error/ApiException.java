package app.nexus.common.error;

import java.util.Map;

/**
 * Thrown by application code for expected failures that map to a specific {@link ErrorCode}.
 * The message is returned to the client as {@code detail}, so it must not leak filesystem paths or internals.
 */
public class ApiException extends RuntimeException {

    private final ErrorCode code;
    private final Map<String, String> headers;

    public ApiException(ErrorCode code, String detail) {
        this(code, detail, Map.of());
    }

    public ApiException(ErrorCode code, String detail, Map<String, String> headers) {
        super(detail);
        this.code = code;
        this.headers = Map.copyOf(headers);
    }

    public ErrorCode code() {
        return code;
    }

    /** Extra response headers, e.g. {@code Retry-After} for {@link ErrorCode#TOO_MANY_REQUESTS}. */
    public Map<String, String> headers() {
        return headers;
    }
}
