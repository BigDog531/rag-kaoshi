package com.kaoyan.ragqa.web.auth;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuthBypassGuardTest {

    @Test
    void testClasspathContainsMarker() {
        assertThat(AuthBypassGuard.isTestClasspath(getClass().getClassLoader())).isTrue();
    }

    @Test
    void isolatedClassLoaderCannotSeeMarker() {
        ClassLoader isolated = new ClassLoader(null) {
            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                throw new ClassNotFoundException(name);
            }
        };

        assertThat(AuthBypassGuard.isTestClasspath(isolated)).isFalse();
        assertThatThrownBy(() -> AuthBypassGuard.verify(false, isolated))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("仅允许在测试环境使用");
    }

    @Test
    void enabledAuthIsAlwaysAllowed() {
        ClassLoader isolated = new ClassLoader(null) {
            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                throw new ClassNotFoundException(name);
            }
        };

        AuthBypassGuard.verify(true, isolated);
    }
}
