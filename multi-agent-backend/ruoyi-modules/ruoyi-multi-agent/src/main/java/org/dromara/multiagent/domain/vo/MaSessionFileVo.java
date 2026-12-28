package org.dromara.multiagent.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.multiagent.domain.MaSessionFile;

import java.io.Serializable;
import java.time.LocalDateTime;

/** ma_session_file 响应视图。 */
@Data
@AutoMapper(target = MaSessionFile.class)
public class MaSessionFileVo implements Serializable {

    /** 主键ID */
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

    /** 创建部门 */
    private Long createDept;

    /** 创建者 */
    private Long createBy;

    /** 创建时间 */
    private LocalDateTime createTime;
}
