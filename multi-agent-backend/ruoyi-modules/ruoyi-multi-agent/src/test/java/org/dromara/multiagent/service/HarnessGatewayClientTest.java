package org.dromara.multiagent.service;

import com.sun.net.httpserver.HttpServer;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.multiagent.domain.vo.GatewaySseEvent;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class HarnessGatewayClientTest {
    private HttpServer server;
    private HarnessGatewayClient client;
    private final AtomicReference<String> token = new AtomicReference<>();
    private final AtomicReference<String> body = new AtomicReference<>();

    @BeforeEach
    void start() throws IOException {
        server = TestHttpTransport.server();
        client = TestHttpTransport.gateway("http://127.0.0.1:" + server.getAddress().getPort(), JsonMapper.builder().build());
        server.start();
    }

    @AfterEach
    void stop() { server.stop(0); }

    @Test
    void forwardsHeaderAndPromptAndParsesMultilineUtf8Sse() throws Exception {
        server.createContext("/internal/v1/sessions/session-a/chat", exchange -> {
            token.set(exchange.getRequestHeaders().getFirst("X-Internal-User-Token"));
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream; charset=utf-8");
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write(("\uFEFF: ping\r\nid: e1\r\nevent: assistant.delta\r\n"
                + "data: {\"delta\":\r\ndata: \"你好\"}\r\n\r\n"
                + "event: session.completed\ndata: {\"status\":\"DONE\"}\n\n").getBytes(StandardCharsets.UTF_8));
            exchange.close();
        });
        List<GatewaySseEvent> events = new ArrayList<>();
        client.stream("session-a", "signed-token", Map.of("prompt", "问题"), events::add);
        assertEquals("signed-token", token.get());
        assertTrue(body.get().contains("问题"));
        assertEquals(2, events.size());
        assertEquals(new GatewaySseEvent("e1", "assistant.delta", "{\"delta\":\n\"你好\"}"), events.getFirst());
        assertEquals("session.completed", events.get(1).event());
    }

    @Test
    void ignoresCommentsAndEmptyFramesAndPreservesEmptyData() throws IOException {
        List<GatewaySseEvent> events = new ArrayList<>();
        HarnessGatewayClient.parseSse(new BufferedReader(new StringReader(
            ": heartbeat\n\nevent: custom\n\nretry: 10\nid: a\ndata:\n\ndata: value\n\n")), events::add);
        assertEquals(List.of(new GatewaySseEvent("a", "message", ""), new GatewaySseEvent("a", "message", "value")), events);
    }

    @Test
    void dropsTruncatedFinalFrame() throws IOException {
        List<GatewaySseEvent> events = new ArrayList<>();
        HarnessGatewayClient.parseSse(new BufferedReader(new StringReader("event: assistant.delta\ndata: partial\n")), events::add);
        assertTrue(events.isEmpty());
    }

    @Test
    void rejectsGatewayHttpError() {
        server.createContext("/internal/v1/sessions/s/chat", exchange -> { exchange.sendResponseHeaders(403, -1); exchange.close(); });
        assertThrows(ServiceException.class, () -> client.stream("s", "token", Map.of(), event -> fail()));
    }

    @Test
    void rejectsNonSseResponse() {
        server.createContext("/internal/v1/sessions/s/chat", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, -1); exchange.close();
        });
        assertThrows(ServiceException.class, () -> client.stream("s", "token", Map.of(), event -> fail()));
    }

    @Test
    void cancelUsesSameInternalHeader() throws Exception {
        server.createContext("/internal/v1/sessions/s/cancel", exchange -> {
            token.set(exchange.getRequestHeaders().getFirst("X-Internal-User-Token"));
            exchange.sendResponseHeaders(204, -1); exchange.close();
        });
        client.cancel("s", "cancel-token");
        assertEquals("cancel-token", token.get());
    }

    @Test
    void extractMemoryUsesSessionEndpointVerifiedHeaderAndStructuredUtf8Payload() {
        server.createContext("/internal/v1/sessions/session-a/extract-memory", exchange -> {
            assertEquals("POST", exchange.getRequestMethod());
            token.set(exchange.getRequestHeaders().getFirst("X-Internal-User-Token"));
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] output = "{\"operations\":[{\"action\":\"ADD\",\"content\":\"中文表头\",\"confidence\":0.8}]}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, output.length); exchange.getResponseBody().write(output); exchange.close();
        });
        var result = client.extractMemory("session-a", "verified-token", Map.of("userPrompt", "记住中文表头", "assistantReply", "已记住", "existingMemories", List.of()));
        assertEquals("verified-token", token.get()); assertTrue(body.get().contains("记住中文表头"));
        assertEquals("中文表头", result.at("/operations/0/content").asString());
    }

    @ParameterizedTest
    @ValueSource(ints = {302, 403, 503, 200})
    void extractionRejectsRedirectsErrorsAndMalformedJson(int status) {
        server.createContext("/internal/v1/sessions/session-a/extract-memory", exchange -> {
            exchange.getResponseHeaders().set("Location", "/stolen");
            exchange.sendResponseHeaders(status, 0);
            exchange.getResponseBody().write("invalid-json".getBytes(StandardCharsets.UTF_8)); exchange.close();
        });
        server.createContext("/stolen", exchange -> fail("禁止跟随重定向"));
        assertThrows(ServiceException.class, () -> client.extractMemory("session-a", "token", Map.of()));
    }
}
