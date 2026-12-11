package com.testforge.automation;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;

public class SearchPage {
    private final Page page;

    public SearchPage(Page page) {
        this.page = page;
    }

    private Locator searchInput() {
        return page.getByRole(AriaRole.SEARCHBOX, new Page.GetByRoleOptions().setName("Search term"));
    }

    private Locator searchButton() {
        return page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Search"));
    }

    private Locator statusMessage() {
        return page.getByRole(AriaRole.STATUS);
    }

    public void open(String url) {
        page.navigate(url);
    }

    public void searchFor(String term) {
        searchInput().fill(term);
        searchButton().click();
    }

    public Locator status() {
        return statusMessage();
    }
}
