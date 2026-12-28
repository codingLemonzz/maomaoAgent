package org.dromara.multiagent.service;

import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Component;
import java.util.regex.Pattern;

/** 长期记忆写入前的敏感信息拦截；不将原文带入错误或日志。 */
@Component
public class MemorySanitizer {
    private static final Pattern SENSITIVE = Pattern.compile(
        "sk-|Bearer\\s+|ghp_|AKIA|X-Amz-Signature|-----BEGIN[ A-Z0-9]*PRIVATE KEY-----"
            + "|(?:password|passwd|pwd|secret|密码|口令)[\"']?\\s*[=:：]|密码\\s*是|口令\\s*是"
            + "|(?<!\\d)\\d{16,19}(?!\\d)|(?<!\\d)\\d{17}[Xx](?![\\dXx])",
        Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** 拒绝凭据、明确密码键值、身份证号和银行卡号。 */
    public void validate(String text) {
        if (text != null && SENSITIVE.matcher(text).find()) {
            throw new ServiceException("个人记忆不能包含密码、密钥、Token、身份证或银行卡等敏感信息");
        }
    }
}
