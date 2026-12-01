package net.taptech.jcrawler.templates;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Bundled project templates for {@code jcrawler create}. Templates live under {@code templates/<name>/} on the
 * classpath and are listed in {@code templates/manifest.json}; rendering substitutes {@code __GROUP_ID__},
 * {@code __ARTIFACT_ID__}, {@code __PACKAGE__}, {@code __PACKAGE_PATH__} and {@code __JCRAWLER_VERSION__} in
 * file paths and text contents. Dotfiles are stored with a leading underscore ({@code _gitignore}) because the
 * Maven resources plugin drops them, and are renamed on render. Spring-free so other tools (JaiClaw) can reuse it.
 *
 * <p>Ported from packages/templates and packages/cli/src/commands/create.ts (the manifest-driven part).
 */
public final class TemplateCatalog {

    public static final String MANIFEST = "templates/manifest.json";

    private static final Pattern PLACEHOLDER = Pattern.compile("__(GROUP_ID|ARTIFACT_ID|PACKAGE|PACKAGE_PATH|JCRAWLER_VERSION)__");

    private final ClassLoader loader;
    private final List<TemplateInfo> templates;

    public TemplateCatalog() {
        this(TemplateCatalog.class.getClassLoader());
    }

    public TemplateCatalog(ClassLoader loader) {
        this.loader = loader;
        this.templates = loadManifest();
    }

    public List<TemplateInfo> list() {
        return templates;
    }

    public Optional<TemplateInfo> find(String name) {
        return templates.stream().filter(t -> t.name().equals(name)).findFirst();
    }

    /** Variables for rendering. */
    public record Variables(String groupId, String artifactId, String packageName, String jcrawlerVersion) {

        public Variables {
            if (groupId == null || groupId.isBlank()) throw new IllegalArgumentException("groupId is required");
            if (artifactId == null || artifactId.isBlank()) throw new IllegalArgumentException("artifactId is required");
            if (packageName == null || !packageName.matches("[a-zA-Z_][a-zA-Z0-9_]*(\\.[a-zA-Z_][a-zA-Z0-9_]*)*")) {
                throw new IllegalArgumentException("packageName must be a valid Java package: " + packageName);
            }
            jcrawlerVersion = jcrawlerVersion == null ? "0.1.0-SNAPSHOT" : jcrawlerVersion;
        }

        Map<String, String> asMap() {
            Map<String, String> m = new LinkedHashMap<>();
            m.put("GROUP_ID", groupId);
            m.put("ARTIFACT_ID", artifactId);
            m.put("PACKAGE", packageName);
            m.put("PACKAGE_PATH", packageName.replace('.', '/'));
            m.put("JCRAWLER_VERSION", jcrawlerVersion);
            return m;
        }
    }

    /** Renders the template into {@code destination} (created if missing; must be empty). Returns written paths. */
    public List<Path> render(String templateName, Variables variables, Path destination) {
        TemplateInfo template = find(templateName)
                .orElseThrow(() -> new IllegalArgumentException("Unknown template '" + templateName + "'. Available: "
                        + templates.stream().map(TemplateInfo::name).toList()));
        try {
            if (Files.exists(destination)) {
                try (var entries = Files.list(destination)) {
                    if (entries.findAny().isPresent()) {
                        throw new IllegalStateException("Destination directory is not empty: " + destination);
                    }
                }
            }
            Files.createDirectories(destination);
            Map<String, String> vars = variables.asMap();
            List<Path> written = new ArrayList<>();
            for (String file : template.files()) {
                String resource = "templates/" + template.name() + "/" + file;
                try (InputStream in = loader.getResourceAsStream(resource)) {
                    if (in == null) {
                        throw new IllegalStateException("Template resource missing: " + resource);
                    }
                    String content = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                    Path target = destination.resolve(targetName(substitute(file, vars))).normalize();
                    if (!target.startsWith(destination.normalize())) {
                        throw new IllegalStateException("Template file escapes destination: " + file);
                    }
                    Files.createDirectories(target.getParent());
                    Files.writeString(target, substitute(content, vars), StandardCharsets.UTF_8);
                    written.add(target);
                }
            }
            return written;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** {@code dir/_gitignore} becomes {@code dir/.gitignore}. */
    static String targetName(String file) {
        int slash = file.lastIndexOf('/');
        String name = file.substring(slash + 1);
        if (name.startsWith("_") && name.length() > 1) {
            name = "." + name.substring(1);
        }
        return file.substring(0, slash + 1) + name;
    }

    static String substitute(String text, Map<String, String> vars) {
        Matcher m = PLACEHOLDER.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            m.appendReplacement(sb, Matcher.quoteReplacement(vars.getOrDefault(m.group(1), m.group())));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private List<TemplateInfo> loadManifest() {
        try (InputStream in = loader.getResourceAsStream(MANIFEST)) {
            if (in == null) {
                throw new IllegalStateException("Template manifest not found on the classpath: " + MANIFEST);
            }
            return parseManifest(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Minimal JSON reading for the manifest shape, so this module stays dependency-free. */
    static List<TemplateInfo> parseManifest(String json) {
        List<TemplateInfo> out = new ArrayList<>();
        Matcher entry = Pattern.compile("\\{\\s*\"name\"\\s*:\\s*\"([^\"]+)\"\\s*,\\s*\"description\"\\s*:\\s*\"([^\"]*)\"\\s*,\\s*\"files\"\\s*:\\s*\\[([^\\]]*)]\\s*}").matcher(json);
        while (entry.find()) {
            List<String> files = new ArrayList<>();
            Matcher f = Pattern.compile("\"([^\"]+)\"").matcher(entry.group(3));
            while (f.find()) {
                files.add(f.group(1));
            }
            out.add(new TemplateInfo(entry.group(1), entry.group(2), List.copyOf(files)));
        }
        if (out.isEmpty()) {
            throw new IllegalStateException("Template manifest contains no templates");
        }
        return List.copyOf(out);
    }
}
