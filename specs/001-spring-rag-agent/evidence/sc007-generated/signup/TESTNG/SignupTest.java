package com.testforge.automation;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.assertions.PlaywrightAssertions;
import org.testng.annotations.AfterClass;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;

public class SignupTest {
    private static final String FULL_NAME = "Test User";
    private static final String EMAIL = "test.user@example.com";
    private static final String PASSWORD = "Str0ngPassword!2024";

    private Playwright playwright;
    private Browser browser;
    private Page page;
    private SignupPage signupPage;

    @BeforeClass
    public void setUp() {
        playwright = Playwright.create();
        browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true));
        page = browser.newPage();
        page.navigate(System.getProperty("testforge.baseUrl"));
        signupPage = new SignupPage(page);
    }

    @AfterClass
    public void tearDown() {
        if (browser != null) {
            browser.close();
        }
        if (playwright != null) {
            playwright.close();
        }
    }

    @Test
    public void submittingSignupFormShowsStatusMessage() {
        signupPage.fillForm(FULL_NAME, EMAIL, PASSWORD);
        signupPage.submit();
        PlaywrightAssertions.assertThat(signupPage.statusMessage()).isVisible();
        PlaywrightAssertions.assertThat(signupPage.statusMessage()).not().isEmpty();
    }
}
