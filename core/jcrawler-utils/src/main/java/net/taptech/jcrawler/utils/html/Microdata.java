package net.taptech.jcrawler.utils.html;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;

/**
 * Extracts schema.org microdata following the WHATWG microdata processing model.
 *
 * <p>Ported from {@code packages/utils/src/internals/extract-microdata.ts}. Each item is a map with optional
 * {@code type} (list of strings), optional {@code id} and {@code properties} (map of name to a string, a nested
 * item map, or a list of those when the property repeats).
 */
public final class Microdata {

    private Microdata() {
    }

    public static List<Map<String, Object>> extract(String html) {
        return extract(Jsoup.parse(html == null ? "" : html));
    }

    public static List<Map<String, Object>> extract(Document document) {
        Context context = new Context(document);
        List<Map<String, Object>> items = new ArrayList<>();
        for (Element element : document.select("[itemscope]")) {
            if (!element.hasAttr("itemprop") && !isInsideTemplate(element)) {
                items.add(parseItem(context, element, new HashSet<>()));
            }
        }
        return items;
    }

    private static final class Context {
        private final Document document;
        private Map<String, Element> idIndex;
        private Map<Element, Integer> treeOrder;

        private Context(Document document) {
            this.document = document;
        }

        private Map<String, Element> idIndex() {
            if (idIndex == null) {
                idIndex = new HashMap<>();
                for (Element element : document.select("[id]")) {
                    String id = element.attr("id");
                    if (!idIndex.containsKey(id) && !isInsideTemplate(element)) {
                        idIndex.put(id, element);
                    }
                }
            }
            return idIndex;
        }

        private Map<Element, Integer> treeOrder() {
            if (treeOrder == null) {
                treeOrder = new IdentityHashMap<>();
                for (Element element : document.getAllElements()) {
                    treeOrder.put(element, treeOrder.size());
                }
            }
            return treeOrder;
        }
    }

    private static Map<String, Object> parseItem(Context context, Element element, Set<Element> ancestors) {
        Map<String, Object> item = new LinkedHashMap<>();
        List<String> type = uniqueTokens(element.attr("itemtype"));
        String id = element.hasAttr("itemid") ? element.attr("itemid") : null;
        if (!type.isEmpty()) {
            item.put("type", type);
        }
        if (id != null && !id.isEmpty()) {
            item.put("id", id.trim());
        }
        Map<String, Object> properties = new LinkedHashMap<>();
        item.put("properties", properties);

        ancestors.add(element);
        for (Element propertyElement : collectPropertyElements(context, element)) {
            Object value = getPropertyValue(context, propertyElement, ancestors);
            for (String name : uniqueTokens(propertyElement.attr("itemprop"))) {
                addProperty(properties, name, value);
            }
        }
        ancestors.remove(element);
        return item;
    }

    private static List<Element> collectPropertyElements(Context context, Element scope) {
        List<Element> elements = new ArrayList<>();
        Set<Element> visited = new HashSet<>();
        collectFromNodes(scope.childNodes(), elements, visited);
        int ownCount = elements.size();
        for (String id : uniqueTokens(scope.attr("itemref"))) {
            Element referenced = context.idIndex().get(id);
            if (referenced != null) {
                collectFromNodes(List.of(referenced), elements, visited);
            }
        }
        if (elements.size() > ownCount) {
            Map<Element, Integer> order = context.treeOrder();
            elements.sort((a, b) -> Integer.compare(order.getOrDefault(a, 0), order.getOrDefault(b, 0)));
        }
        return elements;
    }

    private static void collectFromNodes(List<? extends Node> nodes, List<Element> elements, Set<Element> visited) {
        for (Node node : nodes) {
            if (!(node instanceof Element element) || visited.contains(element)) {
                continue;
            }
            visited.add(element);
            if (element.hasAttr("itemprop")) {
                elements.add(element);
            }
            if (!element.hasAttr("itemscope") && !"template".equalsIgnoreCase(element.tagName())) {
                collectFromNodes(element.childNodes(), elements, visited);
            }
        }
    }

    private static boolean isInsideTemplate(Element element) {
        for (Element parent = element.parent(); parent != null; parent = parent.parent()) {
            if ("template".equalsIgnoreCase(parent.tagName())) {
                return true;
            }
        }
        return false;
    }

    private static Object getPropertyValue(Context context, Element element, Set<Element> ancestors) {
        if (element.hasAttr("itemscope")) {
            if (ancestors.contains(element)) {
                Map<String, Object> empty = new LinkedHashMap<>();
                empty.put("properties", new LinkedHashMap<String, Object>());
                return empty;
            }
            return parseItem(context, element, ancestors);
        }
        String tag = element.tagName().toLowerCase(Locale.ROOT);
        switch (tag) {
            case "meta":
                return element.attr("content");
            case "audio":
            case "embed":
            case "iframe":
            case "img":
            case "source":
            case "track":
            case "video":
                return element.attr("src");
            case "a":
            case "area":
            case "link":
                return element.attr("href");
            case "object":
                return element.attr("data");
            case "data":
            case "meter":
                return element.attr("value");
            case "time":
                return element.hasAttr("datetime") ? element.attr("datetime") : collapsedText(element);
            default:
                return collapsedText(element);
        }
    }

    private static String collapsedText(Element element) {
        return element.text().replaceAll("\\s+", " ").trim();
    }

    @SuppressWarnings("unchecked")
    private static void addProperty(Map<String, Object> properties, String name, Object value) {
        Object existing = properties.get(name);
        if (existing == null) {
            properties.put(name, value);
        } else if (existing instanceof List<?> list) {
            ((List<Object>) list).add(value);
        } else {
            List<Object> list = new ArrayList<>();
            list.add(existing);
            list.add(value);
            properties.put(name, list);
        }
    }

    private static List<String> uniqueTokens(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        Set<String> tokens = new LinkedHashSet<>();
        for (String token : value.trim().split("\\s+")) {
            if (!token.isEmpty()) {
                tokens.add(token);
            }
        }
        return new ArrayList<>(tokens);
    }
}
