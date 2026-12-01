package net.taptech.jcrawler.cli.commands;

import net.taptech.jcrawler.cli.CliSupport;
import net.taptech.jcrawler.core.JcrawlerVersion;
import net.taptech.jcrawler.templates.TemplateCatalog;
import net.taptech.jcrawler.templates.TemplateInfo;
import org.springframework.shell.core.command.annotation.Argument;
import org.springframework.shell.core.command.annotation.Command;
import org.springframework.shell.core.command.annotation.Option;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * {@code jcrawler create <name> [--template jsoup]}: scaffolds a Maven project from a bundled template.
 *
 * <p>Ported from packages/cli/src/commands/CreateProjectCommand.ts (Maven projects instead of npm).
 */
@Component
public class CreateCommand {

    private final TemplateCatalog catalog;

    public CreateCommand() {
        this(new TemplateCatalog());
    }

    CreateCommand(TemplateCatalog catalog) {
        this.catalog = catalog;
    }

    @Command(name = "create", description = "Create a new crawler project from a template")
    public String create(
            @Argument(index = 0, description = "Project (artifact) name, also the directory name") String name,
            @Option(longName = "template", defaultValue = "jsoup", description = "Template name; see 'templates'") String template,
            @Option(longName = "group-id", defaultValue = "com.example", description = "Maven groupId") String groupId,
            @Option(longName = "package", defaultValue = "", description = "Java package (default: <group-id>.<name>)") String packageName,
            @Option(longName = "dir", defaultValue = "", description = "Destination directory (default: ./<name>)") String dir) {
        if (name == null || !name.matches("[a-zA-Z0-9][a-zA-Z0-9._-]*")) {
            throw new IllegalArgumentException("Project name must start with a letter or digit and contain only letters, digits, '.', '_' or '-': " + name);
        }
        String pkg = CliSupport.blankToEmpty(packageName).orElseGet(() -> groupId + "." + toPackageSegment(name));
        Path destination = CliSupport.blankToEmpty(dir).map(Path::of).orElse(Path.of(name)).toAbsolutePath();
        String chosen = catalog.find(template).map(TemplateInfo::name).orElseGet(() ->
                catalog.list().size() == 1 ? catalog.list().get(0).name() : template);
        List<Path> written = catalog.render(chosen, new TemplateCatalog.Variables(groupId, name, pkg, JcrawlerVersion.get()), destination);
        return "Project '" + name + "' created from template '" + chosen + "' in " + destination + " (" + written.size() + " files).\n"
                + "Next: cd " + destination.getFileName() + " && ./mvnw -q compile exec:java   (or: jcrawler run)";
    }

    @Command(name = "templates", description = "List the available project templates")
    public String templates() {
        StringBuilder sb = new StringBuilder();
        for (TemplateInfo t : catalog.list()) {
            sb.append(String.format("%-12s %s%n", t.name(), t.description()));
        }
        return sb.toString().stripTrailing();
    }

    static String toPackageSegment(String name) {
        String segment = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "");
        if (segment.isEmpty() || Character.isDigit(segment.charAt(0))) {
            segment = "app" + segment;
        }
        return segment;
    }
}
