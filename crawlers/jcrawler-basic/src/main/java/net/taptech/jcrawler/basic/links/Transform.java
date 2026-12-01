package net.taptech.jcrawler.basic.links;

import net.taptech.jcrawler.request.RequestOptions;

/** Result of a {@link RequestTransform}. */
public sealed interface Transform {

    record Unchanged() implements Transform {
    }

    record Replace(RequestOptions options) implements Transform {
    }

    record Skip() implements Transform {
    }

    Transform UNCHANGED = new Unchanged();
    Transform SKIP = new Skip();

    static Transform replace(RequestOptions options) {
        return new Replace(options);
    }
}
