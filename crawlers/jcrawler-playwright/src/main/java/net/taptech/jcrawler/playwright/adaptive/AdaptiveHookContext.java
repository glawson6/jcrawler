package net.taptech.jcrawler.playwright.adaptive;

import com.microsoft.playwright.Page;
import net.taptech.jcrawler.basic.crawler.CrawlingContext;
import net.taptech.jcrawler.browser.NavigationOptions;

import java.util.Optional;

/** What pre/post-navigation hooks of the adaptive crawler see: the page and goto options exist only in browser attempts. */
public interface AdaptiveHookContext extends CrawlingContext {
    Optional<Page> page();

    Optional<NavigationOptions> gotoOptions();
}
