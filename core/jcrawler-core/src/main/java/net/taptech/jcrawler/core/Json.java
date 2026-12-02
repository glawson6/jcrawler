package net.taptech.jcrawler.core;

import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.JsonParser;
import tools.jackson.core.json.JsonReadFeature;
import tools.jackson.core.util.DefaultIndenter;
import tools.jackson.core.util.DefaultPrettyPrinter;
import tools.jackson.core.util.Separators;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

/**
 * Shared Jackson 3 mappers. Dates serialize as {@code yyyy-MM-dd'T'HH:mm:ss.SSS'Z'} (the JavaScript
 * {@code toISOString()} shape) and pretty printing matches {@code JSON.stringify(value, null, 2)}, so
 * files written by jcrawler are byte-compatible with Crawlee's storage.
 */
public final class Json {

    public static final DateTimeFormatter ISO_MILLIS =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    /**
     * The timestamp shape of Crawlee's native file-system storage ({@code __metadata__.json}, request files):
     * microsecond precision with an explicit {@code +00:00} offset, e.g. {@code 2026-12-02T01:52:23.932220+00:00}.
     */
    public static final DateTimeFormatter CRAWLEE_TIMESTAMP =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSSSS'+00:00'").withZone(ZoneOffset.UTC);

    public static String formatCrawleeTimestamp(Instant instant) {
        return CRAWLEE_TIMESTAMP.format(instant);
    }

    /** Parses both {@code ...SSSZ} and {@code ...SSSSSS+00:00} (any ISO offset) timestamps, or epoch millis. */
    public static Instant parseTimestamp(String text) {
        String t = text.trim();
        if (t.matches("-?\\d+")) {
            return Instant.ofEpochMilli(Long.parseLong(t));
        }
        return Instant.parse(t);
    }

    private static final JsonMapper MAPPER = baseBuilder().build();
    private static final JsonMapper LENIENT = baseBuilder()
            .enable(JsonReadFeature.ALLOW_JAVA_COMMENTS)
            .enable(JsonReadFeature.ALLOW_TRAILING_COMMA)
            .enable(JsonReadFeature.ALLOW_UNQUOTED_PROPERTY_NAMES)
            .enable(JsonReadFeature.ALLOW_SINGLE_QUOTES)
            .build();

    private Json() {
    }

    private static JsonMapper.Builder baseBuilder() {
        SimpleModule module = new SimpleModule("jcrawler-dates");
        module.addSerializer(Instant.class, new InstantSerializer());
        module.addDeserializer(Instant.class, new InstantDeserializer());
        return JsonMapper.builder().addModule(module);
    }

    /** Strict mapper used for everything jcrawler writes. */
    public static JsonMapper mapper() {
        return MAPPER;
    }

    /** Lenient mapper (comments, trailing commas, unquoted names) for reading config files and KVS JSON. */
    public static JsonMapper lenientMapper() {
        return LENIENT;
    }

    public static String stringify(Object value) {
        return MAPPER.writeValueAsString(value);
    }

    /** {@code JSON.stringify(value, null, 2)}: two-space indent, arrays one element per line, {@code "k": v}. */
    public static String prettyStringify(Object value) {
        return MAPPER.writer().with(prettyPrinter()).writeValueAsString(value);
    }

    public static DefaultPrettyPrinter prettyPrinter() {
        DefaultIndenter indenter = new DefaultIndenter("  ", "\n");
        Separators separators = Separators.createDefaultInstance()
                .withObjectNameValueSpacing(Separators.Spacing.AFTER)
                .withObjectEmptySeparator("")
                .withArrayEmptySeparator("");
        return new DefaultPrettyPrinter(separators)
                .withObjectIndenter(indenter)
                .withArrayIndenter(indenter);
    }

    public static <T> T parse(String json, Class<T> type) {
        return MAPPER.readValue(json, type);
    }

    public static JsonNode parseTree(String json) {
        return MAPPER.readTree(json);
    }

    public static JsonNode parseTreeLenient(String json) {
        return LENIENT.readTree(json);
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> parseMap(String json) {
        return MAPPER.readValue(json, Map.class);
    }

    @SuppressWarnings("unchecked")
    public static List<Object> parseList(String json) {
        return MAPPER.readValue(json, List.class);
    }

    /** Deep copy through JSON (drops anything not JSON-representable), like Crawlee's snapshot helpers. */
    @SuppressWarnings("unchecked")
    public static <T> T deepCopy(T value) {
        if (value == null) {
            return null;
        }
        return (T) MAPPER.convertValue(value, value.getClass());
    }

    /** Converts any object graph to plain JSON-shaped Maps/Lists/scalars. */
    public static Object toPlain(Object value) {
        return MAPPER.convertValue(value, Object.class);
    }

    public static boolean isJsonSerializable(Object value) {
        try {
            MAPPER.writeValueAsBytes(value);
            return true;
        } catch (JacksonException | IllegalArgumentException e) {
            return false;
        }
    }

    static final class InstantSerializer extends ValueSerializer<Instant> {
        @Override
        public void serialize(Instant value, JsonGenerator gen, SerializationContext ctxt) throws JacksonException {
            gen.writeString(ISO_MILLIS.format(value));
        }
    }

    static final class InstantDeserializer extends ValueDeserializer<Instant> {
        @Override
        public Instant deserialize(JsonParser p, DeserializationContext ctxt) throws JacksonException {
            if (p.currentToken().isNumeric()) {
                return Instant.ofEpochMilli(p.getLongValue());
            }
            String text = p.getString();
            return text == null || text.isBlank() ? null : Instant.parse(text);
        }
    }
}
