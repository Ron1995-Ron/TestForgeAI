package com.testforge.automation;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.assertions.PlaywrightAssertions;
import org.testng.annotations.AfterClass;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;

public class CheckoutAddressTest {
    private static final String URL = "http://127.0.0.1:45513/checkout-address.html";

    private Playwright playwright;
    private Browser browser;
    private Page page;
    private CheckoutAddressPage checkoutPage;

    @BeforeClass
    public void setUp() {
        playwright = Playwright.create();
        browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true));
        page = browser.newPage();
        checkoutPage = new CheckoutAddressPage(page);
    }

    @AfterClass
    public void tearDown() {
        if (browser != null) browser.close();
        if (playwright != null) playwright.close();
    }

    @Test
    public void enteringShippingAddressShowsStatusMessage() {
        checkoutPage.open(URL);
        checkoutPage.enterShippingAddress("1 Main Street", "Springfield", "12345");
        checkoutPage.submit();
        PlaywrightAssertions.assertThat(checkoutPage.statusMessage()).isVisible();
        PlaywrightAssertions.assertThat(checkoutPage.statusMessage()).not().isEmpty();
    }
}
