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
    private static final String URL = "http://127.0.0.1:45513/newsletter.html";

    private Playwright playwright;
    private Browser browser;
    private Page page;

    @BeforeClass
    public void setUp() {
        playwright = Playwright.create();
        browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true));
    }

    @AfterClass
    public void tearDown() {
        if (browser != null) browser.close();
        if (playwright != null) playwright.close();
    }

    @Test
    public void subscribeShowsStatusMessage() {
        page = browser.newPage();
        NewsletterPage newsletter = new NewsletterPage(page);
        newsletter.navigate(URL);
        newsletter.subscribe("reader@example.com");
        PlaywrightAssertions.assertThat(newsletter.statusMessage()).isVisible();
        PlaywrightAssertions.assertThat(newsletter.statusMessage()).not().isEmpty();
        page.close();
    }
}
