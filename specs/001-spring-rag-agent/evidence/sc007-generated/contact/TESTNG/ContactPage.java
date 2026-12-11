package com.testforge.automation;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;

public class ContactPage {
    private final Page page;

    private final Locator nameField;
    private final Locator emailField;
    private final Locator messageField;
    private final Locator sendButton;

    public ContactPage(Page page) {
        this.page = page;
        this.nameField = page.getByLabel("Name");
        this.emailField = page.getByLabel("Email");
        this.messageField = page.getByLabel("Message");
        this.sendButton = page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send message"));
    }

    public void navigate(String url) {
        page.navigate(url);
    }

    public void fillForm(String name, String email, String message) {
        nameField.fill(name);
        emailField.fill(email);
        messageField.fill(message);
    }

    public void submit() {
        sendButton.click();
    }

    public Locator statusMessage() {
        // Status region is not in the interactive element list; located by its ARIA live role.
        return page.getByRole(AriaRole.STATUS);
    }
}
