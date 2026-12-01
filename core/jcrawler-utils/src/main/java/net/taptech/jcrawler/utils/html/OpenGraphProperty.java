package net.taptech.jcrawler.utils.html;

import java.util.List;
import java.util.Objects;

/**
 * An Open Graph property to extract: the {@code meta[property]} name, the output key and nested children.
 *
 * <p>Ported from {@code packages/utils/src/internals/open-graph-parser.ts} ({@code OpenGraphProperty}).
 */
public record OpenGraphProperty(String name, String outputName, List<OpenGraphProperty> children) {

    public OpenGraphProperty {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(outputName, "outputName");
        children = children == null ? List.of() : List.copyOf(children);
    }

    public static OpenGraphProperty of(String name, String outputName, OpenGraphProperty... children) {
        return new OpenGraphProperty(name, outputName, List.of(children));
    }
}
