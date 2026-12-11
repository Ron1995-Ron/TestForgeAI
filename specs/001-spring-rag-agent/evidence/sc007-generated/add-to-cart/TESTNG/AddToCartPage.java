package com.testforge.automation;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;

public class AddToCartPage {
    private final Page page;
    private final Locator quantityInput;
    private final Locator addToCartButton;
    private final Locator statusMessage;

    public AddToCartPage(Page page) {
        this.page = page;
        this.quantityInput = page.getByLabel("Quantity");
        this.addToCartButton = page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Add to cart"));
        this.statusMessage = page.getByRole(AriaRole.STATUS);
    }

    public void open(String url) {
        page.navigate(url);
    }

    public void setQuantity(int quantity) {
        quantityInput.fill(String.valueOf(quantity));
    }

    public void clickAddToCart() {
        addToCartButton.click();
    }

    public Locator statusMessage() {
        return statusMessage;
    }
}
