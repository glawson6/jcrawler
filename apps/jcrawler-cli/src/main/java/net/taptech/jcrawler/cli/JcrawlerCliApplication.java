package net.taptech.jcrawler.cli;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Entry point of the jcrawler command-line tool (Spring Shell).
 *
 * <p>With arguments it runs that one command and exits; without arguments it opens the interactive
 * shell. Spring Shell 4 picks its runner solely from {@code spring.shell.interactive.enabled}, so the
 * flag is derived here from the presence of arguments unless the caller set it explicitly.
 */
@SpringBootApplication(scanBasePackages = "net.taptech.jcrawler.cli")
public class JcrawlerCliApplication {

    static final String INTERACTIVE_PROPERTY = "spring.shell.interactive.enabled";

    public static void main(String[] args) {
        if (System.getProperty(INTERACTIVE_PROPERTY) == null && System.getenv("SPRING_SHELL_INTERACTIVE_ENABLED") == null) {
            System.setProperty(INTERACTIVE_PROPERTY, Boolean.toString(args.length == 0));
        }
        SpringApplication.run(JcrawlerCliApplication.class, args);
    }
}
