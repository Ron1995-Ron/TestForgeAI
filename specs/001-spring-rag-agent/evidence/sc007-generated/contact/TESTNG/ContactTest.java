package com.testforge.automation;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.assertions.PlaywrightAssertions;
import org.testng.annotations.AfterClass;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;

public class ContactTest {

    private static final String NAME = "Test User";
    private static final String EMAIL = "test.user@example.com";
    private static final String MESSAGE = "This is an automated test message.";

    private Playwright playwright;
    private Browser browser;
    private Page page;
    private ContactPage contactPage;

    @BeforeClass
    public void setUp() {
        playwright = Playwright.create();
        browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true));
        page = browser.newPage();
        contactPage = new ContactPage(page);
        contactPage.open(System.getProperty("testforge.baseUrl"));
    }

    @Test
    public void sendingContactFormShowsStatusMessage() {
        contactPage.fillForm(NAME, EMAIL, MESSAGE);
        contactPage.submit();
        PlaywrightAssertions.assertThat(contactPage.getStatusMessage()).isVisible();
        PlaywrightAssertions.assertThat(contactPage.getStatusMessage()).not().isEmpty();
    }

    @AfterClass(alwaysRun = true)
    public void tearDown() {
        if (browser != null) {
            browser.close();
        }
        if (playwright != null) {
            playwright.close();
        }
    }
}
