package net.taptech.jcrawler.basic.router;

import net.taptech.jcrawler.basic.crawler.CrawlingContext;
import net.taptech.jcrawler.basic.crawler.RequestHandler;
import net.taptech.jcrawler.basic.errors.MissingRouteException;
import net.taptech.jcrawler.request.Request;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Label-based request router that itself is a {@link RequestHandler}: validates {@code userData} for the label,
 * runs middlewares in registration order, then the route's handler (or the default route).
 *
 * <p>Ported from packages/basic-crawler/src/internals/router.ts.
 */
public final class Router<C extends CrawlingContext> implements RequestHandler<C> {

    private static final String DEFAULT = "\u0000default-route";

    private final Map<String, RequestHandler<? super C>> routes = new LinkedHashMap<>();
    private final Map<String, Duration> timeouts = new LinkedHashMap<>();
    private final Map<String, UserDataValidator> schemas = new LinkedHashMap<>();
    private final List<RequestHandler<? super C>> middlewares = new ArrayList<>();

    private Router() {
    }

    public static <C extends CrawlingContext> Router<C> create() {
        return new Router<>();
    }

    public Router<C> addHandler(String label, RequestHandler<? super C> handler) {
        return addHandler(label, handler, RouteOptions.none());
    }

    public Router<C> addHandler(String label, RequestHandler<? super C> handler, RouteOptions options) {
        if (label == null || label.isEmpty()) {
            throw new IllegalArgumentException("label must not be empty");
        }
        register(label, handler, options);
        return this;
    }

    public Router<C> addDefaultHandler(RequestHandler<? super C> handler) {
        return addDefaultHandler(handler, RouteOptions.none());
    }

    public Router<C> addDefaultHandler(RequestHandler<? super C> handler, RouteOptions options) {
        register(DEFAULT, handler, options);
        return this;
    }

    private void register(String label, RequestHandler<? super C> handler, RouteOptions options) {
        if (routes.containsKey(label)) {
            throw new IllegalStateException(DEFAULT.equals(label) ? "Default route is already defined!"
                    : "Route for label '" + label + "' is already defined!");
        }
        routes.put(label, handler);
        options.requestHandlerTimeout().ifPresent(t -> timeouts.put(label, t));
    }

    /** Registers a validator for a label's {@code userData}. */
    public Router<C> addSchema(String label, UserDataValidator validator) {
        schemas.put(label, validator);
        return this;
    }

    /** Registers a validator for requests that fall through to the default route. */
    public Router<C> addDefaultSchema(UserDataValidator validator) {
        schemas.put(DEFAULT, validator);
        return this;
    }

    /** Middleware fired before the matching handler, in registration order. */
    public Router<C> use(RequestHandler<? super C> middleware) {
        middlewares.add(middleware);
        return this;
    }

    public boolean hasRoute(String label) {
        return label != null && routes.containsKey(label);
    }

    public boolean hasDefaultRoute() {
        return routes.containsKey(DEFAULT);
    }

    public Optional<UserDataValidator> getSchema(Optional<String> label) {
        if (label.isPresent()) {
            UserDataValidator v = schemas.get(label.get());
            if (v != null) {
                return Optional.of(v);
            }
            if (routes.containsKey(label.get())) {
                return Optional.empty(); // a label with its own route is fully specified
            }
        }
        return Optional.ofNullable(schemas.get(DEFAULT));
    }

    /** The route's timeout override, falling back to the default route's. */
    public Optional<Duration> getTimeout(Optional<String> label) {
        if (label.isPresent() && routes.containsKey(label.get())) {
            return Optional.ofNullable(timeouts.get(label.get()));
        }
        return Optional.ofNullable(timeouts.get(DEFAULT));
    }

    /** The longest override any route asked for. */
    public Optional<Duration> getMaxTimeout() {
        return timeouts.values().stream().max(Duration::compareTo);
    }

    public RequestHandler<? super C> getHandler(Optional<String> label) {
        if (label.isPresent() && routes.containsKey(label.get())) {
            return routes.get(label.get());
        }
        RequestHandler<? super C> def = routes.get(DEFAULT);
        if (def != null) {
            return def;
        }
        throw new MissingRouteException("Route not found for label '" + label.orElse("undefined") + "'."
                + " You must set up a route for this label or a default route."
                + " Use `requestHandler`, `router.addHandler` or `router.addDefaultHandler`.");
    }

    @Override
    public void handle(C context) throws Exception {
        Request request = context.request();
        Optional<String> label = request.label();
        context.log().debug("Page opened. label={} url={}", label.orElse(null), request.loadedUrl().orElse(request.url()));
        Optional<UserDataValidator> schema = getSchema(label);
        if (schema.isPresent()) {
            Map<String, Object> validated = schema.get().validate(label.orElse(null), new LinkedHashMap<>(request.userData()));
            Map<String, Object> restored = new LinkedHashMap<>(validated);
            label.ifPresent(l -> restored.put("label", l));
            request.setUserData(restored);
        }
        for (RequestHandler<? super C> middleware : middlewares) {
            middleware.handle(context);
        }
        getHandler(label).handle(context);
    }
}
