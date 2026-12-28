package org.dromara.multiagent.service;

import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.multiagent.domain.MaSession;
import org.dromara.multiagent.domain.bo.*;
import org.dromara.multiagent.mapper.*;
import org.dromara.multiagent.service.impl.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MaSessionServiceImplTest {
    private final MaSessionMapper sessions = mock(MaSessionMapper.class);
    private final MaMessageMapper messages = mock(MaMessageMapper.class);
    private final MaExecutionTraceMapper traces = mock(MaExecutionTraceMapper.class);
    private final MaSessionFileMapper files = mock(MaSessionFileMapper.class);
    private final ResourceAuthFilterService auth = mock(ResourceAuthFilterService.class);
    private final MaSessionServiceImpl service = new MaSessionServiceImpl(sessions, messages, traces, files, auth);
    private MockedStatic<LoginHelper> login;

    @BeforeEach
    void setup() {
        login = mockStatic(LoginHelper.class);
        login.when(LoginHelper::getUserId).thenReturn(20L);
        MaSession ownedByA = new MaSession();
        ownedByA.setId(1L); ownedByA.setUserId(10L); ownedByA.setSessionKey("session-a");
        when(sessions.selectById(1L)).thenReturn(ownedByA);
    }

    @AfterEach
    void closeLogin() { login.close(); }

    @ParameterizedTest
    @ValueSource(strings = {"read", "update", "delete", "messages", "traces", "files", "chat", "cancel", "subscribe", "start", "fork", "truncate", "answer", "steer", "compact"})
    void userBCannotAccessUserASessionThroughAnyEntryPoint(String operation) {
        MaChatResourceService resources = mock(MaChatResourceService.class);
        MaChatPersistenceService persistence = new MaChatPersistenceService(service, sessions, messages);
        HarnessGatewayClient gateway = mock(HarnessGatewayClient.class);
        MaChatService chat = new MaChatService(service, resources, persistence, mock(InternalJwtService.class), gateway, traces, JsonMapper.builder().build(), mock(IMaSessionFileService.class), auth, mock(MaChatHistoryService.class), mock(IMaUserMemoryService.class));
        MaSessionBo edit = new MaSessionBo(); edit.setId(1L); edit.setTitle("hacked");
        MaChatBo prompt = new MaChatBo(); prompt.setSessionId(1L); prompt.setPrompt("hacked");
        MaChatAnswerBo ans = new MaChatAnswerBo(); ans.setSessionId(1L); ans.setQuestionId("q1");
        MaChatSteerBo steer = new MaChatSteerBo(); steer.setSessionId(1L); steer.setPrompt("steer");
        MaChatCompactBo compact = new MaChatCompactBo(); compact.setSessionId(1L);
        assertThrows(ServiceException.class, () -> {
            switch (operation) {
                case "read" -> service.queryById(1L);
                case "update" -> service.updateByBo(edit);
                case "delete" -> service.deleteById(1L);
                case "messages" -> new MaMessageServiceImpl(messages, service).queryBySession(1L);
                case "traces" -> new MaExecutionTraceServiceImpl(traces, service).queryBySession(1L);
                case "files" -> new MaSessionFileServiceImpl(files, service, sessions, messages).queryBySession(1L);
                case "chat" -> chat.stream(prompt);
                case "cancel" -> chat.cancel(1L);
                case "subscribe" -> chat.subscribe(1L);
                case "start" -> persistence.start(1L, "hacked", "trace");
                case "fork" -> service.fork(1L, new MaSessionForkBo());
                case "truncate" -> service.truncateFrom(1L, 100L);
                case "answer" -> chat.answer(ans);
                case "steer" -> chat.steer(steer);
                case "compact" -> chat.compact(compact);
                default -> fail("Unknown test operation");
            }
        });
        verify(sessions, never()).deleteById(anyLong());
        verifyNoInteractions(messages, traces, files, resources, gateway, auth);
    }

    @Test
    void rejectsInvalidPinnedGroupAndEmptyPatch() {
        login.when(LoginHelper::getUserId).thenReturn(10L);
        MaSessionBo pinned = new MaSessionBo(); pinned.setId(1L); pinned.setPinned("2");
        MaSessionBo group = new MaSessionBo(); group.setId(1L); group.setGroupName("g".repeat(65));
        MaSessionBo empty = new MaSessionBo(); empty.setId(1L);
        for (MaSessionBo bo : java.util.List.of(pinned, group, empty)) {
            assertThrows(ServiceException.class, () -> service.updateByBo(bo));
        }
        verify(sessions, never()).update(isNull(), any());
    }

    @Test
    void ownerCanResolveOwnSession() {
        login.when(LoginHelper::getUserId).thenReturn(10L);
        assertEquals(10L, service.requireOwned(1L).getUserId());
    }

    @Test
    void missingSessionUsesSameAccessDeniedError() {
        assertThrows(ServiceException.class, () -> service.requireOwned(999L));
    }

    @Test
    void missingLoginCannotListOrCreateSessions() {
        login.when(LoginHelper::getUserId).thenReturn(null);
        assertThrows(ServiceException.class, () -> service.queryPageList(new MaSessionBo(), new PageQuery()));
        assertThrows(ServiceException.class, () -> service.insertByBo(new MaSessionBo()));
        verifyNoInteractions(sessions);
    }
}
