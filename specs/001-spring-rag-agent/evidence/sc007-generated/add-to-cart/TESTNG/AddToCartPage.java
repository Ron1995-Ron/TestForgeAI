package com.testforge.automation;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;

public class AddToCartPage {
    private final Page page;

    public AddToCartPage(Page page) {
        this.page = page;
    }

    public Locator quantityInput() {
        return page.getByLabel("Quantity");
    }

    public Locator addToCartButton() {
        return page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Add to cart"));
    }

    public Locator statusMessage() {
        return page.getByRole(AriaRole.STATUS);
    }

    public void setQuantity(String quantity) {
        quantityInput().fill(quantity);
    }

    public void addToCart() {
        addToCartButton().click();
    }
}
