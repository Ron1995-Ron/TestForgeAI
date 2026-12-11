package com.testforge.backend.tools;

import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Page;
import com.testforge.backend.error.ApiException;
import com.testforge.backend.error.ErrorCode;
import com.testforge.backend.tools.AllowlistGuard.AllowedBy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Live DOM inspection for {@code inspectDom} (B-051, FR-021 to FR-023, C-35, S6 fallback in research R-10).
 *
 * <p>The URL's host is checked against the allowlist before a browser is started, so a refused host sends no
 * request. Every request the page makes, including subresources and redirect hops, goes through a route
 * handler that checks the host again. A request to a host that is not allowed is aborted and counted.
 *
 * <p>The summary lists the interactive elements the page shows: role, accessible name, label, and test ID.
 * It is built from a {@code page.evaluate} walk, because Playwright 1.47.0 has no accessibility snapshot API.
 * It is capped at the configured byte limit, and a cut is stated in the text (FR-023).
 */
public class DomInspector {

    private static final Logger log = LoggerFactory.getLogger(DomInspector.class);

    private static final int NAVIGATION_TIMEOUT_MS = 30_000;
    private static final int MAX_ELEMENTS = 500;

    /** One interactive element, as collected from the page. */
    public record Element(String role, String name, String label, String testId) {
    }

    /** The bounded summary, and whether it was cut. */
    public record Summary(String text, boolean truncated) {
    }

    /** One inspection (data-model.md: PageInspection). */
    public record Inspection(
            String url,
            String host,
            AllowedBy allowedBy,
            String summary,
            boolean truncated,
            int blockedRequests) {
    }

    /**
     * Collects roles, names, labels, and test IDs for visible interactive elements. Runs inside the page.
     * It only reads the DOM and changes nothing.
     */
    static final String COLLECT_SCRIPT = """
            () => {
              const selector = 'a[href], button, input:not([type=hidden]), select, textarea, summary, '
                + '[role=button], [role=link], [role=textbox], [role=checkbox], [role=radio], [role=tab], '
                + '[role=menuitem], [role=switch], [role=combobox], [role=searchbox], [contenteditable=true]';
              const text = (el) => (el.innerText || el.textContent || '').replace(/\\s+/g, ' ').trim().slice(0, 100);
              const roleOf = (el) => {
                const explicit = (el.getAttribute('role') || '').trim().split(/\\s+/)[0];
                if (explicit) return explicit;
                const tag = el.tagName.toLowerCase();
                if (tag === 'a') return 'link';
                if (tag === 'button' || tag === 'summary') return 'button';
                if (tag === 'select') return el.multiple ? 'listbox' : 'combobox';
                if (tag === 'textarea') return 'textbox';
                if (tag === 'input') {
                  const type = (el.getAttribute('type') || 'text').toLowerCase();
                  if (type === 'checkbox') return 'checkbox';
                  if (type === 'radio') return 'radio';
                  if (['button', 'submit', 'reset', 'image'].includes(type)) return 'button';
                  if (type === 'range') return 'slider';
                  if (type === 'search') return 'searchbox';
                  return 'textbox';
                }
                return 'generic';
              };
              const labelOf = (el) => {
                if (el.labels && el.labels.length) {
                  return Array.from(el.labels).map(text).join(' ').trim();
                }
                const wrapper = el.closest('label');
                return wrapper ? text(wrapper) : '';
              };
              const nameOf = (el, label) => {
                const ids = (el.getAttribute('aria-labelledby') || '').split(/\\s+/).filter(Boolean);
                const byIds = ids.map((id) => document.getElementById(id)).filter(Boolean).map(text).join(' ').trim();
                if (byIds) return byIds;
                const aria = (el.getAttribute('aria-label') || '').trim();
                if (aria) return aria;
                if (label) return label;
                const type = (el.getAttribute('type') || '').toLowerCase();
                if (el.tagName.toLowerCase() === 'input' && ['button', 'submit', 'reset'].includes(type)) {
                  return el.value || '';
                }
                return text(el) || el.getAttribute('placeholder') || el.getAttribute('title')
                  || el.getAttribute('alt') || el.getAttribute('name') || '';
              };
              const visible = (el) => {
                const box = el.getBoundingClientRect();
                return box.width > 0 && box.height > 0 && getComputedStyle(el).visibility !== 'hidden';
              };
              const out = [];
              for (const el of document.querySelectorAll(selector)) {
                if (!visible(el)) continue;
                const label = labelOf(el);
                out.push({
                  role: roleOf(el),
                  name: nameOf(el, label),
                  label: label,
                  testId: el.getAttribute('data-testid') || el.getAttribute('data-test-id')
                    || el.getAttribute('data-test') || ''
                });
                if (out.length >= %d) break;
              }
              return out;
            }
            """.formatted(MAX_ELEMENTS);

    private final AllowlistGuard guard;
    private final BrowserLauncher launcher;
    private final int maxSummaryBytes;

    public DomInspector(AllowlistGuard guard, BrowserLauncher launcher, int maxSummaryBytes) {
        this.guard = guard;
        this.launcher = launcher;
        this.maxSummaryBytes = maxSummaryBytes;
    }

    /**
     * Inspects one page. Throws {@link ApiException} with HOST_NOT_ALLOWED before any browser starts when the
     * host is not allowed. Any other failure propagates as a RuntimeException.
     */
    public Inspection inspect(String url) {
        String host = AllowlistGuard.hostOf(url);
        AllowlistGuard.Decision decision = guard.check(host);
        if (!decision.allowed() || !isHttp(url)) {
            throw new ApiException(ErrorCode.HOST_NOT_ALLOWED,
                    "The host is not on the allowlist. No request was sent.", guard.allowedHostNames());
        }

        BrowserSession session = launcher.launch();
        try {
            BrowserContext context = session.browser().newContext();
            AtomicInteger blocked = new AtomicInteger();
            context.route("**/*", route -> {
                String requestUrl = route.request().url();
                if (isLocalScheme(requestUrl)) {
                    route.resume();
                    return;
                }
                if (guard.check(AllowlistGuard.hostOf(requestUrl)).allowed()) {
                    route.resume();
                } else {
                    blocked.incrementAndGet();
                    route.abort();
                }
            });
            Page page = context.newPage();
            page.setDefaultNavigationTimeout(NAVIGATION_TIMEOUT_MS);
            page.navigate(url);
            Summary summary = summarize(elementsFrom(page.evaluate(COLLECT_SCRIPT)), maxSummaryBytes);
            log.info("inspectDom completed host={} blockedRequests={} truncated={}",
                    decision.host(), blocked.get(), summary.truncated());
            return new Inspection(url.trim(), decision.host(), decision.allowedBy(), summary.text(),
                    summary.truncated(), blocked.get());
        } finally {
            session.close();
        }
    }

    /**
     * Formats elements as one line each, and stops before the byte cap. The cut is stated in the text, and the
     * cap includes that statement. Lines are never split, so multibyte characters stay intact.
     */
    public static Summary summarize(List<Element> elements, int maxBytes) {
        if (elements.isEmpty()) {
            return new Summary("No interactive elements were found on the page.", false);
        }
        String notice = "\n[truncated: the summary reached the " + maxBytes + "-byte limit]";
        int noticeBytes = notice.getBytes(StandardCharsets.UTF_8).length;
        StringBuilder text = new StringBuilder();
        int used = 0;
        for (Element element : elements) {
            String line = format(element) + "\n";
            int lineBytes = line.getBytes(StandardCharsets.UTF_8).length;
            if (used + lineBytes + noticeBytes > maxBytes) {
                text.append(notice.substring(1));
                return new Summary(text.toString(), true);
            }
            text.append(line);
            used += lineBytes;
        }
        return new Summary(text.toString().stripTrailing(), false);
    }

    static String format(Element element) {
        StringBuilder line = new StringBuilder("- ").append(element.role());
        if (!element.name().isEmpty()) {
            line.append(" \"").append(oneLine(element.name())).append('"');
        }
        if (!element.label().isEmpty()) {
            line.append(" label=\"").append(oneLine(element.label())).append('"');
        }
        if (!element.testId().isEmpty()) {
            line.append(" testid=\"").append(oneLine(element.testId())).append('"');
        }
        return line.toString();
    }

    private static String oneLine(String value) {
        return value.replace('\n', ' ').replace('\r', ' ').replace("\"", "'").trim();
    }

    /** Reads the browser's answer. Anything that is not a list of maps yields no elements. */
    static List<Element> elementsFrom(Object evaluated) {
        List<Element> elements = new ArrayList<>();
        if (evaluated instanceof List<?> items) {
            for (Object item : items) {
                if (item instanceof Map<?, ?> map) {
                    elements.add(new Element(text(map.get("role")), text(map.get("name")),
                            text(map.get("label")), text(map.get("testId"))));
                }
            }
        }
        return elements;
    }

    private static String text(Object value) {
        return value == null ? "" : value.toString();
    }

    private static boolean isHttp(String url) {
        String lower = url == null ? "" : url.trim().toLowerCase(java.util.Locale.ROOT);
        return lower.startsWith("http://") || lower.startsWith("https://");
    }

    private static boolean isLocalScheme(String url) {
        String lower = url == null ? "" : url.toLowerCase(java.util.Locale.ROOT);
        return lower.startsWith("data:") || lower.startsWith("blob:") || lower.startsWith("about:");
    }
}
