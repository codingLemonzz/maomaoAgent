package org.dromara.multiagent.domain;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

import java.io.Serial;
import java.time.LocalDateTime;

/** ma_session_file 数据实体。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName(value = "ma_session_file", excludeProperty = {"updateBy", "updateTime"})
public class MaSessionFile extends BaseEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 主键ID */
    @TableId
    private Long id;

    /** 会话ID */
    private Long sessionId;

    /** 关联消息ID */
    private Long messageId;

    /** 所属员工ID（严格本人鉴权下载） */
    private Long userId;

    /** 所属部门ID */
    private Long deptId;

    /** RuoYi sys_oss.oss_id（使用OSS时） */
    private Long ossId;

    /** 本地/对象存储路径 */
    private String storagePath;

    /** 原始文件名 */
    private String fileName;

    /** MIME类型 */
    private String contentType;

    /** 文件字节大小 */
    private Long fileSize;

    /** 沙箱内路径（如 /workspace/uploads/a.xlsx） */
    private String sandboxPath;

    /** 方向: INPUT=用户上传, OUTPUT=沙箱产物 */
    private String direction;
}
