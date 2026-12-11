package com.testforge.automation;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.assertions.PlaywrightAssertions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class FeedbackTest {
    private static final String URL = "http://127.0.0.1:45513/feedback.html";
    private static Playwright playwright;
    private static Browser browser;
    private Page page;
    private FeedbackPage feedbackPage;

    @BeforeAll
    static void launchBrowser() {
        playwright = Playwright.create();
        browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true));
    }

    @AfterAll
    static void closeBrowser() {
        browser.close();
        playwright.close();
    }

    @BeforeEach
    void createPage() {
        page = browser.newPage();
        feedbackPage = new FeedbackPage(page);
        feedbackPage.open(URL);
    }

    @AfterEach
    void closePage() {
        page.close();
    }

    @Test
    void submittingFeedbackShowsStatusMessage() {
        feedbackPage.enterRating("5");
        feedbackPage.enterComment("Great checkout experience");
        feedbackPage.submit();
        PlaywrightAssertions.assertThat(feedbackPage.statusMessage()).isVisible();
        PlaywrightAssertions.assertThat(feedbackPage.statusMessage()).not().isEmpty();
    }
}
