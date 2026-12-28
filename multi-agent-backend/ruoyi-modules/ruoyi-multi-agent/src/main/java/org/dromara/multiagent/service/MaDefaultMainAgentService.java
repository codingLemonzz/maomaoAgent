package org.dromara.multiagent.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.multiagent.domain.*;
import org.dromara.multiagent.domain.bo.MaDefaultMainAgentBo;
import org.dromara.multiagent.domain.vo.*;
import org.dromara.multiagent.mapper.*;
import org.dromara.system.api.*;
import org.dromara.system.api.domain.UserDTO;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

@Service
@RequiredArgsConstructor
public class MaDefaultMainAgentService {
    private final MaDefaultMainAgentMapper rules;
    private final MaAgentMapper agents;
    private final MaResourceAuthMapper grants;
    private final ObjectProvider<UserService> users;
    private final ObjectProvider<DeptService> departments;
    private final ObjectProvider<RoleService> roles;

    public List<MaDefaultMainAgentVo> listRules(String targetType) {
        var rows = rules.selectList(new LambdaQueryWrapper<MaDefaultMainAgent>()
            .eq(targetType != null && !targetType.isBlank(), MaDefaultMainAgent::getTargetType, targetType)
            .orderByAsc(MaDefaultMainAgent::getPriority).orderByDesc(MaDefaultMainAgent::getId));
        if (rows.isEmpty()) { return List.of(); }
        var ids = rows.stream().map(MaDefaultMainAgent::getAgentId).distinct().toList();
        Map<Long, MaAgent> byId = new HashMap<>();
        agents.selectByIds(ids).forEach(a -> byId.put(a.getId(), a));
        var auth = grants.selectList(new LambdaQueryWrapper<MaResourceAuth>()
            .eq(MaResourceAuth::getResourceType, "AGENT").in(MaResourceAuth::getResourceId, ids));
        Map<String, List<Long>> targets = new HashMap<>();
        rows.forEach(r -> targets.computeIfAbsent(r.getTargetType(), k -> new ArrayList<>()).add(r.getTargetId()));
        Map<Long, UserDTO> accounts = new HashMap<>();
        if (targets.containsKey("USER") && users.getIfAvailable() != null) {
            users.getObject().selectListByIds(targets.get("USER")).forEach(u -> accounts.put(u.getUserId(), u));
        }
        Map<Long, String> roleNames = targets.containsKey("ROLE") && roles.getIfAvailable() != null
            ? roles.getObject().selectRoleNamesByIds(targets.get("ROLE")) : Map.of();
        Map<Long, String> deptNames = targets.containsKey("DEPT") && departments.getIfAvailable() != null
            ? departments.getObject().selectDeptNamesByIds(targets.get("DEPT")) : Map.of();
        return rows.stream().map(row -> {
            var vo = new MaDefaultMainAgentVo();
            BeanUtils.copyProperties(row, vo);
            Long id = row.getTargetId();
            String type = row.getTargetType();
            UserDTO user = "USER".equals(type) ? accounts.get(id) : null;
            vo.setTargetName(switch (type) {
                case "USER" -> user == null ? "用户 #" + id : user.getNickName() + " (" + user.getUserName() + ")";
                case "ROLE" -> roleNames.getOrDefault(id, "角色 #" + id);
                case "DEPT" -> deptNames.getOrDefault(id, "部门 #" + id);
                default -> "全局默认";
            });
            MaAgent a = byId.get(row.getAgentId());
            if (a == null) {
                vo.setVisibleWarning("主脑不存在");
                return vo;
            }
            vo.setAgentName(a.getAgentName());
            vo.setAgentCode(a.getAgentCode());
            String scope = a.getScopeType();
            if (!"0".equals(a.getStatus())) {
                vo.setVisibleWarning("主脑已停用");
            } else if (!"MAIN".equals(a.getAgentRole())) {
                vo.setVisibleWarning("该 Agent 已不是主脑");
            } else if ("PRIVATE".equals(scope)) {
                if (!"USER".equals(type) || !id.equals(a.getCreateBy())) {
                    vo.setVisibleWarning("私有主脑仅创建人可见");
                }
            } else if (!"ALL".equals(scope)) {
                var userRoles = user != null && "ROLE".equals(scope) ? rules.activeRoleIds(id) : List.of();
                boolean allowed = auth.stream().filter(g -> a.getId().equals(g.getResourceId())).anyMatch(g ->
                    ("ROLE".equals(scope) || "DEPT".equals(scope)) &&
                    (type.equals(g.getTargetType()) && (type.equals(scope) || "USER".equals(type)) && id.equals(g.getTargetId())
                    || user != null && scope.equals(g.getTargetType()) &&
                        ("ROLE".equals(scope) ? userRoles.contains(g.getTargetId()) : g.getTargetId().equals(user.getDeptId()))));
                if (!allowed) { vo.setVisibleWarning("主脑未授权给该目标的全部成员，无权用户将使用下一条匹配规则"); }
            }
            return vo;
        }).toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public void saveRule(MaDefaultMainAgentBo bo) {
        String type = bo.getTargetType();
        if (type == null || !Set.of("USER", "ROLE", "DEPT", "GLOBAL").contains(type)) {
            throw new ServiceException("默认主脑目标类型无效");
        }
        Long target = "GLOBAL".equals(type) ? Long.valueOf(0) : bo.getTargetId();
        int priority = Objects.requireNonNullElse(bo.getPriority(), 100);
        if (target == null || !"GLOBAL".equals(type) && target <= 0 || priority < 1 || priority > 9999) {
            throw new ServiceException("目标 ID 或优先级无效");
        }
        var agent = bo.getAgentId() == null ? null : agents.selectById(bo.getAgentId());
        if (agent == null || !"MAIN".equals(agent.getAgentRole()) || !"0".equals(agent.getStatus())) {
            throw new ServiceException("请选择已启用的主脑");
        }
        var condition = new LambdaQueryWrapper<MaDefaultMainAgent>()
            .eq(MaDefaultMainAgent::getTargetType, type).eq(MaDefaultMainAgent::getTargetId, target);
        var row = rules.selectOne(condition);
        if (row == null) { row = new MaDefaultMainAgent(); }
        row.setTargetType(type);
        row.setTargetId(target);
        row.setAgentId(agent.getId());
        row.setPriority(priority);
        row.setRemark(bo.getRemark());
        row.setUpdateTime(LocalDateTime.now());
        if (row.getId() == null) {
            try {
                rules.insert(row);
                return;
            } catch (DuplicateKeyException conflict) {
                // 并发首次配置同一目标时，用当前读取得已提交的规则。
                var current = rules.selectOne(condition.last("FOR UPDATE"));
                if (current == null) { throw conflict; }
                current.setAgentId(row.getAgentId());
                current.setPriority(priority);
                current.setRemark(row.getRemark());
                current.setUpdateTime(LocalDateTime.now());
                row = current;
            }
        }
        rules.updateById(row);
    }

    public void deleteRule(Long id) {
        rules.deleteById(id);
    }

    /** 只从本轮可见主脑中选取，部门继承不能扩大授权范围。 */
    public Long resolveDefaultMainAgentId(Long userId, Long deptId, Collection<Long> roleIds, List<MaAgentVo> visibleMains) {
        var ids = visibleMains.stream().filter(a -> a.getStatus() == null || "0".equals(a.getStatus()))
            .filter(a -> a.getAgentRole() == null || "MAIN".equals(a.getAgentRole())).map(MaAgentVo::getId).toList();
        if (ids.isEmpty()) { return null; }
        var rows = rules.selectList(new LambdaQueryWrapper<MaDefaultMainAgent>().in(MaDefaultMainAgent::getAgentId, ids)
            .and(q -> {
                q.eq(MaDefaultMainAgent::getTargetType, "GLOBAL")
                    .or(u -> u.eq(MaDefaultMainAgent::getTargetType, "USER").eq(MaDefaultMainAgent::getTargetId, userId));
                if (deptId != null) { q.or().eq(MaDefaultMainAgent::getTargetType, "DEPT"); }
                if (roleIds != null && !roleIds.isEmpty()) {
                    q.or(r -> r.eq(MaDefaultMainAgent::getTargetType, "ROLE").in(MaDefaultMainAgent::getTargetId, roleIds));
                }
            })
            .orderByAsc(MaDefaultMainAgent::getPriority).orderByDesc(MaDefaultMainAgent::getUpdateTime)
            .orderByDesc(MaDefaultMainAgent::getId));
        Long role = null;
        Long fallback = ids.getFirst();
        Map<Long, Long> byDept = new HashMap<>();
        for (var row : rows) {
            Long target = row.getTargetId();
            switch (row.getTargetType()) {
                case "USER" -> { return row.getAgentId(); }
                case "ROLE" -> { if (role == null) { role = row.getAgentId(); } }
                case "DEPT" -> byDept.put(target, row.getAgentId());
                case "GLOBAL" -> { if (target == 0) { fallback = row.getAgentId(); } }
            }
        }
        if (role != null) { return role; }
        if (deptId == null || byDept.isEmpty()) { return fallback; }
        if (byDept.containsKey(deptId)) { return byDept.get(deptId); }
        var service = departments.getIfAvailable();
        if (service != null) {
            Map<Long, Long> parents = new HashMap<>();
            service.selectDeptsByList().forEach(d -> parents.put(d.getDeptId(), d.getParentId()));
            Set<Long> visited = new HashSet<>();
            for (Long id = parents.get(deptId); id != null && id > 0 && visited.add(id); id = parents.get(id)) {
                if (byDept.containsKey(id)) { return byDept.get(id); }
            }
        }
        return fallback;
    }
}
