package app.nexus.common.error;

import java.io.IOException;

import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import app.nexus.common.web.RequestIdFilter;

/**
 * Builds problem+json bodies. Used by the MVC exception handler and by servlet filters (security) that respond
 * before a controller is reached, so both paths produce identical error documents.
 */
@Component
public class ProblemWriter {

    private final JsonMapper jsonMapper;

    ProblemWriter(JsonMapper jsonMapper) {
        this.jsonMapper = jsonMapper;
    }

    public static ProblemDetail problem(ErrorCode code, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(code.status(), detail);
        enrich(problem, code);
        return problem;
    }

    static void enrich(ProblemDetail problem, ErrorCode code) {
        problem.setProperty("code", code.name());
        String requestId = MDC.get(RequestIdFilter.MDC_KEY);
        if (requestId != null) {
            problem.setProperty("requestId", requestId);
        }
    }

    public void write(HttpServletResponse response, ErrorCode code, String detail) throws IOException {
        write(response, new ApiException(code, detail));
    }

    public void write(HttpServletResponse response, ApiException ex) throws IOException {
        response.setStatus(ex.code().status().value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        ex.headers().forEach(response::setHeader);
        jsonMapper.writeValue(response.getOutputStream(), problem(ex.code(), ex.getMessage()));
    }
}
