package com.testforge.automation;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;

public class ProfilePage {

    private final Page page;

    public ProfilePage(Page page) {
        this.page = page;
    }

    public Locator displayNameField() {
        return page.getByLabel("Display name");
    }

    public Locator bioField() {
        return page.getByLabel("Bio");
    }

    public Locator saveButton() {
        return page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Save changes"));
    }

    // The status message is not in the interactive element list, so it is located by its live-region role.
    public Locator statusMessage() {
        return page.getByRole(AriaRole.STATUS);
    }

    public void fillDisplayName(String value) {
        displayNameField().fill(value);
    }

    public void fillBio(String value) {
        bioField().fill(value);
    }

    public void save() {
        saveButton().click();
    }
}
