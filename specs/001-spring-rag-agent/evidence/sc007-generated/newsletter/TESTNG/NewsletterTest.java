package com.testforge.automation;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.assertions.PlaywrightAssertions;
import org.testng.annotations.AfterClass;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;

public class NewsletterTest {
    private static final String SUBSCRIBER_EMAIL = "shopper@example.com";

    private Playwright playwright;
    private Browser browser;
    private Page page;
    private NewsletterPage newsletter;

    @BeforeClass
    public void setUp() {
        playwright = Playwright.create();
        browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true));
        page = browser.newPage();
        newsletter = new NewsletterPage(page);
    }

    @AfterClass
    public void tearDown() {
        if (browser != null) browser.close();
        if (playwright != null) playwright.close();
    }

    @Test
    public void subscribingShowsStatusMessage() {
        newsletter.open(System.getProperty("testforge.baseUrl"));
        newsletter.subscribe(SUBSCRIBER_EMAIL);
        PlaywrightAssertions.assertThat(newsletter.statusMessage()).isVisible();
        PlaywrightAssertions.assertThat(newsletter.statusMessage()).not().isEmpty();
    }
}
