package com.testforge.backend.tools;

import com.microsoft.playwright.Browser;

/** One browser and the Playwright instance that owns it. Closing it releases both. */
public interface BrowserSession extends AutoCloseable {

    Browser browser();

    @Override
    void close();
}
