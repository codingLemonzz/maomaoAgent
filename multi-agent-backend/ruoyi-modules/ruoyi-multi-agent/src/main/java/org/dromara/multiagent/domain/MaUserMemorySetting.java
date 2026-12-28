package org.dromara.multiagent.domain;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

/** ma_user_memory_setting 数据实体。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName(value = "ma_user_memory_setting", excludeProperty = {"createDept", "createBy", "updateBy"})
public class MaUserMemorySetting extends BaseEntity {
    /** 所属员工ID，仅由可信身份赋值。 */
    @TableId(type = IdType.INPUT)
    private Long userId;

    /** 记忆总开关：1开启/0关闭。 */
    private String memoryEnabled;

    /** 自动学习开关：1开启/0关闭。 */
    private String autoExtractEnabled;

    /** 核心常驻记忆配额，硬上限30。 */
    private Integer maxCoreItems;

}
