package org.dromara.multiagent.service;

import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.multiagent.domain.bo.MaPythonInstallBo;
import org.dromara.multiagent.domain.bo.MaPythonUninstallBo;
import org.dromara.multiagent.domain.vo.InternalUserClaims;
import org.dromara.system.api.model.LoginUser;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import java.util.*;
import java.util.regex.Pattern;

/** 仅接受命名的 PEP 508 依赖，不允许直链、安装选项或 shell 表达式。 */
@RequiredArgsConstructor
@Service
public class MaPythonEnvService {
    private static final String NAME = "[A-Za-z0-9](?:[A-Za-z0-9._-]*[A-Za-z0-9])?";
    private static final String RELEASE = "[vV]?(?:[0-9]+!)?[0-9]+(?:\\.[0-9]+)*";
    private static final String VERSION_NUMBER = RELEASE
        + "(?:[-_.]?(?:a|b|c|rc|alpha|beta|pre|preview)[-_.]?[0-9]*)?"
        + "(?:(?:-[0-9]+)|(?:[-_.]?(?:post|rev|r)[-_.]?[0-9]*))?"
        + "(?:[-_.]?dev[-_.]?[0-9]*)?(?:\\+[a-z0-9]+(?:[-_.][a-z0-9]+)*)?";
    private static final String VERSION = "(?:===\\s*[A-Za-z0-9][A-Za-z0-9.*+!_-]*"
        + "|(?:==|!=)\\s*(?:" + VERSION_NUMBER + "|" + RELEASE + "\\.\\*)"
        + "|(?:~=|<=|>=|<|>)\\s*" + VERSION_NUMBER + ")";
    private static final String VERSIONS = VERSION + "(?:\\s*,\\s*" + VERSION + ")*";
    private static final String VARIABLE = "(?:python_version|python_full_version|os_name|sys_platform|platform_release|platform_system|platform_version|platform_machine|platform_python_implementation|implementation_name|implementation_version|extra)";
    private static final String LITERAL = "(?:'[^'\\r\\n;`$&|<>\\\\]*'|\"[^\"\\r\\n;`$&|<>\\\\]*\")";
    private static final String OPERAND = "(?:" + VARIABLE + "|" + LITERAL + ")";
    private static final String MARKER = OPERAND + "\\s*(?:===|~=|==|!=|<=|>=|<|>|not\\s+in|in)\\s*" + OPERAND;
    private static final String MARKER_GROUP = "(?:" + MARKER + "|\\(\\s*" + MARKER + "(?:\\s+(?:and|or)\\s+" + MARKER + ")*\\s*\\))";
    private static final Pattern SPEC = Pattern.compile("^" + NAME + "(?:\\s*\\[\\s*" + NAME + "(?:\\s*,\\s*" + NAME + ")*\\s*\\])?"
        + "(?:\\s*(?:" + VERSIONS + "|\\(\\s*" + VERSIONS + "\\s*\\)))?"
        + "(?:\\s*;\\s*" + MARKER_GROUP + "(?:\\s+(?:and|or)\\s+" + MARKER_GROUP + ")*)?$", Pattern.CASE_INSENSITIVE);
    private final HarnessGatewayClient gatewayClient;
    private final InternalJwtService jwtService;

    /** 获取沙箱安装包列表。 */
    public JsonNode packages() { return gatewayClient.pythonAdmin("packages", adminToken(), null); }

    /** 合并两类安装输入并在代理前完整校验，最多允许 50 条依赖。 */
    public JsonNode install(MaPythonInstallBo bo) {
        List<String> specs = new ArrayList<>();
        if (bo.getSpecs() != null) { specs.addAll(bo.getSpecs()); }
        if (bo.getRequirementsText() != null) {
            bo.getRequirementsText().lines().map(String::strip).filter(line -> !line.isEmpty() && !line.startsWith("#"))
                .forEach(specs::add);
        }
        if (specs.isEmpty() || specs.size() > 50) { throw new ServiceException("每次安装必须提供 1 至 50 条依赖"); }
        List<String> validated = new ArrayList<>();
        for (String spec : specs) {
            if (spec == null || spec.length() > 1000 || spec.chars().anyMatch(c -> c < 32 || c == 127)
                || spec.contains("://") || spec.contains("@") || !SPEC.matcher(spec.strip()).matches()) {
                throw new ServiceException("Python 依赖格式无效，仅支持命名的 PEP 508 依赖");
            }
            validated.add(spec.strip());
        }
        return gatewayClient.pythonAdmin("install", adminToken(), Map.of("specs", validated));
    }

    /** 校验包名并保护沙箱基础安装工具。 */
    public JsonNode uninstall(MaPythonUninstallBo bo) {
        List<String> packages = bo.getPackages();
        if (packages == null || packages.isEmpty() || packages.size() > 50) { throw new ServiceException("每次卸载必须提供 1 至 50 个包名"); }
        for (String name : packages) {
            if (name == null || name.length() > 200 || !name.matches(NAME)
                || Set.of("pip", "setuptools", "wheel").contains(name.toLowerCase(Locale.ROOT))) {
                throw new ServiceException("包名无效或属于受保护的 Python 基础依赖");
            }
        }
        return gatewayClient.pythonAdmin("uninstall", adminToken(), Map.of("packages", packages));
    }

    private String adminToken() {
        LoginUser user = LoginHelper.getLoginUser();
        Long userId = LoginHelper.getUserId();
        if (user == null || userId == null) { throw new ServiceException("请先登录"); }
        List<Long> roles = user.getRoles() == null ? List.of() : user.getRoles().stream().map(r -> r.getRoleId()).toList();
        return jwtService.sign(new InternalUserClaims(userId, user.getDeptId(), roles, "admin-python-deps",
            UUID.randomUUID().toString(), "admin:python-deps"), 360);
    }
}
