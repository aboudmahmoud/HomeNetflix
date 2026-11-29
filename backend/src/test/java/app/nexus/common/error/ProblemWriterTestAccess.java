package app.nexus.common.error;

import tools.jackson.databind.json.JsonMapper;

/** Lets unit tests in other packages construct a {@link ProblemWriter} (its constructor is package-private). */
public final class ProblemWriterTestAccess {

    private ProblemWriterTestAccess() {
    }

    public static ProblemWriter create(JsonMapper jsonMapper) {
        return new ProblemWriter(jsonMapper);
    }
}
