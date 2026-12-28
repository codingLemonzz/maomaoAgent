package org.dromara.multiagent.service.impl;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.multiagent.domain.*;
import org.dromara.multiagent.domain.bo.MaResourceAuthBo;
import org.dromara.multiagent.domain.vo.MaResourceAuthVo;
import org.dromara.multiagent.mapper.*;
import org.dromara.multiagent.service.IMaResourceAuthService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

/** 原子维护资源授权，资源类型与 ID 仅采用路径指定值。 */
@RequiredArgsConstructor
@Service
public class MaResourceAuthServiceImpl implements IMaResourceAuthService {
    private static final Set<String> VALID_SCOPES = Set.of("ALL", "DEPT", "ROLE", "PRIVATE");
    private final MaResourceAuthMapper authMapper;
    private final MaAgentMapper agentMapper;
    private final MaSkillMapper skillMapper;
    private final MaMcpServerMapper mcpMapper;
    private final MaModelMapper modelMapper;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void replaceAuth(String type, Long resourceId, List<MaResourceAuthBo> grants) {
        replaceAuth(type, resourceId, null, grants);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void replaceAuth(String type, Long resourceId, String scopeType, List<MaResourceAuthBo> grants) {
        boolean exists = resourceId != null && switch (type) {
            case "AGENT" -> agentMapper.selectById(resourceId) != null;
            case "SKILL" -> skillMapper.selectById(resourceId) != null;
            case "MCP" -> mcpMapper.selectById(resourceId) != null;
            case "MODEL" -> modelMapper.selectById(resourceId) != null;
            default -> false;
        };
        if (!exists) {
            throw new ServiceException("资源不存在或授权参数为空");
        }
        String normalizedScope = scopeType == null || scopeType.isBlank() ? null : scopeType.strip();
        if (normalizedScope != null) {
            if (!VALID_SCOPES.contains(normalizedScope)) {
                throw new ServiceException("不支持的可见范围类型");
            }
            updateScopeType(type, resourceId, normalizedScope);
        }
        if (normalizedScope == null || "DEPT".equals(normalizedScope) || "ROLE".equals(normalizedScope)) {
            if (grants == null) {
                throw new ServiceException("资源不存在或授权参数为空");
            }
            syncGrants(authMapper, type, resourceId, grants);
        }
    }

    /** 校验并原子替换指定资源的授权记录，可供资源编辑事务复用。 */
    public static void syncGrants(MaResourceAuthMapper authMapper, String type, Long resourceId, List<MaResourceAuthBo> grants) {
        if (grants == null) {
            return;
        }
        Set<String> unique = new HashSet<>();
        for (MaResourceAuthBo grant : grants) {
            if (grant == null || grant.getTargetType() == null || !Set.of("DEPT", "ROLE", "USER").contains(grant.getTargetType())
                || grant.getTargetId() == null || grant.getTargetId() <= 0
                || !unique.add(grant.getTargetType() + ":" + grant.getTargetId())) {
                throw new ServiceException("授权对象非法或重复");
            }
        }
        authMapper.delete(QueryBuilder.lambda(MaResourceAuth.class)
            .eq(MaResourceAuth::getResourceType, type).eq(MaResourceAuth::getResourceId, resourceId).build());
        for (MaResourceAuthBo grant : grants) {
            MaResourceAuth auth = new MaResourceAuth();
            auth.setResourceType(type);
            auth.setResourceId(resourceId);
            auth.setTargetType(grant.getTargetType());
            auth.setTargetId(grant.getTargetId());
            authMapper.insert(auth);
        }
    }

    private void updateScopeType(String type, Long resourceId, String scopeType) {
        switch (type) {
            case "AGENT" -> agentMapper.update(null, new LambdaUpdateWrapper<MaAgent>()
                .eq(MaAgent::getId, resourceId).set(MaAgent::getScopeType, scopeType));
            case "SKILL" -> skillMapper.update(null, new LambdaUpdateWrapper<MaSkill>()
                .eq(MaSkill::getId, resourceId).set(MaSkill::getScopeType, scopeType));
            case "MCP" -> mcpMapper.update(null, new LambdaUpdateWrapper<MaMcpServer>()
                .eq(MaMcpServer::getId, resourceId).set(MaMcpServer::getScopeType, scopeType));
            case "MODEL" -> modelMapper.update(null, new LambdaUpdateWrapper<MaModel>()
                .eq(MaModel::getId, resourceId).set(MaModel::getScopeType, scopeType));
            default -> throw new ServiceException("不支持的资源类型");
        }
    }

    @Override
    public List<MaResourceAuthVo> queryByResource(String type, Long resourceId) {
        return authMapper.selectVoList(QueryBuilder.lambda(MaResourceAuth.class)
            .eq(MaResourceAuth::getResourceType, type).eq(MaResourceAuth::getResourceId, resourceId)
            .orderByAsc(MaResourceAuth::getId).build());
    }
}
