package com.beautyhaat.scraper.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Runs StoreClient against a tiny fake of Ecom_backend - no real store needed. */
class StoreClientTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private HttpServer server;
    private final List<String> calls = new ArrayList<>();
    private final List<String> auth = new ArrayList<>();
    private String lastBody = "";
    private String lastType = "";
    private final AtomicInteger logins = new AtomicInteger();
    private int addStatus = 201;
    private String addReply = "{\"status\":201,\"data\":{\"productId\":77,\"name\":\"x\"}}";
    private boolean rejectFirstAdd;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            String path = ex.getRequestURI().getPath();
            byte[] body = ex.getRequestBody().readAllBytes();
            calls.add(ex.getRequestMethod() + " " + path);
            auth.add(String.valueOf(ex.getRequestHeaders().getFirst("Authorization")));
            lastBody = new String(body, StandardCharsets.UTF_8);
            lastType = String.valueOf(ex.getRequestHeaders().getFirst("Content-Type"));
            int status = 200;
            String reply = "{\"data\":[]}";
            if (path.equals("/api/v1/auth/login")) {
                ex.getResponseHeaders().add("Set-Cookie", "accessToken=tok" + logins.incrementAndGet() + "; Path=/; HttpOnly");
                ex.getResponseHeaders().add("Set-Cookie", "refreshToken=r; Path=/api/v1/auth; HttpOnly");
                reply = "{\"data\":{\"name\":\"Admin\"}}";
            } else if (path.equals("/api/v1/product/brand")) {
                reply = "{\"data\":[{\"id\":5,\"name\":\"The Ordinary\"}]}";
            } else if (path.equals("/api/v1/admin/catalog/brands")) {
                reply = "{\"data\":{\"id\":9,\"name\":\"New\"}}";
            } else if (path.equals("/api/v1/product/add")) {
                if (rejectFirstAdd) {
                    rejectFirstAdd = false;
                    status = 401;
                    reply = "{}";
                } else {
                    status = addStatus;
                    reply = addReply;
                }
            }
            byte[] out = reply.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(status, out.length);
            ex.getResponseBody().write(out);
            ex.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private StoreClient client(String email) {
        StoreProperties p = new StoreProperties();
        p.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/");
        p.setEmail(email);
        p.setPassword("pw");
        return new StoreClient(p);
    }

    private static ObjectNode dto() {
        ObjectNode n = JSON.createObjectNode();
        n.put("name", "Serum 30 ml – new");
        n.put("sku", "S1");
        return n;
    }

    @Test
    void logsInWithTheCookieAndSendsItAsBearerToken() throws Exception {
        StoreClient c = client("a@b.c");
        assertEquals(1, c.brands().size());
        assertEquals("Bearer tok1", auth.get(1)); // call 0 is the login itself
        c.brands();
        assertEquals(1, logins.get(), "the token is reused");
    }

    @Test
    void sendsProductAsMultipartWithUtf8JsonAndFiles() throws Exception {
        Long id = client("a@b.c").addProduct(dto(), List.of(new StoreClient.Upload("p.jpg", "image/jpeg", new byte[]{1, 2, 3})));
        assertEquals(Long.valueOf(77), id);
        assertTrue(lastType.startsWith("multipart/form-data; boundary="));
        assertTrue(lastBody.contains("name=\"productDto\""));
        assertTrue(lastBody.contains("application/json; charset=UTF-8"));
        assertTrue(lastBody.contains("Serum 30 ml – new"));
        assertTrue(lastBody.contains("name=\"files\"; filename=\"p.jpg\""));
    }

    @Test
    void anExpiredTokenIsRenewedOnce() throws Exception {
        rejectFirstAdd = true;
        assertEquals(Long.valueOf(77), client("a@b.c").addProduct(dto(), List.of()));
        assertEquals(2, logins.get());
    }

    @Test
    void createsABrandAndReturnsItsId() throws Exception {
        assertEquals(9L, client("a@b.c").createBrand("New"));
    }

    @Test
    void storeErrorTextIsPassedOnAndOnlyFailsThisProduct() {
        addStatus = 400;
        addReply = "{\"message\":\"Product with SKU S1 already exists.\"}";
        StoreException e = assertThrows(StoreException.class, () -> client("a@b.c").addProduct(dto(), List.of()));
        assertEquals("Product with SKU S1 already exists.", e.getMessage());
        assertTrue(!e.isFatal());
    }

    @Test
    void missingLoginIsFatalAndExplained() {
        StoreException e = assertThrows(StoreException.class, () -> client("").brands());
        assertTrue(e.isFatal());
        assertTrue(e.getMessage().contains("STORE_EMAIL"));
    }

    @Test
    void unreachableStoreIsFatal() {
        StoreProperties p = new StoreProperties();
        p.setBaseUrl("http://127.0.0.1:1");
        p.setEmail("a");
        p.setPassword("b");
        StoreException e = assertThrows(StoreException.class, () -> new StoreClient(p).brands());
        assertTrue(e.isFatal());
        assertTrue(e.getMessage().contains("Could not reach"));
    }

    @Test
    void picksTheFirstTagThatExistsOtherwiseTheDefault() {
        Map<String, Long> tags = Map.of("serums", 3L, "new", 8L);
        assertEquals(3L, StoreNames.pickTag(tags, List.of("Free Delivery", "Serums"), 0));
        assertEquals(4L, StoreNames.pickTag(tags, List.of("Nothing"), 4));
        assertEquals(3L, StoreNames.pickTag(tags, List.of("Nothing"), 0));
        assertEquals(0L, StoreNames.pickTag(Map.of(), List.of("x"), 0));
    }
}
