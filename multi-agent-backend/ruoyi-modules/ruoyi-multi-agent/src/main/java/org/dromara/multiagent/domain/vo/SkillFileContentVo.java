package org.dromara.multiagent.domain.vo;

/** 文本正文或受限图片预览，其他二进制文件不返回内容。 */
public record SkillFileContentVo(String path, long size, boolean text, boolean binary, String mimeType,
                                 String content, String base64Preview, String packageSha256) {
}
