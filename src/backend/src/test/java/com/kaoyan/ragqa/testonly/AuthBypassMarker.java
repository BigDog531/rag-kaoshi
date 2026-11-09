package com.kaoyan.ragqa.testonly;

/**
 * 只存在于测试 classpath 的标记类。
 *
 * <p>{@code AuthBypassGuard} 靠它判断「当前允许关闭认证」；
 * 生产 jar 不包含这个类，因此 AUTH_ENABLED=false 会在启动时失败。</p>
 */
public final class AuthBypassMarker {

    private AuthBypassMarker() {
    }
}
