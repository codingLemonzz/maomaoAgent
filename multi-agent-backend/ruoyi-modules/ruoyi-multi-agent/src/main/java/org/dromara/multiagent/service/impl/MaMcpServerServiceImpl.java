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
import org.dromara.multiagent.domain.bo.MaMcpServerBo;
import org.dromara.multiagent.domain.vo.MaMcpServerVo;
import org.dromara.multiagent.mapper.*;
import org.dromara.multiagent.service.IMaMcpServerService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.Collection;
import java.util.List;

/** MCP 服务 注册与引用完整性维护。 */
@RequiredArgsConstructor
@Service
public class MaMcpServerServiceImpl implements IMaMcpServerService {
    private final MaMcpServerMapper mcpMapper;
    private final MaAgentBindingMapper bindingMapper;
    private final MaResourceAuthMapper authMapper;

    @Override
    public MaMcpServerVo queryById(Long id) {
        return mcpMapper.selectVoById(id);
    }

    @Override
    public PageResult<MaMcpServerVo> queryPageList(MaMcpServerBo bo, PageQuery pageQuery) {
        Page<MaMcpServerVo> page = mcpMapper.selectVoPage(pageQuery.build(), buildQueryWrapper(bo));
        return PageResult.build(page.getRecords(), page.getTotal());
    }

    @Override
    public List<MaMcpServerVo> queryList(MaMcpServerBo bo) {
        return mcpMapper.selectVoList(buildQueryWrapper(bo));
    }

    private LambdaQueryWrapper<MaMcpServer> buildQueryWrapper(MaMcpServerBo bo) {
        return QueryBuilder.lambda(MaMcpServer.class)
            .likeIfText(MaMcpServer::getMcpName, bo.getMcpName())
            .eqIfText(MaMcpServer::getMcpCode, bo.getMcpCode())
            .eqIfText(MaMcpServer::getStatus, bo.getStatus())
            .eqIfText(MaMcpServer::getScopeType, bo.getScopeType())
            .orderByAsc(MaMcpServer::getId).build();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Boolean insertByBo(MaMcpServerBo bo) {
        MaMcpServer entity = MapstructUtils.convert(bo, MaMcpServer.class);
        entity.setId(null);
        validEntityBeforeSave(entity);
        boolean result = mcpMapper.insert(entity) > 0;
        if (result) {
            bo.setId(entity.getId());
            if (bo.getAuthGrants() != null && ("DEPT".equals(entity.getScopeType()) || "ROLE".equals(entity.getScopeType()))) {
                MaResourceAuthServiceImpl.syncGrants(authMapper, "MCP", entity.getId(), bo.getAuthGrants());
            }
        }
        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Boolean updateByBo(MaMcpServerBo bo) {
        if (bo.getId() == null || mcpMapper.selectById(bo.getId()) == null) {
            throw new ServiceException("资源不存在");
        }
        MaMcpServer entity = MapstructUtils.convert(bo, MaMcpServer.class);
        validEntityBeforeSave(entity);
        boolean updated = mcpMapper.updateById(entity) > 0;
        if (updated && bo.getAuthGrants() != null && ("DEPT".equals(entity.getScopeType()) || "ROLE".equals(entity.getScopeType()))) {
            MaResourceAuthServiceImpl.syncGrants(authMapper, "MCP", entity.getId(), bo.getAuthGrants());
        }
        return updated;
    }

    private void validEntityBeforeSave(MaMcpServer entity) {
        if (mcpMapper.exists(QueryBuilder.lambda(MaMcpServer.class)
            .eq(MaMcpServer::getMcpCode, entity.getMcpCode())
            .neIfPresent(MaMcpServer::getId, entity.getId()).build())) {
            throw new ServiceException("资源编码已存在");
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Boolean deleteWithValidByIds(Collection<Long> ids, Boolean isValid) {
        if (ids == null || ids.isEmpty()) {
            throw new ServiceException("主键不能为空");
        }
        if (bindingMapper.exists(QueryBuilder.lambda(MaAgentBinding.class)
            .eq(MaAgentBinding::getBindType, "MCP").in(MaAgentBinding::getTargetId, ids).build())) {
            throw new ServiceException("资源仍被 Agent 绑定，不能删除");
        }
        authMapper.delete(QueryBuilder.lambda(MaResourceAuth.class)
            .eq(MaResourceAuth::getResourceType, "MCP").in(MaResourceAuth::getResourceId, ids).build());
        return mcpMapper.deleteByIds(ids) > 0;
    }
}
