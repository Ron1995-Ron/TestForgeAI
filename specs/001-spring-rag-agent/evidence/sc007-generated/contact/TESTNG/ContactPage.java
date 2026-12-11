package com.testforge.automation;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;

public class ContactPage {

    private final Page page;

    public ContactPage(Page page) {
        this.page = page;
    }

    private Locator nameField() {
        return page.getByLabel("Name");
    }

    private Locator emailField() {
        return page.getByLabel("Email");
    }

    private Locator messageField() {
        return page.getByLabel("Message");
    }

    private Locator sendButton() {
        return page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send message"));
    }

    private Locator statusMessage() {
        return page.getByRole(AriaRole.STATUS);
    }

    public void open(String url) {
        page.navigate(url);
    }

    public void fillForm(String name, String email, String message) {
        nameField().fill(name);
        emailField().fill(email);
        messageField().fill(message);
    }

    public void submit() {
        sendButton().click();
    }

    public Locator getStatusMessage() {
        return statusMessage();
    }
}
