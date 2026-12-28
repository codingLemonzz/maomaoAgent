package org.dromara.multiagent.service.impl;

import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.multiagent.domain.*;
import org.dromara.multiagent.domain.bo.MaAgentBindingBo;
import org.dromara.multiagent.domain.vo.MaAgentBindingVo;
import org.dromara.multiagent.mapper.*;
import org.dromara.multiagent.service.IMaAgentBindingService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

/** 校验资源引用和子 Agent 环路后维护绑定。 */
@RequiredArgsConstructor
@Service
public class MaAgentBindingServiceImpl implements IMaAgentBindingService {
    private final MaAgentBindingMapper bindingMapper;
    private final MaAgentMapper agentMapper;
    private final MaSkillMapper skillMapper;
    private final MaMcpServerMapper mcpMapper;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void replaceBindings(Long agentId, List<MaAgentBindingBo> bindings) {
        if (agentId == null || agentMapper.selectById(agentId) == null || bindings == null) {
            throw new ServiceException("Agent 不存在或绑定参数为空");
        }
        Set<String> unique = new HashSet<>();
        for (MaAgentBindingBo binding : bindings) {
            if (binding == null || binding.getBindType() == null || binding.getTargetId() == null
                || !unique.add(binding.getBindType() + ":" + binding.getTargetId())) {
                throw new ServiceException("绑定非法或重复");
            }
            boolean exists = switch (binding.getBindType()) {
                case "SKILL" -> skillMapper.selectById(binding.getTargetId()) != null;
                case "MCP" -> mcpMapper.selectById(binding.getTargetId()) != null;
                case "SUBAGENT" -> {
                    MaAgent sub = agentMapper.selectById(binding.getTargetId());
                    yield sub != null && "SUB".equals(sub.getAgentRole()) && !agentId.equals(sub.getId());
                }
                default -> false;
            };
            if (!exists) {
                throw new ServiceException("绑定目标不存在或不是子 Agent");
            }
        }
        List<MaAgentBinding> edges = bindingMapper.selectList(QueryBuilder.lambda(MaAgentBinding.class)
            .eq(MaAgentBinding::getBindType, "SUBAGENT").ne(MaAgentBinding::getAgentId, agentId).build());
        Map<Long, List<Long>> graph = new HashMap<>();
        edges.forEach(edge -> graph.computeIfAbsent(edge.getAgentId(), key -> new ArrayList<>()).add(edge.getTargetId()));
        Deque<Long> queue = new ArrayDeque<>();
        bindings.stream().filter(b -> "SUBAGENT".equals(b.getBindType())).forEach(b -> queue.add(b.getTargetId()));
        Set<Long> visited = new HashSet<>();
        while (!queue.isEmpty()) {
            Long id = queue.removeFirst();
            if (agentId.equals(id)) {
                throw new ServiceException("子 Agent 绑定不能形成循环");
            }
            if (visited.add(id)) {
                queue.addAll(graph.getOrDefault(id, List.of()));
            }
        }
        bindingMapper.delete(QueryBuilder.lambda(MaAgentBinding.class).eq(MaAgentBinding::getAgentId, agentId).build());
        for (MaAgentBindingBo binding : bindings) {
            MaAgentBinding entity = new MaAgentBinding();
            entity.setAgentId(agentId);
            entity.setBindType(binding.getBindType());
            entity.setTargetId(binding.getTargetId());
            bindingMapper.insert(entity);
        }
    }

    @Override
    public List<MaAgentBindingVo> queryByAgent(Long agentId) {
        return bindingMapper.selectVoList(QueryBuilder.lambda(MaAgentBinding.class)
            .eq(MaAgentBinding::getAgentId, agentId).orderByAsc(MaAgentBinding::getId).build());
    }
}
