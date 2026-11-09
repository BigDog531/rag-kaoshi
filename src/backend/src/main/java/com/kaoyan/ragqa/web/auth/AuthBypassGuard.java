package com.kaoyan.ragqa.web.auth;

/**
 * 认证旁路守卫：app.auth.enabled=false 只允许在测试 classpath 下生效。
 *
 * <p>测试源码里存在 {@code com.kaoyan.ragqa.testonly.AuthBypassMarker}，
 * 生产 jar 没有这个类。这样即使生产环境误配 AUTH_ENABLED=false，
 * 应用也会在启动时直接失败，而不是把所有请求都当成管理员放行（fail-closed）。</p>
 */
public final class AuthBypassGuard {

    private static final String TEST_MARKER = "com.kaoyan.ragqa.testonly.AuthBypassMarker";

    private AuthBypassGuard() {
    }

    public static boolean isTestClasspath(ClassLoader classLoader) {
        try {
            Class.forName(TEST_MARKER, false, classLoader);
            return true;
        }
        catch (ClassNotFoundException | LinkageError e) {
            return false;
        }
    }

    public static void verify(boolean authEnabled, ClassLoader classLoader) {
        if (!authEnabled && !isTestClasspath(classLoader)) {
            throw new IllegalStateException(
                    "app.auth.enabled=false 仅允许在测试环境使用："
                            + "生产环境请设置 AUTH_ENABLED=true，否则所有接口都会按管理员身份放行");
        }
    }
}
