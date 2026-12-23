package com.beautyhaat.scraper.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Talks to the main store's own admin API (Ecom_backend), exactly like the admin panel does:
 * log in, read brands / categories / tags, create missing ones, and POST /api/v1/product/add.
 * Nothing in the main project has to change.
 */
@Component
public class StoreClient {

    /** A file to upload with the product. */
    public record Upload(String filename, String contentType, byte[] bytes) {
    }

    private static final ObjectMapper JSON = new ObjectMapper();
    /** The main store's access token lives 15 minutes, so a new login is made after 10. */
    private static final long TOKEN_MS = 10 * 60_000L;

    private final StoreProperties props;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();

    private String token;
    private long tokenAt;

    public StoreClient(StoreProperties props) {
        this.props = props;
    }

    public boolean isConfigured() {
        return notBlank(props.getBaseUrl()) && notBlank(props.getEmail()) && notBlank(props.getPassword());
    }

    public String baseUrl() {
        return base();
    }

    // ---------------------------------------------------------------- reading

    public List<JsonNode> brands() throws StoreException {
        return list(get("/api/v1/product/brand"));
    }

    public List<JsonNode> categories() throws StoreException {
        return list(get("/api/v1/product/categories"));
    }

    public List<JsonNode> subCategories(long categoryId) throws StoreException {
        return list(get("/api/v1/product/subCategory/" + categoryId));
    }

    public List<JsonNode> tags() throws StoreException {
        return list(get("/api/v1/product/tag"));
    }

    // ---------------------------------------------------------------- creating

    /** @return the id of the new brand */
    public long createBrand(String name) throws StoreException {
        Multipart m = new Multipart().field("name", name);
        return idOf(send("POST", "/api/v1/admin/catalog/brands", m.contentType(), m.body()), "brand");
    }

    public long createCategory(String name) throws StoreException {
        Multipart m = new Multipart().field("name", name);
        return idOf(send("POST", "/api/v1/admin/catalog/categories", m.contentType(), m.body()), "category");
    }

    public long createSubCategory(String name, long categoryId) throws StoreException {
        ObjectNode b = JSON.createObjectNode();
        b.put("name", name);
        b.put("categoryId", categoryId);
        return idOf(send("POST", "/api/v1/admin/catalog/sub-categories", "application/json", b.toString().getBytes(StandardCharsets.UTF_8)), "sub-category");
    }

    /** Same call as the admin panel's "Add product" form. @return the new product's id, or null if the store did not say */
    public Long addProduct(ObjectNode productDto, List<Upload> files) throws StoreException {
        Multipart m = new Multipart().jsonField("productDto", productDto.toString());
        for (Upload f : files) {
            m.file("files", f.filename(), f.contentType(), f.bytes());
        }
        JsonNode data = send("POST", "/api/v1/product/add", m.contentType(), m.body()).path("data");
        JsonNode id = data.path("productId").isMissingNode() ? data.path("id") : data.path("productId");
        return id.isNumber() ? id.asLong() : null;
    }

    /** The product as the main store keeps it (ProductDto: ids, status, prices, quantity, sku, rating). */
    public JsonNode getProduct(long id) throws StoreException {
        return get("/api/v1/product/get/" + id);
    }

    /** The storefront detail of a product: its image urls and variations. Drafts need the staff permission. */
    public JsonNode getDetail(long id) throws StoreException {
        JsonNode data = get("/api/v1/product/detail/" + id).path("data");
        if (data.isMissingNode() || data.isNull()) {
            throw new StoreException(StoreException.Kind.ITEM, "The main store could not show product #" + id);
        }
        return data;
    }

    /** Same call as the admin panel's "Edit product" form. Without files the existing pictures are kept as listed in the dto. */
    public void updateProduct(ObjectNode productDto, List<Upload> files) throws StoreException {
        Multipart m = new Multipart().jsonField("productDto", productDto.toString());
        for (Upload f : files) {
            m.file("files", f.filename(), f.contentType(), f.bytes());
        }
        send("PUT", "/api/v1/product/update", m.contentType(), m.body());
    }

    // ---------------------------------------------------------------- plumbing

    private JsonNode get(String path) throws StoreException {
        return send("GET", path, null, null);
    }

    private static List<JsonNode> list(JsonNode root) {
        List<JsonNode> out = new ArrayList<>();
        root.path("data").forEach(out::add);
        return out;
    }

    private static long idOf(JsonNode root, String what) throws StoreException {
        JsonNode id = root.path("data").path("id");
        if (!id.isNumber()) {
            throw new StoreException(StoreException.Kind.ITEM, "The main store did not return an id for the new " + what);
        }
        return id.asLong();
    }

    private synchronized String token() throws StoreException {
        if (token != null && System.currentTimeMillis() - tokenAt < TOKEN_MS) {
            return token;
        }
        if (!isConfigured()) {
            throw new StoreException(StoreException.Kind.FATAL,
                    "The main store login is not set. Set STORE_EMAIL and STORE_PASSWORD (an admin account) and restart the app.");
        }
        ObjectNode body = JSON.createObjectNode();
        body.put("emailOrPhone", props.getEmail());
        body.put("password", props.getPassword());
        HttpRequest req = HttpRequest.newBuilder(URI.create(base() + "/api/v1/auth/login"))
                .timeout(Duration.ofMillis(props.getTimeoutMs()))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();
        HttpResponse<String> res = exchange(req);
        if (res.statusCode() >= 400) {
            throw new StoreException(StoreException.Kind.FATAL,
                    "Login to the main store failed (HTTP " + res.statusCode() + "): check STORE_EMAIL / STORE_PASSWORD. " + message(res.body()));
        }
        String found = null;
        for (String c : res.headers().allValues("set-cookie")) {
            if (c.startsWith("accessToken=")) {
                int end = c.indexOf(';');
                found = c.substring("accessToken=".length(), end < 0 ? c.length() : end);
                break;
            }
        }
        if (found == null || found.isBlank()) {
            throw new StoreException(StoreException.Kind.FATAL, "The main store accepted the login but sent no access token");
        }
        token = found;
        tokenAt = System.currentTimeMillis();
        return token;
    }

    private synchronized void forgetToken() {
        token = null;
    }

    /** One call with the admin token; a rejected token (expired) is renewed once. */
    private JsonNode send(String method, String path, String contentType, byte[] body) throws StoreException {
        for (int attempt = 0; ; attempt++) {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base() + path))
                    .timeout(Duration.ofMillis(props.getTimeoutMs()))
                    .header("Authorization", "Bearer " + token());
            if (contentType != null) b.header("Content-Type", contentType);
            b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(body));
            HttpResponse<String> res = exchange(b.build());
            int s = res.statusCode();
            if ((s == 401 || s == 403) && attempt == 0) {
                forgetToken();
                continue;
            }
            if (s == 401 || s == 403) {
                throw new StoreException(StoreException.Kind.FATAL,
                        "The main store refused this account (HTTP " + s + "). It must be an admin that may add products and manage the catalog.");
            }
            if (s >= 500) {
                throw new StoreException(StoreException.Kind.ITEM, "The main store had an error (HTTP " + s + "). " + message(res.body()));
            }
            if (s >= 400) {
                throw new StoreException(StoreException.Kind.ITEM, message(res.body()).isBlank() ? "The main store refused the request (HTTP " + s + ")" : message(res.body()));
            }
            try {
                return res.body() == null || res.body().isBlank() ? JSON.createObjectNode() : JSON.readTree(res.body());
            } catch (IOException e) {
                throw new StoreException(StoreException.Kind.ITEM, "The main store sent an answer that is not JSON");
            }
        }
    }

    private HttpResponse<String> exchange(HttpRequest req) throws StoreException {
        try {
            return http.send(req, HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new StoreException(StoreException.Kind.FATAL, "Interrupted");
        } catch (IOException e) {
            throw new StoreException(StoreException.Kind.FATAL,
                    "Could not reach the main store at " + base() + " (" + e.getMessage() + "). Is Ecom_backend running, and is store.base-url right?");
        }
    }

    /** The store's own error text (its answers use "message" or "error"). */
    private static String message(String body) {
        if (body == null || body.isBlank()) return "";
        try {
            JsonNode n = JSON.readTree(body);
            String m = n.path("message").asText("");
            if (m.isBlank()) m = n.path("error").asText("");
            if (!m.isBlank()) return m;
        } catch (IOException ignored) {
            // not JSON: show a short piece of it
        }
        String t = body.replaceAll("\\s+", " ").trim();
        return t.length() > 200 ? t.substring(0, 200) + "…" : t;
    }

    private String base() {
        String b = props.getBaseUrl() == null ? "" : props.getBaseUrl().trim();
        return b.endsWith("/") ? b.substring(0, b.length() - 1) : b;
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    /** Minimal multipart/form-data writer (text fields and files). */
    private static final class Multipart {
        private final String boundary = "----store" + UUID.randomUUID().toString().replace("-", "");
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();

        Multipart field(String name, String value) {
            write("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n");
            write(value);
            write("\r\n");
            return this;
        }

        /** A text part that says it is UTF-8 JSON, so names with an en dash or Bangla letters arrive intact. */
        Multipart jsonField(String name, String value) {
            write("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n");
            write(value);
            write("\r\n");
            return this;
        }

        Multipart file(String name, String filename, String type, byte[] bytes) {
            write("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"; filename=\"" + filename.replace("\"", "") + "\"\r\nContent-Type: " + type + "\r\n\r\n");
            out.writeBytes(bytes);
            write("\r\n");
            return this;
        }

        String contentType() {
            return "multipart/form-data; boundary=" + boundary;
        }

        byte[] body() {
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            all.writeBytes(out.toByteArray());
            all.writeBytes(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
            return all.toByteArray();
        }

        private void write(String s) {
            out.writeBytes(s.getBytes(StandardCharsets.UTF_8));
        }
    }
}
