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

    public Locator statusMessage() {
        return page.getByRole(AriaRole.STATUS);
    }

    public void open(String url) {
        page.navigate(url);
    }

    public void fillProfile(String displayName, String bio) {
        displayNameField().fill(displayName);
        bioField().fill(bio);
    }

    public void save() {
        saveButton().click();
    }
}
