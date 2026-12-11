package com.testforge.automation;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;

public class CheckoutAddressPage {
    private final Page page;

    public CheckoutAddressPage(Page page) {
        this.page = page;
    }

    private Locator street() {
        return page.getByLabel("Street");
    }

    private Locator city() {
        return page.getByLabel("City");
    }

    private Locator postalCode() {
        return page.getByLabel("Postal code");
    }

    private Locator continueButton() {
        return page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Continue"));
    }

    private Locator statusMessage() {
        return page.getByRole(AriaRole.STATUS);
    }

    public void enterShippingAddress(String street, String city, String postalCode) {
        street().fill(street);
        city().fill(city);
        postalCode().fill(postalCode);
    }

    public void submit() {
        continueButton().click();
    }

    public Locator status() {
        return statusMessage();
    }
}
