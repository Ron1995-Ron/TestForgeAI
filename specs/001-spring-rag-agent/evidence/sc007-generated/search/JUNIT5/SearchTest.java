package com.testforge.automation;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.assertions.PlaywrightAssertions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class SearchTest {
    private static final String URL = "http://127.0.0.1:45513/search.html";

    private static Playwright playwright;
    private static Browser browser;
    private Page page;
    private SearchPage searchPage;

    @BeforeAll
    static void launchBrowser() {
        playwright = Playwright.create();
        browser = playwright.chromium().launch();
    }

    @AfterAll
    static void closeBrowser() {
        browser.close();
        playwright.close();
    }

    @BeforeEach
    void createPage() {
        page = browser.newPage();
        searchPage = new SearchPage(page);
        searchPage.open(URL);
    }

    @AfterEach
    void closePage() {
        page.close();
    }

    @Test
    void searchForProductTermShowsStatusMessage() {
        searchPage.searchFor("laptop");
        PlaywrightAssertions.assertThat(searchPage.statusMessage()).isVisible();
        PlaywrightAssertions.assertThat(searchPage.statusMessage()).not().isEmpty();
    }
}
