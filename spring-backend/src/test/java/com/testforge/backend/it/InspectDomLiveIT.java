package com.testforge.backend.it;

import static org.assertj.core.api.Assertions.assertThat;

import com.testforge.backend.config.AllowlistProperties;
import com.testforge.backend.tools.AllowlistGuard;
import com.testforge.backend.tools.AllowlistGuard.AllowedBy;
import com.testforge.backend.tools.DomInspector;
import com.testforge.backend.tools.DomInspector.Inspection;
import com.testforge.backend.tools.PlaywrightBrowserLauncher;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * Live DOM inspection in headless Chromium 129 (Playwright 1.47.0) on a loopback page (B-048, FR-021, S6).
 * Opt-in: runs only with {@code TESTFORGE_LIVE=1}. It needs the Chromium build that Playwright 1.47.0 installs
 * (chromium-1134 under {@code ~/.cache/ms-playwright}). No API key and no outbound network are used.
 *
 * <p>Spike S6 is FAIL for {@code Page.accessibility()}, so the summary comes from the {@code page.evaluate} walk
 * (research R-10). The inspection writes its summary to {@code target/live-evidence/inspect-dom-login.txt}.
 *
 * <p>Run: {@code TESTFORGE_LIVE=1 mvn -Dtest=InspectDomLiveIT test}
 */
@EnabledIfEnvironmentVariable(named = "TESTFORGE_LIVE", matches = "1")
class InspectDomLiveIT {

    private static final Path EVIDENCE = Path.of("target", "live-evidence", "inspect-dom-login.txt");

    @Test
    void listsInteractiveElementsOfTheLoginPage() throws Exception {
        try (LoopbackPages pages = LoopbackPages.start()) {
            DomInspector inspector = new DomInspector(
                    new AllowlistGuard(new AllowlistProperties(List.of())),
                    PlaywrightBrowserLauncher.fromEnvironment(System.getenv()),
                    32_768);

            Inspection inspection = inspector.inspect(pages.url("login.html"));

            writeEvidence(inspection);
            assertThat(inspection.allowedBy()).isEqualTo(AllowedBy.LOOPBACK);
            assertThat(inspection.host()).isEqualTo("127.0.0.1");
            assertThat(inspection.blockedRequests()).isZero();
            assertThat(inspection.truncated()).isFalse();
            assertThat(inspection.summary())
                    .contains("label=\"Email\"")
                    .contains("testid=\"email-input\"")
                    .contains("label=\"Password\"")
                    .contains("testid=\"password-input\"")
                    .contains("\"Sign in\"");
        }
    }

    private static void writeEvidence(Inspection inspection) throws IOException {
        Files.createDirectories(EVIDENCE.getParent());
        String text = "url: " + inspection.url() + "\nhost: " + inspection.host()
                + "\nallowedBy: " + inspection.allowedBy()
                + "\nblockedRequests: " + inspection.blockedRequests()
                + "\ntruncated: " + inspection.truncated()
                + "\n\n" + inspection.summary() + "\n";
        Files.writeString(EVIDENCE, text, StandardCharsets.UTF_8);
    }
}
