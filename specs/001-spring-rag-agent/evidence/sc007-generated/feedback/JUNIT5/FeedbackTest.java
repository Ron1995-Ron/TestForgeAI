package com.testforge.automation;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.assertions.PlaywrightAssertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class FeedbackTest {
    private static final String RATING = "5";
    private static final String COMMENT = "Great experience";

    private Playwright playwright;
    private Browser browser;
    private Page page;
    private FeedbackPage feedbackPage;

    @BeforeEach
    void setUp() {
        playwright = Playwright.create();
        browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true));
        page = browser.newPage();
        feedbackPage = new FeedbackPage(page);
    }

    @AfterEach
    void tearDown() {
        if (browser != null) browser.close();
        if (playwright != null) playwright.close();
    }

    @Test
    void submittingFeedbackShowsStatusMessage() {
        feedbackPage.open(System.getProperty("testforge.baseUrl"));
        feedbackPage.submitFeedback(RATING, COMMENT);

        Locator status = feedbackPage.status();
        PlaywrightAssertions.assertThat(status).isVisible();
        PlaywrightAssertions.assertThat(status).not().isEmpty();
    }
}
