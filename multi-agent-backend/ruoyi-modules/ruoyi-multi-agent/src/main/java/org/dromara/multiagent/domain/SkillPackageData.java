package org.dromara.multiagent.domain;

import org.dromara.multiagent.domain.vo.SkillPackageInspectVo;
import java.util.LinkedHashMap;

/** 已校验的规范化 ZIP 与内存文件，仅在服务内部传递。 */
public record SkillPackageData(byte[] zip, LinkedHashMap<String, byte[]> entries, SkillPackageInspectVo inspect) {
}
