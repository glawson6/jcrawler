package net.taptech.jcrawler.cli.commands;

import net.taptech.jcrawler.cli.CliSupport;
import org.springframework.shell.core.command.annotation.Command;
import org.springframework.shell.core.command.annotation.Option;
import org.springframework.stereotype.Component;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * {@code jcrawler install browsers}: downloads the Playwright browsers matching the bundled Playwright version
 * (runs {@code playwright install} through the bundled driver, in-process, without {@code System.exit}).
 *
 * <p>Ported from packages/cli/src/commands/InstallPlaywrightBrowsersCommand.ts.
 */
@Component
public class InstallBrowsersCommand {

    static final String DRIVER_CLASS = "com.microsoft.playwright.impl.driver.Driver";

    @Command(name = "install browsers", alias = "install-browsers", description = "Install the Playwright browsers used by --browser crawls")
    public String install(
            @Option(longName = "browser", defaultValue = "", description = "chromium, firefox, webkit (comma-separated); default: all") String browser,
            @Option(longName = "with-deps", defaultValue = "false", description = "Also install OS dependencies (Linux)") boolean withDeps,
            @Option(longName = "force", defaultValue = "false", description = "Install even when CRAWLEE_SKIP_BROWSER_INSTALL is set") boolean force) throws Exception {
        if (!force && (isTruthy(System.getenv("CRAWLEE_SKIP_BROWSER_INSTALL")) || isTruthy(System.getenv("JCRAWLER_SKIP_BROWSER_INSTALL")))) {
            return "Skipping browser installation because CRAWLEE_SKIP_BROWSER_INSTALL is set (use --force to override).";
        }
        List<String> args = new ArrayList<>();
        args.add("install");
        if (withDeps) {
            args.add("--with-deps");
        }
        args.addAll(CliSupport.commaList(browser));
        int exit = runPlaywrightCli(args);
        return exit == 0 ? "Browsers installed." : "playwright install exited with status " + exit;
    }

    static boolean isTruthy(String value) {
        return value != null && !value.isBlank() && !value.equals("0") && !value.equalsIgnoreCase("false");
    }

    /** Uses the driver bundled with Playwright for Java; reflection keeps the compile-time dependency optional. */
    static int runPlaywrightCli(List<String> args) throws Exception {
        Class<?> driverClass;
        try {
            driverClass = Class.forName(DRIVER_CLASS);
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("Playwright for Java is not on the class path; add jcrawler-playwright.", e);
        }
        Method ensure = driverClass.getMethod("ensureDriverInstalled", Map.class, boolean.class);
        Object driver = ensure.invoke(null, Map.of(), false);
        Method create = driverClass.getMethod("createProcessBuilder");
        ProcessBuilder pb = (ProcessBuilder) create.invoke(driver);
        pb.command().addAll(args);
        pb.inheritIO();
        return pb.start().waitFor();
    }
}
