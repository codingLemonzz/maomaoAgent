package org.dromara.multiagent.service;

import org.dromara.multiagent.domain.bo.MaResourceAuthBo;
import org.dromara.multiagent.domain.vo.MaResourceAuthVo;
import java.util.List;

/** 部门、角色、员工授权维护。 */
public interface IMaResourceAuthService {
    /** 原子替换指定资源授权，空列表表示清空。 */
    void replaceAuth(String type, Long resourceId, List<MaResourceAuthBo> grants);
    /** 原子更新可见范围并按需替换授权列表。 */
    default void replaceAuth(String type, Long resourceId, String scopeType, List<MaResourceAuthBo> grants) {
        replaceAuth(type, resourceId, grants);
    }
    /** 读取资源授权供表单回显。 */
    List<MaResourceAuthVo> queryByResource(String type, Long resourceId);
}
