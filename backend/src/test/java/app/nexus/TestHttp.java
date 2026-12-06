package app.nexus;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.LinkedHashMap;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Minimal real-HTTP client for integration tests (no mocked MVC: requests go through the full filter chain). */
public final class TestHttp {

    private static final HttpClient CLIENT = HttpClient.newHttpClient();

    private final int port;
    private final JsonMapper json;

    public TestHttp(int port, JsonMapper json) {
        this.port = port;
        this.json = json;
    }

    public final class Response {
        private final HttpResponse<String> raw;

        private Response(HttpResponse<String> raw) {
            this.raw = raw;
        }

        public int status() {
            return raw.statusCode();
        }

        public JsonNode body() {
            return raw.body() == null || raw.body().isEmpty() ? json.nullNode() : json.readTree(raw.body());
        }

        public String text() {
            return raw.body();
        }

        public String header(String name) {
            return raw.headers().firstValue(name).orElse(null);
        }

        public String code() {
            return body().path("code").asString();
        }

        @Override
        public String toString() {
            return raw.statusCode() + " " + raw.body();
        }
    }

    public Request request(String method, String path) {
        return new Request(method, path);
    }

    public Response get(String path) {
        return request("GET", path).send();
    }

    public Response post(String path, Object body) {
        return request("POST", path).json(body).send();
    }

    public Response patch(String path, Object body) {
        return request("PATCH", path).json(body).send();
    }

    public Response delete(String path) {
        return request("DELETE", path).send();
    }

    public final class Request {
        private final String method;
        private final String path;
        private final Map<String, String> headers = new LinkedHashMap<>();
        private String body;
        private byte[] bytes;

        private Request(String method, String path) {
            this.method = method;
            this.path = path;
        }

        public Request header(String name, String value) {
            headers.put(name, value);
            return this;
        }

        /** A multipart/form-data body with one file part. */
        public Request file(String field, String fileName, byte[] content) {
            String boundary = "nexus-test-" + System.nanoTime();
            var out = new java.io.ByteArrayOutputStream();
            String head = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + field + "\"; filename=\""
                    + fileName + "\"\r\nContent-Type: application/octet-stream\r\n\r\n";
            out.writeBytes(head.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            out.writeBytes(content);
            out.writeBytes(("\r\n--" + boundary + "--\r\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            bytes = out.toByteArray();
            headers.put("Content-Type", "multipart/form-data; boundary=" + boundary);
            return this;
        }

        public Request json(Object value) {
            if (value != null) {
                body = json.writeValueAsString(value);
                headers.put("Content-Type", "application/json");
            }
            return this;
        }

        public Response send() {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                    .method(method, bytes != null ? HttpRequest.BodyPublishers.ofByteArray(bytes)
                            : body == null ? HttpRequest.BodyPublishers.noBody()
                            : HttpRequest.BodyPublishers.ofString(body));
            headers.forEach(builder::header);
            try {
                return new Response(CLIENT.send(builder.build(), HttpResponse.BodyHandlers.ofString()));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
    }
}
