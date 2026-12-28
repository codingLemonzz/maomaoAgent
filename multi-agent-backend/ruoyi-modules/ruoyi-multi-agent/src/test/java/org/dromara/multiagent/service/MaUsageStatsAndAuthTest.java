package org.dromara.multiagent.service;

import org.dromara.multiagent.domain.MaAgent;
import org.dromara.multiagent.domain.MaAgentBinding;
import org.dromara.multiagent.domain.MaSkill;
import org.dromara.multiagent.domain.MaSession;
import org.dromara.multiagent.domain.bo.MaResourceAuthBo;
import org.dromara.multiagent.mapper.*;
import org.dromara.multiagent.service.impl.MaResourceAuthServiceImpl;
import org.dromara.multiagent.service.impl.MaUsageStatsServiceImpl;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class MaUsageStatsAndAuthTest {

    @Test
    void calculateCostShouldAccountForCacheAndOutputPricing() {
        BigDecimal cost = MaUsageStatsServiceImpl.calculateCost(
            1_000_000L, 500_000L, 400_000L,
            new BigDecimal("2.0000"), new BigDecimal("8.0000"), new BigDecimal("0.5000"));
        // billablePrompt = 600k * 2 = 1.2; cache = 400k * 0.5 = 0.2; completion = 500k * 8 = 4.0 -> total 5.4
        assertEquals(0, new BigDecimal("5.400000").compareTo(cost));
        assertEquals(BigDecimal.ZERO, MaUsageStatsServiceImpl.calculateCost(10_000L, 5_000L, 0L, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO));
    }

    @Test
    void chatResourceShouldGateWebFetchBySkillFlag() {
        ResourceAuthFilterService auth = mock(ResourceAuthFilterService.class);
        MaAgentMapper agentMapper = mock(MaAgentMapper.class);
        MaSkillMapper skillMapper = mock(MaSkillMapper.class);
        MaMcpServerMapper mcpMapper = mock(MaMcpServerMapper.class);
        MaAgentBindingMapper bindingMapper = mock(MaAgentBindingMapper.class);
        MaChatResourceService resourceService = new MaChatResourceService(auth, agentMapper, skillMapper, mcpMapper, bindingMapper);

        MaSession session = new MaSession();
        session.setId(10L);
        session.setUserId(100L);
        session.setMainAgentId(1L);

        MaAgent main = new MaAgent();
        main.setId(1L);
        main.setAgentCode("main");
        main.setAgentName("主脑");
        main.setAgentRole("MAIN");
        main.setAgentType("CONFIG");
        main.setStatus("0");

        MaSkill regularSkill = new MaSkill();
        regularSkill.setId(20L);
        regularSkill.setSkillKey("data-analysis");
        regularSkill.setSkillName("数据分析");
        regularSkill.setSkillMdContent("# da");
        regularSkill.setAllowWebFetch("0");
        regularSkill.setStatus("0");

        MaSkill webSkill = new MaSkill();
        webSkill.setId(21L);
        webSkill.setSkillKey("cn-web-search");
        webSkill.setSkillName("联网搜索");
        webSkill.setSkillMdContent("# ws");
        webSkill.setAllowWebFetch("1");
        webSkill.setStatus("0");

        MaAgentBinding b1 = new MaAgentBinding();
        b1.setAgentId(1L);
        b1.setBindType("SKILL");
        b1.setTargetId(20L);
        MaAgentBinding b2 = new MaAgentBinding();
        b2.setAgentId(1L);
        b2.setBindType("SKILL");
        b2.setTargetId(21L);

        when(auth.resolveVisibleResourceIds("AGENT", 100L, 10L, List.of(2L))).thenReturn(Set.of(1L));
        when(auth.resolveVisibleResourceIds("MCP", 100L, 10L, List.of(2L))).thenReturn(Set.of());
        when(agentMapper.selectById(1L)).thenReturn(main);
        when(agentMapper.selectList(any())).thenReturn(List.of());
        when(bindingMapper.selectList(any())).thenReturn(List.of(b1, b2));

        // Regular user only authorized for data-analysis -> webFetchAllowed must be false
        when(auth.resolveVisibleResourceIds("SKILL", 100L, 10L, List.of(2L))).thenReturn(Set.of(20L));
        when(skillMapper.selectList(any())).thenReturn(List.of(regularSkill));
        Map<String, Object> regularReq = resourceService.build(session, 100L, 10L, List.of(2L));
        assertEquals(Boolean.FALSE, regularReq.get("webFetchAllowed"));

        // Admin user authorized for cn-web-search -> webFetchAllowed must be true
        when(auth.resolveVisibleResourceIds("SKILL", 100L, 10L, List.of(2L))).thenReturn(Set.of(20L, 21L));
        when(skillMapper.selectList(any())).thenReturn(List.of(regularSkill, webSkill));
        Map<String, Object> adminReq = resourceService.build(session, 100L, 10L, List.of(2L));
        assertEquals(Boolean.TRUE, adminReq.get("webFetchAllowed"));
    }

    @Test
    void replaceAuthShouldAtomicallyUpdateScopeTypeAndGrants() {
        MaResourceAuthMapper authMapper = mock(MaResourceAuthMapper.class);
        MaAgentMapper agentMapper = mock(MaAgentMapper.class);
        MaSkillMapper skillMapper = mock(MaSkillMapper.class);
        MaMcpServerMapper mcpMapper = mock(MaMcpServerMapper.class);
        MaModelMapper modelMapper = mock(MaModelMapper.class);
        MaResourceAuthServiceImpl service = new MaResourceAuthServiceImpl(authMapper, agentMapper, skillMapper, mcpMapper, modelMapper);

        when(skillMapper.selectById(99L)).thenReturn(new MaSkill());
        MaResourceAuthBo grant = new MaResourceAuthBo();
        grant.setTargetType("ROLE");
        grant.setTargetId(1L);

        service.replaceAuth("SKILL", 99L, "ROLE", List.of(grant));

        verify(skillMapper, times(1)).update(isNull(), any());
        verify(authMapper, times(1)).delete(any());
        verify(authMapper, times(1)).insert(any(org.dromara.multiagent.domain.MaResourceAuth.class));
    }
}
