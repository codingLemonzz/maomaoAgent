package org.dromara.system.domain.vo;

/**
 * 个人头像上传结果。
 *
 * @param imgUrl 头像访问地址
 * @param ossId 头像 OSS ID，使用字符串保留精度
 */
public record AvatarVo(String imgUrl, String ossId) {
}
