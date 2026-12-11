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

public class LoginTest {
    private static final String URL = "http://127.0.0.1:45513/login.html";
    private static final String VALID_EMAIL = "qa.user@example.com";
    private static final String VALID_PASSWORD = "ValidPass123!";

    private static Playwright playwright;
    private static Browser browser;
    private Page page;
    private LoginPage loginPage;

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
        loginPage = new LoginPage(page);
        loginPage.navigate(URL);
    }

    @AfterEach
    void closePage() {
        page.close();
    }

    @Test
    void validAccountSignInShowsStatusMessage() {
        loginPage.signIn(VALID_EMAIL, VALID_PASSWORD);
        PlaywrightAssertions.assertThat(loginPage.statusMessage()).isVisible();
        PlaywrightAssertions.assertThat(loginPage.statusMessage()).not().isEmpty();
    }
}
