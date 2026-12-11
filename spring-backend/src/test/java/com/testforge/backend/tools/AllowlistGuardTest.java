package com.testforge.backend.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.testforge.backend.config.AllowlistProperties;
import com.testforge.backend.error.ApiException;
import com.testforge.backend.error.ErrorCode;
import com.testforge.backend.tools.AllowlistGuard.AllowedBy;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Allowlist for DOM inspection (B-043, FR-022, SC-008). Loopback hosts are always allowed. Configured hosts
 * are added. Anything else is refused before any request, and the refusal never reaches the browser.
 */
class AllowlistGuardTest {

    private final AllowlistGuard guard = new AllowlistGuard(
            new AllowlistProperties(List.of("Intranet.Test")));

    @Test
    void loopbackHostsAreAlwaysAllowed() {
        assertThat(guard.check("localhost")).isEqualTo(new AllowlistGuard.Decision(true, "localhost", AllowedBy.LOOPBACK));
        assertThat(guard.check("127.0.0.1")).isEqualTo(new AllowlistGuard.Decision(true, "127.0.0.1", AllowedBy.LOOPBACK));
    }

    @Test
    void aConfiguredHostIsAllowedCaseInsensitively() {
        assertThat(guard.check("intranet.test").allowed()).isTrue();
        assertThat(guard.check("INTRANET.TEST").allowedBy()).isEqualTo(AllowedBy.CONFIGURED);
    }

    @Test
    void anyOtherHostIsRefused() {
        assertThat(guard.check("example.com").allowed()).isFalse();
        assertThat(guard.check("localhost.example.com").allowed()).isFalse();
        assertThat(guard.check("").allowed()).isFalse();
        assertThat(guard.check(null).allowed()).isFalse();
    }

    @Test
    void allowedHostListIsReturnedForTheRefusalResponse() {
        assertThat(guard.allowedHostNames()).containsExactly("localhost", "127.0.0.1", "intranet.test");
    }

    @Test
    void refusedInspectionSendsZeroRequests() {
        BrowserLauncher launcher = mock(BrowserLauncher.class);
        DomInspector inspector = new DomInspector(guard, launcher, 32768);

        assertThatThrownBy(() -> inspector.inspect("https://example.com/login"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.code()).isEqualTo(ErrorCode.HOST_NOT_ALLOWED);
                    assertThat(e.allowedHosts()).containsExactly("localhost", "127.0.0.1", "intranet.test");
                });

        verifyNoInteractions(launcher);
    }

    @Test
    void configuredHostsMustBeBareHostNames() {
        assertThatThrownBy(() -> new AllowlistGuard(new AllowlistProperties(List.of("https://example.com/"))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AllowlistGuard(new AllowlistProperties(List.of("example.com:8080"))))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
