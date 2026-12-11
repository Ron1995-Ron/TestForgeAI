package com.testforge.automation;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class PasswordResetTest {

    private static final String REGISTERED_EMAIL = "user@example.com";

    private Playwright playwright;
    private Browser browser;
    private Page page;
    private PasswordResetPage resetPage;

    @BeforeEach
    void setUp() {
        playwright = Playwright.create();
        browser = playwright.chromium().launch();
        page = browser.newPage();
        page.navigate(System.getProperty("testforge.baseUrl"));
        resetPage = new PasswordResetPage(page);
    }

    @AfterEach
    void tearDown() {
        if (browser != null) browser.close();
        if (playwright != null) playwright.close();
    }

    @Test
    void requestingResetShowsStatusMessage() {
        resetPage.requestReset(REGISTERED_EMAIL);

        assertThat(resetPage.statusMessage()).isVisible();
        assertThat(resetPage.statusMessage()).not().isEmpty();
    }
}
