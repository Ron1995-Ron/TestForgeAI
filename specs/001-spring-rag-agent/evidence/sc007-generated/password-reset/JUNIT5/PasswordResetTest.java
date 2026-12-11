package com.testforge.automation;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.assertions.PlaywrightAssertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class PasswordResetTest {
    private static final String URL = "http://127.0.0.1:45513/password-reset.html";
    private Playwright playwright;
    private Browser browser;
    private Page page;
    private PasswordResetPage resetPage;

    @BeforeEach
    void setUp() {
        playwright = Playwright.create();
        browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true));
        page = browser.newPage();
        resetPage = new PasswordResetPage(page);
        resetPage.open(URL);
    }

    @AfterEach
    void tearDown() {
        if (browser != null) browser.close();
        if (playwright != null) playwright.close();
    }

    @Test
    void requestingResetShowsStatusMessage() {
        resetPage.requestReset("user@example.com");
        PlaywrightAssertions.assertThat(resetPage.statusMessage()).isVisible();
        PlaywrightAssertions.assertThat(resetPage.statusMessage()).not().isEmpty();
    }
}
