package com.testforge.automation;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;

public class CheckoutAddressPage {
    private final Page page;

    private final Locator street;
    private final Locator city;
    private final Locator postalCode;
    private final Locator continueButton;
    private final Locator statusMessage;

    public CheckoutAddressPage(Page page) {
        this.page = page;
        this.street = page.getByLabel("Street");
        this.city = page.getByLabel("City");
        this.postalCode = page.getByLabel("Postal code");
        this.continueButton = page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Continue"));
        this.statusMessage = page.getByRole(AriaRole.STATUS);
    }

    public void open(String url) {
        page.navigate(url);
    }

    public void enterShippingAddress(String streetValue, String cityValue, String postalValue) {
        street.fill(streetValue);
        city.fill(cityValue);
        postalCode.fill(postalValue);
    }

    public void submit() {
        continueButton.click();
    }

    public Locator statusMessage() {
        return statusMessage;
    }
}
