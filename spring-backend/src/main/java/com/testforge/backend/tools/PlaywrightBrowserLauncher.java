package com.testforge.backend.tools;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Playwright;
import java.util.HashMap;
import java.util.Map;

/**
 * Production launcher: headless Chromium through Playwright 1.47.0. The Playwright driver gets the same
 * allowlisted environment as the test runner (C-27), so the API key is not passed to it.
 */
public class PlaywrightBrowserLauncher implements BrowserLauncher {

    private final Map<String, String> driverEnv;

    public PlaywrightBrowserLauncher(Map<String, String> driverEnv) {
        this.driverEnv = Map.copyOf(driverEnv);
    }

    /** Builds the launcher from the process environment, keeping only the allowlisted variables. */
    public static PlaywrightBrowserLauncher fromEnvironment(Map<String, String> environment) {
        Map<String, String> allowed = new HashMap<>();
        for (String key : TestRunner.ENV_ALLOWLIST) {
            if (environment.containsKey(key)) {
                allowed.put(key, environment.get(key));
            }
        }
        return new PlaywrightBrowserLauncher(allowed);
    }

    @Override
    public BrowserSession launch() {
        Playwright playwright = Playwright.create(new Playwright.CreateOptions().setEnv(driverEnv));
        try {
            Browser browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true));
            return new BrowserSession() {
                @Override
                public Browser browser() {
                    return browser;
                }

                @Override
                public void close() {
                    try {
                        browser.close();
                    } finally {
                        playwright.close();
                    }
                }
            };
        } catch (RuntimeException e) {
            playwright.close();
            throw e;
        }
    }
}
