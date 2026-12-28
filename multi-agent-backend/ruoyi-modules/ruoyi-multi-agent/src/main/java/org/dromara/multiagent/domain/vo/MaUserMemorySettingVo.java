package org.dromara.multiagent.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.multiagent.domain.MaUserMemorySetting;
import java.io.Serializable;
import java.time.LocalDateTime;

/** 个人记忆响应视图。 */
@Data
@AutoMapper(target = MaUserMemorySetting.class)
public class MaUserMemorySettingVo implements Serializable {
    /** 所属员工ID，仅由可信身份赋值。 */
    private Long userId;

    /** 记忆总开关：1开启/0关闭。 */
    private String memoryEnabled;

    /** 自动学习开关：1开启/0关闭。 */
    private String autoExtractEnabled;

    /** 核心常驻记忆配额，硬上限30。 */
    private Integer maxCoreItems;

    /** 创建时间。 */
    private LocalDateTime createTime;

    /** 更新时间。 */
    private LocalDateTime updateTime;

}
