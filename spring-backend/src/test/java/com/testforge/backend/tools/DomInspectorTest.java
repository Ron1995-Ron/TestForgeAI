package com.testforge.backend.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Request;
import com.microsoft.playwright.Route;
import com.testforge.backend.config.AllowlistProperties;
import com.testforge.backend.tools.AllowlistGuard.AllowedBy;
import com.testforge.backend.tools.DomInspector.Element;
import com.testforge.backend.tools.DomInspector.Inspection;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/**
 * DOM inspection with a stub browser (B-044, FR-022, FR-023). The stub captures the route handler that
 * {@link DomInspector} registers on the browser context, then drives requests through it while the page
 * "loads". That exercises the same allow and abort decisions as Chromium would.
 */
class DomInspectorTest {

    private static final int CAP = 32_768;
    private static final String LOGIN = "http://127.0.0.1:8080/login.html";

    @Test
    void routeGuardAbortsOffListSubresourcesAndRedirectsAndCountsThem() {
        Harness h = new Harness();
        h.onNavigate = () -> {
            h.request(LOGIN);                                   // the page itself: loopback, allowed
            h.request("http://127.0.0.1:8080/app.js");         // same-host subresource, allowed
            h.request("https://cdn.example.net/tracker.js");    // third-party subresource, aborted
            h.request("https://other.example.org/landing");     // redirect hop to another host, aborted
        };
        DomInspector inspector = new DomInspector(new AllowlistGuard(new AllowlistProperties(List.of())),
                h.launcher(), CAP);

        Inspection inspection = inspector.inspect(LOGIN);

        assertThat(inspection.blockedRequests()).isEqualTo(2);
        assertThat(inspection.host()).isEqualTo("127.0.0.1");
        assertThat(inspection.allowedBy()).isEqualTo(AllowedBy.LOOPBACK);
        verify(h.routeFor("https://cdn.example.net/tracker.js")).abort();
        verify(h.routeFor("https://other.example.org/landing")).abort();
        verify(h.routeFor("http://127.0.0.1:8080/app.js")).resume();
        verify(h.session).close();
    }

    @Test
    void summaryListsInteractiveElementsWithRoleNameLabelAndTestId() {
        Harness h = new Harness();
        h.evaluated = List.of(Map.of("role", "textbox", "name", "Email", "label", "Email", "testId", "email-input"),
                Map.of("role", "button", "name", "Sign in", "label", "", "testId", ""));
        DomInspector inspector = new DomInspector(new AllowlistGuard(new AllowlistProperties(List.of())),
                h.launcher(), CAP);

        Inspection inspection = inspector.inspect(LOGIN);

        assertThat(inspection.summary())
                .contains("textbox \"Email\" label=\"Email\" testid=\"email-input\"")
                .contains("button \"Sign in\"");
        assertThat(inspection.truncated()).isFalse();
    }

    @Test
    void summaryIsCappedAtThirtyTwoKilobytesAndSaysSo() {
        List<Element> many = new ArrayList<>();
        for (int i = 0; i < 3_000; i++) {
            many.add(new Element("button", "Action number " + i + " " + "x".repeat(40), "", "id-" + i));
        }

        DomInspector.Summary summary = DomInspector.summarize(many, CAP);

        assertThat(summary.truncated()).isTrue();
        assertThat(summary.text().getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(CAP);
        assertThat(summary.text()).contains("truncated");
    }

    @Test
    void summaryStaysWithinTheCapEvenWhenMultibyteTextIsCut() {
        List<Element> many = new ArrayList<>();
        for (int i = 0; i < 1_000; i++) {
            many.add(new Element("link", "Café résumé ünïcode " + i, "", ""));
        }

        DomInspector.Summary summary = DomInspector.summarize(many, CAP);

        assertThat(summary.text().getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(CAP);
        assertThat(summary.truncated()).isTrue();
    }

    @Test
    void theBrowserSessionIsClosedEvenWhenNavigationFails() {
        Harness h = new Harness();
        h.navigationFailure = new IllegalStateException("net::ERR_CONNECTION_REFUSED");
        DomInspector inspector = new DomInspector(new AllowlistGuard(new AllowlistProperties(List.of())),
                h.launcher(), CAP);

        try {
            inspector.inspect(LOGIN);
        } catch (IllegalStateException expected) {
            // the failure is reported to the caller, and the session must still be closed
        }

        verify(h.session).close();
    }

    /** A stub browser stack. Requests are fired through the handler the inspector registers. */
    static final class Harness {
        final BrowserSession session = mock(BrowserSession.class);
        final Browser browser = mock(Browser.class);
        final BrowserContext context = mock(BrowserContext.class);
        final Page page = mock(Page.class);
        final List<Route> routes = new ArrayList<>();
        Consumer<Route> handler;
        Runnable onNavigate = () -> { };
        RuntimeException navigationFailure;
        Object evaluated = List.of();

        Harness() {
            when(session.browser()).thenReturn(browser);
            when(browser.newContext()).thenReturn(context);
            when(context.newPage()).thenReturn(page);
            doAnswer(inv -> {
                handler = inv.getArgument(1);
                return null;
            }).when(context).route(anyString(), any());
            doAnswer(inv -> {
                onNavigate.run();
                if (navigationFailure != null) {
                    throw navigationFailure;
                }
                return null;
            }).when(page).navigate(anyString());
            when(page.evaluate(anyString())).thenAnswer(inv -> evaluated);
        }

        BrowserLauncher launcher() {
            return () -> session;
        }

        void request(String url) {
            Route route = mock(Route.class);
            Request request = mock(Request.class);
            when(request.url()).thenReturn(url);
            when(route.request()).thenReturn(request);
            routes.add(route);
            handler.accept(route);
        }

        Route routeFor(String url) {
            return routes.stream()
                    .filter(r -> r.request().url().equals(url))
                    .findFirst()
                    .orElseThrow();
        }

        BrowserSession session() {
            return session;
        }
    }
}
