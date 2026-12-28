package org.dromara.multiagent.service;

import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.multiagent.domain.*;
import org.dromara.multiagent.domain.vo.MaAgentVo;
import org.dromara.multiagent.domain.vo.MaModelOptionVo;
import org.dromara.multiagent.domain.vo.MaSessionCapabilitiesVo;
import org.dromara.multiagent.domain.vo.MaSkillCapabilityVo;
import org.dromara.multiagent.domain.vo.MaSubagentCapabilityVo;
import org.dromara.multiagent.mapper.*;
import org.dromara.system.api.model.LoginUser;
import org.springframework.stereotype.Service;

import java.util.*;

/** 按资源范围及显式授权裁剪员工可见资源，未知范围拒绝访问。 */
@RequiredArgsConstructor
@Service
public class ResourceAuthFilterService {
    private final MaAgentMapper agentMapper;
    private final MaSkillMapper skillMapper;
    private final MaMcpServerMapper mcpMapper;
    private final MaResourceAuthMapper authMapper;
    private final MaModelMapper modelMapper;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private MaDefaultMainAgentService defaults;

    /** 解析某类资源的可见 ID；PRIVATE 始终仅创建人可见。 */
    public Set<Long> resolveVisibleResourceIds(String resourceType, Long userId, Long deptId, Collection<Long> roleIds) {
        if (userId == null) {
            throw new ServiceException("登录用户不能为空");
        }
        Map<Long, String> scopes = new HashMap<>();
        Map<Long, Long> creators = new HashMap<>();
        switch (resourceType) {
            case "AGENT" -> agentMapper.selectList(QueryBuilder.lambda(MaAgent.class)
                .select(MaAgent::getId, MaAgent::getScopeType, MaAgent::getCreateBy)
                .eq(MaAgent::getStatus, "0").build()).forEach(r -> {
                    scopes.put(r.getId(), r.getScopeType());
                    creators.put(r.getId(), r.getCreateBy());
                });
            case "SKILL" -> skillMapper.selectList(QueryBuilder.lambda(MaSkill.class)
                .select(MaSkill::getId, MaSkill::getScopeType, MaSkill::getCreateBy)
                .eq(MaSkill::getStatus, "0").build()).forEach(r -> {
                    scopes.put(r.getId(), r.getScopeType());
                    creators.put(r.getId(), r.getCreateBy());
                });
            case "MCP" -> mcpMapper.selectList(QueryBuilder.lambda(MaMcpServer.class)
                .select(MaMcpServer::getId, MaMcpServer::getScopeType, MaMcpServer::getCreateBy)
                .eq(MaMcpServer::getStatus, "0").build()).forEach(r -> {
                    scopes.put(r.getId(), r.getScopeType());
                    creators.put(r.getId(), r.getCreateBy());
                });
            case "MODEL" -> modelMapper.selectList(QueryBuilder.lambda(MaModel.class)
                .select(MaModel::getId, MaModel::getScopeType, MaModel::getCreateBy)
                .eq(MaModel::getStatus, "0").build()).forEach(r -> {
                    scopes.put(r.getId(), r.getScopeType());
                    creators.put(r.getId(), r.getCreateBy());
                });
            default -> throw new ServiceException("不支持的资源类型");
        }
        if (scopes.isEmpty()) {
            return Set.of();
        }
        Set<Long> roles = roleIds == null ? Set.of() : new HashSet<>(roleIds);
        List<MaResourceAuth> grants = authMapper.selectList(QueryBuilder.lambda(MaResourceAuth.class)
            .eq(MaResourceAuth::getResourceType, resourceType).in(MaResourceAuth::getResourceId, scopes.keySet()).build());
        Set<Long> visible = new HashSet<>();
        scopes.forEach((id, scope) -> {
            if ("ALL".equals(scope) || ("PRIVATE".equals(scope) && userId.equals(creators.get(id)))) {
                visible.add(id);
            }
        });
        for (MaResourceAuth grant : grants) {
            String scope = scopes.get(grant.getResourceId());
            if (!"DEPT".equals(scope) && !"ROLE".equals(scope)) {
                continue;
            }
            boolean matches = "USER".equals(grant.getTargetType()) && userId.equals(grant.getTargetId());
            matches |= "DEPT".equals(scope) && "DEPT".equals(grant.getTargetType())
                && deptId != null && deptId.equals(grant.getTargetId());
            matches |= "ROLE".equals(scope) && "ROLE".equals(grant.getTargetType()) && roles.contains(grant.getTargetId());
            if (matches) {
                visible.add(grant.getResourceId());
            }
        }
        return Set.copyOf(visible);
    }

    /** 返回当前员工可用于新会话的主脑。 */
    public List<MaAgentVo> availableMain() {
        LoginUser user = LoginHelper.getLoginUser();
        if (user == null) {
            throw new ServiceException("请先登录");
        }
        List<Long> roles = user.getRoles() == null ? List.of() : user.getRoles().stream().map(r -> r.getRoleId()).toList();
        Set<Long> ids = resolveVisibleResourceIds("AGENT", LoginHelper.getUserId(), user.getDeptId(), roles);
        if (ids.isEmpty()) {
            return List.of();
        }
        var mains = agentMapper.selectVoList(QueryBuilder.lambda(MaAgent.class)
            .in(MaAgent::getId, ids).eq(MaAgent::getAgentRole, "MAIN").eq(MaAgent::getStatus, "0")
            .orderByAsc(MaAgent::getId).build());
        if (mains.isEmpty()) { return mains; }
        Long id = defaults == null ? mains.getFirst().getId()
            : defaults.resolveDefaultMainAgentId(LoginHelper.getUserId(), user.getDeptId(), roles, mains);
        mains.forEach(a -> a.setIsDefault(a.getId().equals(id)));
        return mains.stream().sorted(Comparator.comparing(MaAgentVo::getIsDefault).reversed()).toList();
    }

    /** 根据当前员工四级授权返回自动补全字段，不返回任何密钥或技能正文。 */
    public MaSessionCapabilitiesVo capabilities() {
        LoginUser user = LoginHelper.getLoginUser();
        Long userId = LoginHelper.getUserId();
        if (user == null || userId == null) { throw new ServiceException("请先登录"); }
        List<Long> roles = user.getRoles() == null ? List.of() : user.getRoles().stream().map(r -> r.getRoleId()).toList();
        Set<Long> skillIds = resolveVisibleResourceIds("SKILL", userId, user.getDeptId(), roles);
        Set<Long> agentIds = resolveVisibleResourceIds("AGENT", userId, user.getDeptId(), roles);
        List<MaSkillCapabilityVo> skills = skillIds.isEmpty() ? List.of() : skillMapper.selectList(QueryBuilder.lambda(MaSkill.class)
            .select(MaSkill::getId, MaSkill::getSkillKey, MaSkill::getSkillName, MaSkill::getDescription)
            .in(MaSkill::getId, skillIds).eq(MaSkill::getStatus, "0").orderByAsc(MaSkill::getId).build()).stream()
            .map(skill -> new MaSkillCapabilityVo(skill.getId(), skill.getSkillKey(), skill.getSkillName(), skill.getDescription())).toList();
        List<MaSubagentCapabilityVo> subagents = agentIds.isEmpty() ? List.of() : agentMapper.selectList(QueryBuilder.lambda(MaAgent.class)
            .select(MaAgent::getId, MaAgent::getAgentCode, MaAgent::getAgentName, MaAgent::getAgentType, MaAgent::getProtocol, MaAgent::getDescription)
            .in(MaAgent::getId, agentIds).eq(MaAgent::getAgentRole, "SUB").eq(MaAgent::getStatus, "0").orderByAsc(MaAgent::getId).build()).stream()
            .map(agent -> new MaSubagentCapabilityVo(agent.getId(), agent.getAgentCode(), agent.getAgentName(),
                agent.getAgentType(), agent.getProtocol(), agent.getDescription())).toList();
        List<MaModelOptionVo> modelItems = visibleModels(userId, user.getDeptId(), roles).stream()
            .map(MaModelOptionVo::new).toList();
        return new MaSessionCapabilitiesVo(skills, subagents, modelItems.stream().map(MaModelOptionVo::modelCode).toList(), modelItems);
    }

    /** 按默认优先、显示顺序及主键返回当前员工可用的模型。 */
    public List<MaModel> visibleModels(Long userId, Long deptId, Collection<Long> roleIds) {
        Set<Long> ids = resolveVisibleResourceIds("MODEL", userId, deptId, roleIds);
        if (ids.isEmpty()) {
            return List.of();
        }
        return modelMapper.selectList(QueryBuilder.lambda(MaModel.class)
            .in(MaModel::getId, ids).eq(MaModel::getStatus, "0")
            .orderByDesc(MaModel::getIsDefault).orderByAsc(MaModel::getSortOrder).orderByAsc(MaModel::getId).build());
    }

    /** 显式选型必须命中授权。未指定时仅在授权范围内依次尝试主脑配置和首选模型。 */
    public MaModel resolveAuthorizedModel(String requestedModelCode, String fallbackAgentModelCode,
                                          Long userId, Long deptId, Collection<Long> roleIds) {
        List<MaModel> allowed = visibleModels(userId, deptId, roleIds);
        if (requestedModelCode != null && !requestedModelCode.isBlank()) {
            if (requestedModelCode.length() > 100) {
                throw new ServiceException("所选模型未授权或不可用");
            }
            String code = requestedModelCode.strip();
            return allowed.stream().filter(model -> code.equals(model.getModelCode())).findFirst()
                .orElseThrow(() -> new ServiceException("所选模型未授权或不可用"));
        }
        if (allowed.isEmpty()) {
            throw new ServiceException("当前账号暂无可用模型，请联系管理员授权");
        }
        String fallback = fallbackAgentModelCode == null ? null : fallbackAgentModelCode.strip();
        return allowed.stream().filter(model -> model.getModelCode().equals(fallback)).findFirst().orElse(allowed.getFirst());
    }
}
