package net.taptech.jcrawler.cli.commands;

import net.taptech.jcrawler.cli.CliSupport;
import org.springframework.shell.core.command.annotation.Command;
import org.springframework.shell.core.command.annotation.Option;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * {@code jcrawler run [--no-purge] [--class Main]}: runs the crawler project in the current directory with Maven
 * ({@code ./mvnw} when present, else {@code mvn}), equivalent to Crawlee's {@code crawlee run} / {@code npm start}.
 */
@Component
public class RunCommand {

    @Command(name = "run", description = "Run the crawler project in the current directory")
    public String run(
            @Option(longName = "no-purge", defaultValue = "false", description = "Keep existing storage (sets CRAWLEE_PURGE_ON_START=0)") boolean noPurge,
            @Option(longName = "class", defaultValue = "", description = "Main class to run (default: the project's exec.mainClass)") String mainClass,
            @Option(longName = "dir", defaultValue = ".", description = "Project directory") String dir) throws IOException, InterruptedException {
        Path project = Path.of(dir).toAbsolutePath().normalize();
        if (!Files.exists(project.resolve("pom.xml"))) {
            throw new IllegalArgumentException("No pom.xml in " + project + ". Run this inside a project created with 'jcrawler create'.");
        }
        List<String> command = new ArrayList<>(buildCommand(project, CliSupport.blankToEmpty(mainClass).orElse(null)));
        ProcessBuilder pb = new ProcessBuilder(command).directory(project.toFile()).inheritIO();
        if (noPurge) {
            pb.environment().put("CRAWLEE_PURGE_ON_START", "0");
        }
        int exit = pb.start().waitFor();
        return exit == 0 ? null : "Crawler exited with status " + exit;
    }

    static List<String> buildCommand(Path project, String mainClass) {
        List<String> command = new ArrayList<>();
        Path wrapper = project.resolve("mvnw");
        command.add(Files.isExecutable(wrapper) ? wrapper.toString() : "mvn");
        command.add("-q");
        command.add("compile");
        command.add("exec:java");
        if (mainClass != null) {
            command.add("-Dexec.mainClass=" + mainClass);
        }
        return command;
    }
}
