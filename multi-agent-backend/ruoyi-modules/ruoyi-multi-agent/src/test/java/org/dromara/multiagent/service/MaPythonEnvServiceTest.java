package org.dromara.multiagent.service;

import com.sun.net.httpserver.HttpServer;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.multiagent.domain.bo.*;
import org.dromara.system.api.domain.RoleDTO;
import org.dromara.system.api.model.LoginUser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class MaPythonEnvServiceTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private final InternalJwtService jwt = new InternalJwtService("test-internal-key-at-least-thirty-two-bytes", 300, json);
    private final HarnessGatewayClient gateway = mock(HarnessGatewayClient.class);
    private final MaPythonEnvService service = new MaPythonEnvService(gateway, jwt);

    @ParameterizedTest
    @ValueSource(strings = {"requests", "numpy>=1.26,<3", "uvicorn[standard]==0.34.0", "Pillow~=11.0", "pkg!=1.2.*", "foo (>=1.0,!=1.1)",
        "importlib-metadata; python_version < '3.10'", "a; (sys_platform == 'win32' or os_name == 'posix') and python_version >= '3.9'"})
    void acceptsNamedPep508Dependencies(String spec) {
        var bo = new MaPythonInstallBo(); bo.setSpecs(List.of(spec));
        try (var login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getLoginUser).thenReturn(new LoginUser()); login.when(LoginHelper::getUserId).thenReturn(10L);
            service.install(bo);
            verify(gateway).pythonAdmin(eq("install"), anyString(), eq(Map.of("specs", List.of(spec))));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"-r requirements.txt", "--index-url https://evil", "https://evil/pkg.whl", "pkg @ file:///tmp/x", "pkg@https://evil/x",
        "pkg; rm -rf /", "pkg && whoami", "pkg | sh", "pkg$(id)", "pkg`id`", "pkg\n--flag", "pkg>output", "pkg==1;sys_platform=='x' || id",
        "pkg[bad;extra]", "pkg==1 \\", "../pkg", "", "pkg=="})
    void rejectsMaliciousAndMalformedSpecsBeforeGateway(String spec) {
        var bo = new MaPythonInstallBo(); bo.setSpecs(List.of(spec));
        assertThrows(ServiceException.class, () -> service.install(bo)); verifyNoInteractions(gateway);
    }

    @ParameterizedTest
    @ValueSource(strings = {"pip", "PIP", "setuptools", "wheel", "Wheel", "-r", "numpy;id", "a/b"})
    void protectsBootstrapPackagesAndValidatesUninstallNames(String name) {
        var bo = new MaPythonUninstallBo(); bo.setPackages(List.of(name));
        assertThrows(ServiceException.class, () -> service.uninstall(bo)); verifyNoInteractions(gateway);
    }

    @Test
    void enforcesAggregateSpecLimitAndRejectsEmptyRequests() {
        var bo = new MaPythonInstallBo(); bo.setSpecs(Collections.nCopies(50, "requests")); bo.setRequirementsText("numpy");
        assertThrows(ServiceException.class, () -> service.install(bo));
        assertThrows(ServiceException.class, () -> service.install(new MaPythonInstallBo()));
        var uninstall = new MaPythonUninstallBo(); uninstall.setPackages(Collections.nCopies(51, "numpy"));
        assertThrows(ServiceException.class, () -> service.uninstall(uninstall)); verifyNoInteractions(gateway);
    }

    @Test
    void httpTransportForwardsCurrentAdminScopedJwtAndNormalizedPayload() throws Exception {
        HttpServer server = TestHttpTransport.server();
        var seenPath = new AtomicReference<String>(); var seenMethod = new AtomicReference<String>();
        var seenBody = new AtomicReference<String>(); var seenToken = new AtomicReference<String>();
        server.createContext("/internal/runtime/python", exchange -> {
            seenPath.set(exchange.getRequestURI().getPath()); seenMethod.set(exchange.getRequestMethod());
            seenBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            seenToken.set(exchange.getRequestHeaders().getFirst("X-Internal-User-Token"));
            byte[] response = "{\"ok\":true,\"packages\":[{\"name\":\"requests\"}]}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length); exchange.getResponseBody().write(response); exchange.close();
        });
        server.start();
        try (var login = mockStatic(LoginHelper.class)) {
            var user = new LoginUser(); user.setDeptId(100L); var role = new RoleDTO(); role.setRoleId(9L); user.setRoles(List.of(role));
            login.when(LoginHelper::getLoginUser).thenReturn(user); login.when(LoginHelper::getUserId).thenReturn(10L);
            var proxy = new MaPythonEnvService(TestHttpTransport.gateway("http://127.0.0.1:" + server.getAddress().getPort(), json), jwt);
            var install = new MaPythonInstallBo(); install.setSpecs(List.of("requests>=2"));
            install.setRequirementsText("# note\n \npyyaml==6.0\n");
            assertTrue(proxy.install(install).path("ok").asBoolean());
            assertEquals("/internal/runtime/python/install", seenPath.get()); assertEquals("POST", seenMethod.get());
            assertEquals(List.of("requests>=2", "pyyaml==6.0"), json.readTree(seenBody.get()).path("specs").valueStream().map(n -> n.asString()).toList());
            var claims = jwt.verify(seenToken.get());
            assertEquals("admin:python-deps", claims.scope()); assertEquals("admin-python-deps", claims.sessionId());
            assertEquals(10L, claims.userId()); assertEquals(100L, claims.deptId()); assertEquals(List.of(9L), claims.roleIds());
            var payload = json.readTree(Base64.getUrlDecoder().decode(seenToken.get().split("\\.")[1]));
            assertEquals(360, payload.path("exp").asLong() - payload.path("iat").asLong());
            proxy.packages(); assertEquals("GET", seenMethod.get()); assertEquals("/internal/runtime/python/packages", seenPath.get());
            var uninstall = new MaPythonUninstallBo(); uninstall.setPackages(List.of("requests")); proxy.uninstall(uninstall);
            assertEquals("/internal/runtime/python/uninstall", seenPath.get()); assertEquals("POST", seenMethod.get());
            assertEquals("requests", json.readTree(seenBody.get()).at("/packages/0").asString());
        } finally { server.stop(0); }
    }

    @ParameterizedTest
    @ValueSource(ints = {302, 400, 500, 200})
    void rejectsRedirectsAndGatewayErrorsWithoutFollowingLocation(int statusCode) throws Exception {
        HttpServer server = TestHttpTransport.server();
        var reached = new java.util.concurrent.atomic.AtomicBoolean();
        server.createContext("/internal/runtime/python/packages", e -> {
            e.getResponseHeaders().set("Location", "/stolen");
            if (statusCode == 200) {
                byte[] bad = "invalid json".getBytes(StandardCharsets.UTF_8);
                e.sendResponseHeaders(200, bad.length); e.getResponseBody().write(bad);
            } else { e.sendResponseHeaders(statusCode, -1); }
            e.close();
        });
        server.createContext("/stolen", e -> { reached.set(true); e.sendResponseHeaders(200, -1); e.close(); });
        server.start();
        try {
            var client = TestHttpTransport.gateway("http://127.0.0.1:" + server.getAddress().getPort(), json);
            assertThrows(ServiceException.class, () -> client.pythonAdmin("packages", "secret", null)); assertFalse(reached.get());
        } finally { server.stop(0); }
    }
}
