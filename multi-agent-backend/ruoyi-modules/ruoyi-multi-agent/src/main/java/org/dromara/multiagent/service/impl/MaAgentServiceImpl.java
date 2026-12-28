package org.dromara.multiagent.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.MapstructUtils;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.multiagent.domain.*;
import org.dromara.multiagent.domain.bo.MaAgentBo;
import org.dromara.multiagent.domain.vo.MaAgentVo;
import org.dromara.multiagent.mapper.*;
import org.dromara.multiagent.service.IMaAgentService;
import org.dromara.multiagent.service.IMaResourceVersionService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.Collection;
import java.util.List;

/** Agent 注册与引用完整性维护。 */
@RequiredArgsConstructor
@Service
public class MaAgentServiceImpl implements IMaAgentService {
    private final MaAgentMapper agentMapper;
    private final MaAgentBindingMapper bindingMapper;
    private final MaResourceAuthMapper authMapper;
    private final MaSessionMapper sessionMapper;

    @Autowired(required = false)
    private IMaResourceVersionService resourceVersionService;
    @Autowired(required = false)
    private MaAgentPublishMapper publishMapper;

    @Override
    public MaAgentVo queryById(Long id) {
        return agentMapper.selectVoById(id);
    }

    @Override
    public PageResult<MaAgentVo> queryPageList(MaAgentBo bo, PageQuery pageQuery) {
        Page<MaAgentVo> page = agentMapper.selectVoPage(pageQuery.build(), buildQueryWrapper(bo));
        if (publishMapper != null && !page.getRecords().isEmpty()) {
            var rows = publishMapper.selectList(new LambdaQueryWrapper<MaAgentPublish>()
                .select(MaAgentPublish::getAgentId, MaAgentPublish::getEnabled, MaAgentPublish::getProtocols)
                .in(MaAgentPublish::getAgentId, page.getRecords().stream().map(MaAgentVo::getId).toList()));
            var byId = new java.util.HashMap<Long, MaAgentPublish>();
            rows.forEach(r -> byId.put(r.getAgentId(), r));
            for (var agent : page.getRecords()) {
                var row = byId.get(agent.getId());
                agent.setPublishEnabled(row == null ? "0" : row.getEnabled());
                agent.setPublishProtocols(row == null || row.getProtocols().isBlank() ? List.of() : List.of(row.getProtocols().split(",")));
            }
        }
        return PageResult.build(page.getRecords(), page.getTotal());
    }

    @Override
    public List<MaAgentVo> queryList(MaAgentBo bo) {
        return agentMapper.selectVoList(buildQueryWrapper(bo));
    }

    private LambdaQueryWrapper<MaAgent> buildQueryWrapper(MaAgentBo bo) {
        return QueryBuilder.lambda(MaAgent.class)
            .likeIfText(MaAgent::getAgentName, bo.getAgentName())
            .eqIfText(MaAgent::getAgentCode, bo.getAgentCode())
            .eqIfText(MaAgent::getStatus, bo.getStatus())
            .eqIfText(MaAgent::getScopeType, bo.getScopeType())
            .eqIfText(MaAgent::getAgentRole, bo.getAgentRole())
            .eqIfText(MaAgent::getAgentType, bo.getAgentType())
            .orderByAsc(MaAgent::getId).build();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Boolean insertByBo(MaAgentBo bo) {
        MaAgent entity = MapstructUtils.convert(bo, MaAgent.class);
        entity.setId(null);
        validEntityBeforeSave(entity);
        boolean result = agentMapper.insert(entity) > 0;
        if (result) {
            bo.setId(entity.getId());
            if (bo.getAuthGrants() != null && ("DEPT".equals(entity.getScopeType()) || "ROLE".equals(entity.getScopeType()))) {
                MaResourceAuthServiceImpl.syncGrants(authMapper, "AGENT", entity.getId(), bo.getAuthGrants());
            }
            if (resourceVersionService != null) {
                resourceVersionService.recordAgentSnapshot(entity, "初始创建");
            }
        }
        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Boolean updateByBo(MaAgentBo bo) {
        if (bo.getId() == null || agentMapper.selectById(bo.getId()) == null) {
            throw new ServiceException("资源不存在");
        }
        MaAgent entity = MapstructUtils.convert(bo, MaAgent.class);
        validEntityBeforeSave(entity);
        boolean updated = agentMapper.updateById(entity) > 0;
        if (updated && bo.getAuthGrants() != null && ("DEPT".equals(entity.getScopeType()) || "ROLE".equals(entity.getScopeType()))) {
            MaResourceAuthServiceImpl.syncGrants(authMapper, "AGENT", entity.getId(), bo.getAuthGrants());
        }
        if (updated && resourceVersionService != null) {
            MaAgent latest = agentMapper.selectById(entity.getId());
            if (latest != null) {
                resourceVersionService.recordAgentSnapshot(latest, "后台更新配置");
            }
        }
        return updated;
    }

    private void validEntityBeforeSave(MaAgent entity) {
        if (agentMapper.exists(QueryBuilder.lambda(MaAgent.class)
            .eq(MaAgent::getAgentCode, entity.getAgentCode())
            .neIfPresent(MaAgent::getId, entity.getId()).build())) {
            throw new ServiceException("资源编码已存在");
        }
        if ("EXTERNAL".equals(entity.getAgentType())) {
            if (entity.getEndpointUrl() == null || entity.getEndpointUrl().isBlank()) {
                throw new ServiceException("外部 Agent 必须配置服务地址");
            }
            if (entity.getProtocol() == null || "NATIVE".equals(entity.getProtocol())) {
                throw new ServiceException("外部 Agent 必须选择 A2A、MCP 或 HTTP_SSE 协议");
            }
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Boolean deleteWithValidByIds(Collection<Long> ids, Boolean isValid) {
        if (ids == null || ids.isEmpty()) {
            throw new ServiceException("主键不能为空");
        }
        if (bindingMapper.exists(QueryBuilder.lambda(MaAgentBinding.class)
            .eq(MaAgentBinding::getBindType, "SUBAGENT").in(MaAgentBinding::getTargetId, ids).build())) {
            throw new ServiceException("资源仍被 Agent 绑定，不能删除");
        }
        if (sessionMapper.exists(QueryBuilder.lambda(MaSession.class).in(MaSession::getMainAgentId, ids).build())) {
            throw new ServiceException("Agent 仍被会话引用，不能删除");
        }
        bindingMapper.delete(QueryBuilder.lambda(MaAgentBinding.class).in(MaAgentBinding::getAgentId, ids).build());
        authMapper.delete(QueryBuilder.lambda(MaResourceAuth.class)
            .eq(MaResourceAuth::getResourceType, "AGENT").in(MaResourceAuth::getResourceId, ids).build());
        return agentMapper.deleteByIds(ids) > 0;
    }
}
