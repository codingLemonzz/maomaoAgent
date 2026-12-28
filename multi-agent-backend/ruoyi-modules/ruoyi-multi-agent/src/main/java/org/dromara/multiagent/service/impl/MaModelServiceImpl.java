package org.dromara.multiagent.service.impl;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.MapstructUtils;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.multiagent.domain.MaAgent;
import org.dromara.multiagent.domain.MaModel;
import org.dromara.multiagent.domain.MaResourceAuth;
import org.dromara.multiagent.domain.bo.MaModelBo;
import org.dromara.multiagent.domain.vo.MaModelOptionVo;
import org.dromara.multiagent.domain.vo.MaModelVo;
import org.dromara.multiagent.mapper.MaAgentMapper;
import org.dromara.multiagent.mapper.MaModelMapper;
import org.dromara.multiagent.mapper.MaResourceAuthMapper;
import org.dromara.multiagent.service.IMaModelService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;

/** 模型配置及授权维护。 */
@RequiredArgsConstructor
@Service
public class MaModelServiceImpl implements IMaModelService {
    private final MaModelMapper modelMapper;
    private final MaResourceAuthMapper authMapper;
    @Autowired(required = false)
    private MaAgentMapper agentMapper;

    @Override
    public MaModelVo queryById(Long id) {
        MaModel model = modelMapper.selectById(id);
        return model == null ? null : toVo(model);
    }

    @Override
    public PageResult<MaModelVo> queryPageList(MaModelBo bo, PageQuery pageQuery) {
        Page<MaModel> page = pageQuery.build();
        page.orders().clear();
        modelMapper.selectPage(page, QueryBuilder.lambda(MaModel.class)
            .likeIfText(MaModel::getModelName, bo.getModelName())
            .likeIfText(MaModel::getModelCode, bo.getModelCode())
            .eqIfText(MaModel::getProvider, bo.getProvider())
            .eqIfText(MaModel::getScopeType, bo.getScopeType())
            .eqIfText(MaModel::getStatus, bo.getStatus())
            .orderByAsc(MaModel::getSortOrder).orderByAsc(MaModel::getId).build());
        return PageResult.build(page.getRecords().stream().map(this::toVo).toList(), page.getTotal());
    }

    private MaModelVo toVo(MaModel model) {
        MaModelVo vo = MapstructUtils.convert(model, MaModelVo.class);
        vo.setHasApiKey(StringUtils.isNotBlank(model.getApiKeyEnc()));
        return vo;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Boolean insertByBo(MaModelBo bo) {
        MaModel entity = MapstructUtils.convert(bo, MaModel.class);
        entity.setId(null);
        entity.setProvider(StringUtils.blankToDefault(entity.getProvider(), "openai-compatible"));
        entity.setContextWindow(entity.getContextWindow() == null ? 131072 : entity.getContextWindow());
        entity.setInputPricePerMillion(entity.getInputPricePerMillion() == null ? BigDecimal.ZERO : entity.getInputPricePerMillion());
        entity.setOutputPricePerMillion(entity.getOutputPricePerMillion() == null ? BigDecimal.ZERO : entity.getOutputPricePerMillion());
        entity.setCacheReadPricePerMillion(entity.getCacheReadPricePerMillion() == null ? BigDecimal.ZERO : entity.getCacheReadPricePerMillion());
        entity.setCurrency(StringUtils.blankToDefault(entity.getCurrency(), "CNY"));
        entity.setSortOrder(entity.getSortOrder() == null ? 0 : entity.getSortOrder());
        entity.setIsDefault(StringUtils.blankToDefault(entity.getIsDefault(), "0"));
        entity.setScopeType(StringUtils.blankToDefault(entity.getScopeType(), "ALL"));
        entity.setStatus(StringUtils.blankToDefault(entity.getStatus(), "0"));
        validEntityBeforeSave(entity);
        boolean result = modelMapper.insert(entity) > 0;
        if (result) {
            bo.setId(entity.getId());
            if (bo.getAuthGrants() != null && ("DEPT".equals(entity.getScopeType()) || "ROLE".equals(entity.getScopeType()))) {
                MaResourceAuthServiceImpl.syncGrants(authMapper, "MODEL", entity.getId(), bo.getAuthGrants());
            }
        }
        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Boolean updateByBo(MaModelBo bo) {
        MaModel existing = bo.getId() == null ? null : modelMapper.selectById(bo.getId());
        if (existing == null) {
            throw new ServiceException("模型不存在");
        }
        String oldModelCode = existing.getModelCode();
        MaModel entity = MapstructUtils.convert(bo, MaModel.class);
        boolean clearKey = Boolean.TRUE.equals(bo.getClearApiKey());
        if (clearKey) {
            entity.setApiKeyEnc(null);
        }
        validEntityBeforeSave(entity);
        // 普通空值由 MyBatis 跳过，不回写旧密钥。显式清空才执行 SET api_key_enc = NULL。
        boolean updated = modelMapper.update(entity, new LambdaUpdateWrapper<MaModel>()
            .eq(MaModel::getId, entity.getId()).set(clearKey, MaModel::getApiKeyEnc, null)) > 0;
        if (updated && agentMapper != null && StringUtils.isNotBlank(oldModelCode)
            && StringUtils.isNotBlank(entity.getModelCode()) && !oldModelCode.equals(entity.getModelCode())) {
            agentMapper.update(null, new LambdaUpdateWrapper<MaAgent>()
                .eq(MaAgent::getModelName, oldModelCode)
                .set(MaAgent::getModelName, entity.getModelCode()));
        }
        if (updated && bo.getAuthGrants() != null && ("DEPT".equals(entity.getScopeType()) || "ROLE".equals(entity.getScopeType()))) {
            MaResourceAuthServiceImpl.syncGrants(authMapper, "MODEL", entity.getId(), bo.getAuthGrants());
        }
        return updated;
    }

    private void validEntityBeforeSave(MaModel entity) {
        if (entity.getModelCode() != null) {
            Long existing = modelMapper.selectIdByCodeIncludingDeleted(entity.getModelCode());
            if (existing != null && !existing.equals(entity.getId())) {
                throw new ServiceException("模型编码已存在");
            }
        }
        if (StringUtils.isBlank(entity.getApiKeyEnc())) {
            entity.setApiKeyEnc(null);
        }
        if (entity.getBaseUrl() != null) {
            entity.setBaseUrl(entity.getBaseUrl().strip());
        }
        if ("1".equals(entity.getIsDefault())) {
            modelMapper.update(null, new LambdaUpdateWrapper<MaModel>()
                .eq(MaModel::getIsDefault, "1").ne(entity.getId() != null, MaModel::getId, entity.getId())
                .set(MaModel::getIsDefault, "0"));
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Boolean deleteWithValidByIds(Collection<Long> ids, Boolean isValid) {
        if (ids == null || ids.isEmpty()) {
            throw new ServiceException("主键不能为空");
        }
        authMapper.delete(QueryBuilder.lambda(MaResourceAuth.class)
            .eq(MaResourceAuth::getResourceType, "MODEL").in(MaResourceAuth::getResourceId, ids).build());
        return modelMapper.deleteByIds(ids) > 0;
    }

    @Override
    public List<MaModelOptionVo> listOptions() {
        return modelMapper.selectList(QueryBuilder.lambda(MaModel.class)
            .select(MaModel::getId, MaModel::getModelCode, MaModel::getModelName, MaModel::getProvider,
                MaModel::getContextWindow, MaModel::getIsDefault)
            .eq(MaModel::getStatus, "0").orderByDesc(MaModel::getIsDefault)
            .orderByAsc(MaModel::getSortOrder).orderByAsc(MaModel::getId).build())
            .stream().map(MaModelOptionVo::new).toList();
    }
}
