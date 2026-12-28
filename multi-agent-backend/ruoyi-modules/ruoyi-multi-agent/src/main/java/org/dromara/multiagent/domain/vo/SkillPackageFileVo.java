package org.dromara.multiagent.domain.vo;

/** 规范化包中的文件或目录，不包含存储地址。 */
public record SkillPackageFileVo(String path, long size, boolean directory, boolean text, boolean script, String mimeType) {
}
