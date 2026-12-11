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
    private static final String URL = "http://127.0.0.1:45513/signup.html";
    private Playwright playwright;
    private Browser browser;
    private Page page;
    private SignupPage signupPage;

    @BeforeClass
    public void setUp() {
        playwright = Playwright.create();
        browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true));
        page = browser.newPage();
        signupPage = new SignupPage(page);
    }

    @AfterClass(alwaysRun = true)
    public void tearDown() {
        if (browser != null) browser.close();
        if (playwright != null) playwright.close();
    }

    @Test
    public void submittingSignupFormShowsStatusMessage() {
        signupPage.navigate(URL);
        signupPage.fillForm("Jane Doe", "jane.doe@example.com", "CorrectHorse42!");
        signupPage.submit();
        PlaywrightAssertions.assertThat(signupPage.getStatusMessage()).isVisible();
        PlaywrightAssertions.assertThat(signupPage.getStatusMessage()).not().isEmpty();
    }
}
