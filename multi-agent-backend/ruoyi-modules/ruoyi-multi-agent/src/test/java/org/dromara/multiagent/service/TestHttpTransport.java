package org.dromara.multiagent.service;

import com.sun.net.httpserver.*;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.concurrent.Flow;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 进程内HTTP测试传输：执行原有HTTP处理器和JDK BodyHandler，支持流式背压、中断及关闭。 */
final class TestHttpTransport {
    private static final AtomicInteger PORT = new AtomicInteger(20000);
    private static final Map<Integer, Map<String, HttpHandler>> SERVERS = new ConcurrentHashMap<>();

    static HttpServer server() {
        int port = PORT.incrementAndGet();
        Map<String, HttpHandler> contexts = new ConcurrentHashMap<>();
        SERVERS.put(port, contexts);
        HttpServer server = mock(HttpServer.class);
        when(server.getAddress()).thenReturn(new InetSocketAddress("127.0.0.1", port));
        when(server.createContext(anyString(), any(HttpHandler.class))).thenAnswer(call -> {
            contexts.put(call.getArgument(0), call.getArgument(1));
            return mock(HttpContext.class);
        });
        doAnswer(call -> { SERVERS.remove(port); return null; }).when(server).stop(anyInt());
        return server;
    }

    static HarnessGatewayClient gateway(String base, JsonMapper json) {
        HarnessGatewayClient gateway = new HarnessGatewayClient(base, json);
        assertEquals(HttpClient.Redirect.NEVER, ((HttpClient) Objects.requireNonNull(ReflectionTestUtils.getField(gateway, "client"))).followRedirects());
        ReflectionTestUtils.setField(gateway, "client", client());
        return gateway;
    }

    static HttpClient client() {
        HttpClient client = mock(HttpClient.class);
        try {
            when(client.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenAnswer(call -> {
                HttpRequest request = call.getArgument(0);
                HttpResponse.BodyHandler<?> bodyHandler = call.getArgument(1);
                var contexts = SERVERS.get(request.uri().getPort());
                HttpHandler handler = contexts == null ? null : contexts.entrySet().stream()
                    .filter(e -> request.uri().getPath().startsWith(e.getKey()))
                    .max(Comparator.comparingInt(e -> e.getKey().length())).map(Map.Entry::getValue).orElse(null);
                ByteArrayOutputStream body = new ByteArrayOutputStream();
                CountDownLatch bodyReady = new CountDownLatch(1);
                AtomicReference<Throwable> bodyError = new AtomicReference<>();
                request.bodyPublisher().ifPresentOrElse(publisher -> publisher.subscribe(new Flow.Subscriber<>() {
                    public void onSubscribe(Flow.Subscription subscription) { subscription.request(Long.MAX_VALUE); }
                    public void onNext(ByteBuffer buffer) { byte[] bytes = new byte[buffer.remaining()]; buffer.get(bytes); body.writeBytes(bytes); }
                    public void onError(Throwable error) { bodyError.set(error); bodyReady.countDown(); }
                    public void onComplete() { bodyReady.countDown(); }
                }), bodyReady::countDown);
                if (!bodyReady.await(10, TimeUnit.SECONDS) || bodyError.get() != null) { throw new IOException("请求体未完成", bodyError.get()); }
                HttpExchange exchange = mock(HttpExchange.class);
                Headers requestHeaders = new Headers(); requestHeaders.putAll(request.headers().map());
                Headers responseHeaders = new Headers();
                when(exchange.getRequestURI()).thenReturn(request.uri()); when(exchange.getRequestMethod()).thenReturn(request.method());
                when(exchange.getRequestHeaders()).thenReturn(requestHeaders); when(exchange.getResponseHeaders()).thenReturn(responseHeaders);
                when(exchange.getRequestBody()).thenReturn(new ByteArrayInputStream(body.toByteArray()));
                AtomicInteger status = new AtomicInteger();
                AtomicReference<HttpResponse.BodySubscriber<?>> subscriber = new AtomicReference<>();
                CountDownLatch headersReady = new CountDownLatch(1);
                Semaphore demand = new Semaphore(0);
                AtomicBoolean closed = new AtomicBoolean();
                doAnswer(inv -> {
                    status.set(inv.getArgument(0));
                    HttpResponse.ResponseInfo info = mock(HttpResponse.ResponseInfo.class);
                    when(info.statusCode()).thenReturn(status.get());
                    when(info.headers()).thenReturn(HttpHeaders.of(responseHeaders, (k, v) -> true));
                    when(info.version()).thenReturn(HttpClient.Version.HTTP_1_1);
                    subscriber.set(bodyHandler.apply(info));
                    subscriber.get().onSubscribe(new Flow.Subscription() {
                        public void request(long n) { demand.release((int) Math.min(n, 1024)); }
                        public void cancel() { closed.set(true); demand.release(); }
                    });
                    headersReady.countDown();
                    return null;
                }).when(exchange).sendResponseHeaders(anyInt(), anyLong());
                OutputStream output = new OutputStream() {
                    public void write(int value) throws IOException { write(new byte[]{(byte) value}); }
                    public void write(byte[] bytes, int offset, int length) throws IOException {
                        if (closed.get()) { throw new IOException("响应已关闭"); }
                        try { demand.acquire(); }
                        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new InterruptedIOException(); }
                        if (closed.get()) { throw new IOException("响应已关闭"); }
                        subscriber.get().onNext(List.of(ByteBuffer.wrap(Arrays.copyOfRange(bytes, offset, offset + length))));
                    }
                    public void close() { if (closed.compareAndSet(false, true) && subscriber.get() != null) { subscriber.get().onComplete(); } }
                };
                when(exchange.getResponseBody()).thenReturn(output);
                doAnswer(inv -> { output.close(); return null; }).when(exchange).close();
                Thread.ofVirtual().start(() -> {
                    try {
                        if (handler != null) { handler.handle(exchange); }
                        else { exchange.sendResponseHeaders(404, -1); exchange.close(); }
                    } catch (Throwable error) {
                        if (subscriber.get() != null) { subscriber.get().onError(error); }
                        else { bodyError.set(error); }
                        headersReady.countDown();
                    }
                });
                long timeout = request.timeout().orElse(java.time.Duration.ofSeconds(20)).toMillis();
                if (!headersReady.await(timeout, TimeUnit.MILLISECONDS)) { throw new HttpTimeoutException("响应头超时"); }
                if (bodyError.get() != null) { throw new IOException("处理器失败", bodyError.get()); }
                Object responseBody;
                try { responseBody = subscriber.get().getBody().toCompletableFuture().get(timeout, TimeUnit.MILLISECONDS); }
                catch (ExecutionException e) { throw new IOException("响应体失败", e.getCause()); }
                HttpResponse<Object> response = mock(HttpResponse.class);
                when(response.statusCode()).thenReturn(status.get()); when(response.body()).thenReturn(responseBody);
                when(response.headers()).thenReturn(HttpHeaders.of(responseHeaders, (k, v) -> true)); when(response.request()).thenReturn(request);
                when(response.uri()).thenReturn(request.uri()); when(response.version()).thenReturn(HttpClient.Version.HTTP_1_1);
                return response;
            });
        } catch (IOException | InterruptedException e) { throw new AssertionError(e); }
        return client;
    }
}
