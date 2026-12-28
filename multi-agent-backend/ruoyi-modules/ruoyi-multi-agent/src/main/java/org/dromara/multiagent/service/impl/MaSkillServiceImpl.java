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
import org.dromara.multiagent.domain.bo.MaSkillBo;
import org.dromara.multiagent.domain.vo.MaSkillVo;
import org.dromara.multiagent.mapper.*;
import org.dromara.multiagent.service.IMaResourceVersionService;
import org.dromara.multiagent.service.IMaSkillService;
import org.dromara.multiagent.service.SkillPackageService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.Collection;
import java.util.List;

/** Skill 注册与引用完整性维护。 */
@RequiredArgsConstructor
@Service
public class MaSkillServiceImpl implements IMaSkillService {
    private final MaSkillMapper skillMapper;
    private final MaAgentBindingMapper bindingMapper;
    private final MaResourceAuthMapper authMapper;
    private final SkillPackageService packageService;

    @Autowired(required = false)
    private IMaResourceVersionService resourceVersionService;

    @Override
    public MaSkillVo queryById(Long id) {
        return skillMapper.selectVoById(id);
    }

    @Override
    public PageResult<MaSkillVo> queryPageList(MaSkillBo bo, PageQuery pageQuery) {
        Page<MaSkillVo> page = skillMapper.selectVoPage(pageQuery.build(), buildQueryWrapper(bo));
        return PageResult.build(page.getRecords(), page.getTotal());
    }

    @Override
    public List<MaSkillVo> queryList(MaSkillBo bo) {
        return skillMapper.selectVoList(buildQueryWrapper(bo));
    }

    private LambdaQueryWrapper<MaSkill> buildQueryWrapper(MaSkillBo bo) {
        return QueryBuilder.lambda(MaSkill.class)
            .likeIfText(MaSkill::getSkillName, bo.getSkillName())
            .eqIfText(MaSkill::getSkillKey, bo.getSkillKey())
            .eqIfText(MaSkill::getStatus, bo.getStatus())
            .eqIfText(MaSkill::getScopeType, bo.getScopeType())
            .orderByAsc(MaSkill::getId).build();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Boolean insertByBo(MaSkillBo bo) {
        MaSkill entity = MapstructUtils.convert(bo, MaSkill.class);
        entity.setId(null);
        if (entity.getAllowWebFetch() == null || entity.getAllowWebFetch().isBlank()) {
            entity.setAllowWebFetch("0");
        }
        validEntityBeforeSave(entity);
        boolean result = skillMapper.insert(entity) > 0;
        if (result) {
            bo.setId(entity.getId());
            if (bo.getAuthGrants() != null && ("DEPT".equals(entity.getScopeType()) || "ROLE".equals(entity.getScopeType()))) {
                MaResourceAuthServiceImpl.syncGrants(authMapper, "SKILL", entity.getId(), bo.getAuthGrants());
            }
            if (resourceVersionService != null) {
                resourceVersionService.recordSkillSnapshot(entity, "初始创建");
            }
        }
        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Boolean updateByBo(MaSkillBo bo) {
        if (bo.getId() == null) {
            throw new ServiceException("资源不存在");
        }
        MaSkill existing = packageService.requireSkill(bo.getId(), true);
        MaSkill entity = MapstructUtils.convert(bo, MaSkill.class);
        validEntityBeforeSave(entity);
        packageService.synchronizeMarkdown(existing, entity);
        if (skillMapper.updateById(entity) != 1) { throw new ServiceException("技能更新失败"); }
        if (bo.getAuthGrants() != null && ("DEPT".equals(entity.getScopeType()) || "ROLE".equals(entity.getScopeType()))) {
            MaResourceAuthServiceImpl.syncGrants(authMapper, "SKILL", entity.getId(), bo.getAuthGrants());
        }
        if (resourceVersionService != null) {
            MaSkill latest = skillMapper.selectById(entity.getId());
            if (latest != null) {
                resourceVersionService.recordSkillSnapshot(latest, "后台更新技能");
            }
        }
        return true;
    }

    private void validEntityBeforeSave(MaSkill entity) {
        if (skillMapper.exists(QueryBuilder.lambda(MaSkill.class)
            .eq(MaSkill::getSkillKey, entity.getSkillKey())
            .neIfPresent(MaSkill::getId, entity.getId()).build())) {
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
            .eq(MaAgentBinding::getBindType, "SKILL").in(MaAgentBinding::getTargetId, ids).build())) {
            throw new ServiceException("资源仍被 Agent 绑定，不能删除");
        }
        authMapper.delete(QueryBuilder.lambda(MaResourceAuth.class)
            .eq(MaResourceAuth::getResourceType, "SKILL").in(MaResourceAuth::getResourceId, ids).build());
        return skillMapper.deleteByIds(ids) > 0;
    }
}
