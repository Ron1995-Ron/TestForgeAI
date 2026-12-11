package com.testforge.backend.tools;

import com.microsoft.playwright.Browser;

/**
 * Starts a headless browser for one inspection (B-051). The seam lets the offline tests use a stub browser
 * (C-38). The production implementation is {@link PlaywrightBrowserLauncher}.
 */
public interface BrowserLauncher {

    BrowserSession launch();
}
