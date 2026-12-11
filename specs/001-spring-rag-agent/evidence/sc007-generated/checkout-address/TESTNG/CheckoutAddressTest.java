package com.testforge.automation;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.assertions.PlaywrightAssertions;
import org.testng.annotations.AfterClass;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;

public class CheckoutAddressTest {
    private static final String STREET = "1 Main Street";
    private static final String CITY = "Springfield";
    private static final String POSTAL_CODE = "12345";

    private Playwright playwright;
    private Browser browser;
    private BrowserContext context;
    private Page page;

    @BeforeClass
    public void setUp() {
        playwright = Playwright.create();
        browser = playwright.chromium().launch();
        context = browser.newContext();
        page = context.newPage();
        page.navigate(System.getProperty("testforge.baseUrl"));
    }

    @AfterClass
    public void tearDown() {
        if (context != null) context.close();
        if (browser != null) browser.close();
        if (playwright != null) playwright.close();
    }

    @Test
    public void shippingAddressShowsStatusMessage() {
        CheckoutAddressPage checkout = new CheckoutAddressPage(page);
        checkout.enterShippingAddress(STREET, CITY, POSTAL_CODE);
        checkout.submit();
        PlaywrightAssertions.assertThat(checkout.status()).isVisible();
        PlaywrightAssertions.assertThat(checkout.status()).not().isEmpty();
    }
}
