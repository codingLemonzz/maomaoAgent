package org.dromara.multiagent.controller;

import org.dromara.multiagent.domain.MaSkill;
import org.dromara.multiagent.domain.vo.InternalUserClaims;
import org.dromara.multiagent.service.*;
import org.junit.jupiter.api.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class MaInternalSkillControllerTest {
    private final InternalJwtService jwt = new InternalJwtService("test-internal-key-at-least-thirty-two-bytes", 300, JsonMapper.builder().build());
    private final ResourceAuthFilterService auth = mock(ResourceAuthFilterService.class);
    private final SkillPackageService packages = mock(SkillPackageService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new MaInternalSkillController(jwt, auth, packages)).build();
    private final String token = jwt.sign(new InternalUserClaims(10L, 100L, List.of(9L), "session", "trace"));
    private MaSkill skill;

    @BeforeEach
    void setup() {
        skill = new MaSkill(); skill.setId(1L); skill.setStatus("0"); skill.setSkillKey("test"); skill.setVersion("1.0.0");
        skill.setPackageStoragePath("private-package"); when(packages.requireSkill(1L, false)).thenReturn(skill);
    }

    @Test
    void invalidAndMissingTokenReturn401WithoutReadingResources() throws Exception {
        mvc.perform(get("/multiAgent/internal/skill/package/1").header("X-Internal-User-Token", "invalid")).andExpect(status().isUnauthorized());
        mvc.perform(get("/multiAgent/internal/skill/package/1")).andExpect(status().isUnauthorized());
        verifyNoInteractions(auth, packages);
    }

    @Test
    void revokedPermissionDisabledAndLegacySkillsReturn403() throws Exception {
        when(auth.resolveVisibleResourceIds("SKILL", 10L, 100L, List.of(9L))).thenReturn(Set.of());
        mvc.perform(get("/multiAgent/internal/skill/package/1").header("X-Internal-User-Token", token)).andExpect(status().isForbidden());
        when(auth.resolveVisibleResourceIds("SKILL", 10L, 100L, List.of(9L))).thenReturn(Set.of(1L));
        skill.setStatus("1");
        mvc.perform(get("/multiAgent/internal/skill/package/1").header("X-Internal-User-Token", token)).andExpect(status().isForbidden());
        skill.setStatus("0"); skill.setPackageStoragePath(null);
        mvc.perform(get("/multiAgent/internal/skill/package/1").header("X-Internal-User-Token", token)).andExpect(status().isForbidden());
        verify(packages, never()).exportPackage(any());
    }

    @Test
    void authorizedIdentityStreamsPrivateZipWithNoStore() throws Exception {
        byte[] bytes = new byte[]{'P','K',3,4};
        when(auth.resolveVisibleResourceIds("SKILL", 10L, 100L, List.of(9L))).thenReturn(Set.of(1L));
        when(packages.exportPackage(skill)).thenReturn(bytes);
        mvc.perform(get("/multiAgent/internal/skill/package/1").header("X-Internal-User-Token", token))
            .andExpect(status().isOk()).andExpect(content().contentType("application/zip"))
            .andExpect(header().string("Cache-Control", "no-store")).andExpect(content().bytes(bytes));
    }
}
