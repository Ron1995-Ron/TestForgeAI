package com.testforge.automation;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.assertions.PlaywrightAssertions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.microsoft.playwright.Page;

public class SearchTest {
    private static final String PRODUCT_TERM = "laptop";

    private static Playwright playwright;
    private static Browser browser;
    private com.microsoft.playwright.BrowserContext context;
    private Page page;
    private SearchPage searchPage;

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
    void createContext() {
        context = browser.newContext();
        page = context.newPage();
        searchPage = new SearchPage(page);
        searchPage.open(System.getProperty("testforge.baseUrl"));
    }

    @AfterEach
    void closeContext() {
        context.close();
    }

    @Test
    void searchForProductShowsStatusMessage() {
        searchPage.searchFor(PRODUCT_TERM);
        PlaywrightAssertions.assertThat(searchPage.status()).isVisible();
        PlaywrightAssertions.assertThat(searchPage.status()).not().isEmpty();
    }
}
