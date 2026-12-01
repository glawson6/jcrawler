package net.taptech.jcrawler.cli.commands;

import net.taptech.jcrawler.core.JcrawlerVersion;
import org.springframework.shell.core.command.annotation.Command;
import org.springframework.stereotype.Component;

/**
 * Prints the jcrawler version.
 */
@Component
public class VersionCommand {

    @Command(name = "version", description = "Print the jcrawler version")
    public String version() {
        return "jcrawler " + JcrawlerVersion.get()
                + " (Java " + Runtime.version() + ")";
    }
}
