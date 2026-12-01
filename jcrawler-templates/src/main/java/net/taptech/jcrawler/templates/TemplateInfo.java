package net.taptech.jcrawler.templates;

import java.util.List;

/** One project template from the bundled manifest. */
public record TemplateInfo(String name, String description, List<String> files) {
}
