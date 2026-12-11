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
    private static final String URL = "http://127.0.0.1:45513/contact.html";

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
    }

    @AfterClass
    public void tearDown() {
        if (browser != null) browser.close();
        if (playwright != null) playwright.close();
    }

    @Test
    public void sendingContactFormShowsStatusMessage() {
        contactPage.navigate(URL);
        contactPage.fillForm("Jane Tester", "jane.tester@example.com", "Hello, this is a test message.");
        contactPage.submit();

        PlaywrightAssertions.assertThat(contactPage.statusMessage()).isVisible();
        PlaywrightAssertions.assertThat(contactPage.statusMessage()).not().isEmpty();
    }
}
