package org.dromara.multiagent.domain.bo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.multiagent.domain.MaSessionFile;
import jakarta.validation.constraints.*;
import org.dromara.common.core.validate.AddGroup;
import org.dromara.common.core.validate.EditGroup;

import java.io.Serializable;

/** ma_session_file 写入及查询参数。 */
@Data
@AutoMapper(target = MaSessionFile.class, reverseConvertGenerate = false)
public class MaSessionFileBo implements Serializable {

    /** 主键ID */
    @NotNull(groups = EditGroup.class)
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
    @Size(max = 500, groups = {AddGroup.class, EditGroup.class})
    private String storagePath;

    /** 原始文件名 */
    @Size(max = 255, groups = {AddGroup.class, EditGroup.class})
    private String fileName;

    /** MIME类型 */
    @Size(max = 128, groups = {AddGroup.class, EditGroup.class})
    private String contentType;

    /** 文件字节大小 */
    private Long fileSize;

    /** 沙箱内路径（如 /workspace/uploads/a.xlsx） */
    @Size(max = 500, groups = {AddGroup.class, EditGroup.class})
    private String sandboxPath;

    /** 方向: INPUT=用户上传, OUTPUT=沙箱产物 */
    @Size(max = 16, groups = {AddGroup.class, EditGroup.class})
    private String direction;
}
