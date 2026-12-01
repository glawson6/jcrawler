package net.taptech.jcrawler.utils.social;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.TextNode;

import net.taptech.jcrawler.utils.html.HtmlText;

/**
 * Extraction of emails, phone numbers and social profile URLs from text and HTML.
 *
 * <p>Ported from {@code packages/utils/src/internals/social.ts}. Each {@code *_REGEX} matches a whole string
 * (JavaScript's {@code /^...$/i}) while the {@code *_REGEX_GLOBAL} variant is used with {@code find()} to
 * extract all occurrences (JavaScript's {@code /.../ig}).
 */
public final class Social {

    // Regex inspired by https://zapier.com/blog/extract-links-email-phone-regex/
    // The dot-atom local part and domain labels use RFC 5321 length bounds ({1,64}, {0,62})
    // instead of unbounded quantifiers to avoid quadratic backtracking (ReDoS) on long inputs.
    private static final String EMAIL_REGEX_STRING =
            "(?:[a-z0-9!#$%&'*+/=?^_`{|}~-]{1,64}(?:\\.[a-z0-9!#$%&'*+/=?^_`{|}~-]{1,64}){0,32}"
                    + "|\"(?:[\\x01-\\x08\\x0b\\x0c\\x0e-\\x1f\\x21\\x23-\\x5b\\x5d-\\x7f]|\\\\[\\x01-\\x09\\x0b\\x0c\\x0e-\\x7f])*\")"
                    + "@(?:(?:[a-z0-9](?:[a-z0-9-]{0,62}[a-z0-9])?\\.)+[a-z0-9](?:[a-z0-9-]{0,62}[a-z0-9])?"
                    + "|\\[(?:(?:25[0-5]|2[0-4][0-9]|[01]?[0-9][0-9]?)\\.){3}(?:25[0-5]|2[0-4][0-9]|[01]?[0-9][0-9]?"
                    + "|[a-z0-9-]*[a-z0-9]:(?:[\\x01-\\x08\\x0b\\x0c\\x0e-\\x1f\\x21-\\x5a\\x53-\\x7f]|\\\\[\\x01-\\x09\\x0b\\x0c\\x0e-\\x7f])+)\\])";

    /** Matches exactly one email address. */
    public static final Pattern EMAIL_REGEX = Pattern.compile("^" + EMAIL_REGEX_STRING + "$", Pattern.CASE_INSENSITIVE);
    /** Finds email addresses in a text. */
    public static final Pattern EMAIL_REGEX_GLOBAL = Pattern.compile(EMAIL_REGEX_STRING, Pattern.CASE_INSENSITIVE);

    private static final Pattern EMAIL_URL_PREFIX_REGEX = Pattern.compile("^mailto:", Pattern.CASE_INSENSITIVE);

    // Supports URLs starting with `tel://`, `tel:/` and `tel:`, and similarly `phone`, `telephone` and `callto`
    private static final Pattern PHONE_URL_PREFIX_REGEX =
            Pattern.compile("^(tel|phone|telephone|callto):(/)?(/)?", Pattern.CASE_INSENSITIVE);

    // NOTE: The patterns are tested in the order as written below, so the longer ones should be before the shorter ones!
    private static final List<String> PHONE_REGEXS_STRINGS = List.of(
            // 775123456
            "[0-9]{6,15}",
            // 1(413)555-2378 or 1(413)555.2378 or 1 (413) 555-2378 or 1 (413) 555 2378 or (303) 494-2320
            "([0-9]{1,4}( )?)?\\([0-9]{2,4}\\)( )?[0-9]{2,4}(( )?(-|.))?( )?[0-9]{2,6}",
            // (51) 5667-9987 or (19)94138-9398
            "\\([0-9]{2}\\)( )?[0-9]{4,5}-[0-9]{4}",
            // 1(262) 955-95-79 or 1(262)955.95.79
            "([0-9]{1,4}( )?)?\\([0-9]{2,4}\\)( )?[0-9]{2,4}(( )?(-|.))?( )?[0-9]{2,6}",
            // 413-577-1234-564
            "[0-9]{2,4}-[0-9]{2,4}-[0-9]{2,4}-[0-9]{2,6}",
            // 413-577-1234
            "[0-9]{2,4}-[0-9]{2,4}-[0-9]{2,6}",
            // 413-577
            "[0-9]{2,4}-[0-9]{2,6}",
            // 413.577.1234.564
            "[0-9]{2,4}\\.[0-9]{2,4}\\.[0-9]{2,4}\\.[0-9]{2,6}",
            // 413.577.1234
            "[0-9]{2,4}\\.[0-9]{2,4}\\.[0-9]{2,6}",
            // 413.577
            "[0-9]{2,4}\\.[0-9]{2,6}",
            // 413 577 1234 564
            "[0-9]{2,4} [0-9]{2,4} [0-9]{2,4} [0-9]{2,6}",
            // 413 577 1234
            "[0-9]{2,4} [0-9]{2,4} [0-9]{2,6}",
            // 123 4567
            "[0-9]{2,4} [0-9]{3,8}");

    // The minimum number of digits a phone number can contain (the patterns report a lot of false positives).
    private static final int PHONE_MIN_DIGITS = 7;

    // Patterns that might be matched by PHONE_REGEXS_STRINGS but are most likely not phone numbers.
    private static final List<String> SKIP_PHONE_REGEXS = List.of(
            // 2018-11-10
            "^[0-9]{4}-[0-9]{2}-[0-9]{2}$");

    private static final String PHONE_ALTERNATION = PHONE_REGEXS_STRINGS.stream()
            .map(regex -> "(00|\\+)?" + regex)
            .collect(Collectors.joining("|"));
    private static final Pattern PHONE_REGEX_GLOBAL = Pattern.compile("(" + PHONE_ALTERNATION + ")", Pattern.CASE_INSENSITIVE);
    private static final Pattern PHONE_REGEX = Pattern.compile("^(" + PHONE_ALTERNATION + ")$", Pattern.CASE_INSENSITIVE);
    private static final Pattern SKIP_PHONE_REGEX =
            Pattern.compile("^(" + String.join("|", SKIP_PHONE_REGEXS) + ")$", Pattern.CASE_INSENSITIVE);
    private static final Pattern DIGIT = Pattern.compile("[0-9]");
    private static final Pattern PHONE_SEPARATORS = Pattern.compile("[-.() ]");

    private static final String LINKEDIN_REGEX_STRING =
            "(?<!\\w)(?:(?:http(?:s)?://)?(?:(?:(?:[a-z]+\\.)?linkedin\\.com/(?:in|company)/)([a-z0-9\\-_%=]{2,60})(?![a-z0-9\\-_%=])))(?:/)?";

    private static final String INSTAGRAM_REGEX_STRING =
            "(?<!\\w)(?:http(?:s)?://)?(?:(?:www\\.)?(?:instagram\\.com|instagr\\.am)/)(?!explore|_n|_u)([a-z0-9_.]{2,30})(?![a-z0-9_.])(?:/)?";

    private static final String TWITTER_RESERVED_PATHS =
            "oauth|account|tos|privacy|signup|home|hashtag|search|login|widgets|i|settings|start|share|intent|oct|messages|explore|notifications|jobs|compose/post";

    private static final String X_SUBDOMAINS = "business|help|about|blog|careers|developer|ads";

    private static final String TWITTER_REGEX_STRING =
            "(?<!\\w)(?:http(?:s)?://)?(?:www.)?(?<!(?:" + X_SUBDOMAINS + ")\\.)(?:x|twitter)(?:.com)/(?!(?:"
                    + TWITTER_RESERVED_PATHS + ")(?:['\"?./]|$))(?:@)?([a-z0-9_]{1,15})(?![a-z0-9_])(?:/)?";

    private static final String FACEBOOK_RESERVED_PATHS =
            "rsrc\\.php|apps|groups|events|l\\.php|friends|images|photo.php|chat|ajax|dyi|common|policies|login|recover|reg|help|security|messages|marketplace|pages/(?:create|merge|search)|live|bookmarks|games|fundraisers|saved|gaming|salesgroups|jobs|people|ads|ad_campaign|weather|offers|recommendations|crisisresponse|onthisday|developers|settings|connect|business|plugins|intern|sharer";

    private static final String FACEBOOK_REGEX_STRING =
            "(?<!\\w)(?:http(?:s)?://)?(?:www.)?(?:facebook.com|fb.com)/(?!(?:" + FACEBOOK_RESERVED_PATHS
                    + ")(?:['\"?./]|$))(profile\\.php\\?id=[0-9]{3,20}|pages/[a-z0-9-_][a-z0-9-_\\./]{0,150}|(?!pages|profile\\.php)[a-z0-9-\\.]{5,51}(?![a-z0-9\\.]))(?:/)?";

    private static final String YOUTUBE_REGEX_STRING =
            "(?<!\\w)(?:https?://)?(?:youtu\\.be/|(?:www\\.|m\\.)?youtube\\.com(?:(?:(?:/(?:watch|v|embed|user|c(?:hannel)?)(?:\\.php)?)?(?:\\?[^ ]*v=|/))|(?:(?:/c)?/@)))([a-zA-Z0-9\\-_]{2,100})";

    private static final String TIKTOK_REGEX_STRING =
            "(?<!\\w)(?:http(?:s)?://)?(?:(?:www|m)\\.)?(?:tiktok\\.com)/(((?:(?:v|embed|trending)(?:\\?shareId=|/))[0-9]{2,50}(?![0-9]))|(?:@)[a-z0-9\\-_\\.]+((?:/video/)[0-9]{2,50}(?![0-9]))?)(?:/)?";

    private static final String PINTEREST_REGEX_STRING =
            "(?<!\\w)(?:http(?:s)?://)?(?:(?:(?:(?:www\\.)?pinterest(?:\\.com|(?:\\.[a-z]{2}){1,2}))|(?:[a-z]{2})\\.pinterest\\.com)(?:/))((pin/[0-9]{2,50})|((?!pin)[a-z0-9\\-_\\.]+(/[a-z0-9\\-_\\.]+)?))(?:/)?";

    private static final String DISCORD_REGEX_STRING =
            "(?<!\\w)(?:https?://)?(?:www\\.)?((?:(?:(?:canary|ptb).)?(?:discord|discordapp)\\.com/channels(?:/)[0-9]{2,50}(/[0-9]{2,50})*)|(?:(?:(?:canary|ptb).)?(?:discord\\.(?:com|me|li|gg|io)|discordapp\\.com)(?:/invite)?)/(?!channels)[a-z0-9\\-_]{2,50})(?:/)?";

    public static final Pattern LINKEDIN_REGEX = exact(LINKEDIN_REGEX_STRING);
    public static final Pattern LINKEDIN_REGEX_GLOBAL = global(LINKEDIN_REGEX_STRING);
    public static final Pattern INSTAGRAM_REGEX = exact(INSTAGRAM_REGEX_STRING);
    public static final Pattern INSTAGRAM_REGEX_GLOBAL = global(INSTAGRAM_REGEX_STRING);
    public static final Pattern TWITTER_REGEX = exact(TWITTER_REGEX_STRING);
    public static final Pattern TWITTER_REGEX_GLOBAL = global(TWITTER_REGEX_STRING);
    public static final Pattern FACEBOOK_REGEX = exact(FACEBOOK_REGEX_STRING);
    public static final Pattern FACEBOOK_REGEX_GLOBAL = global(FACEBOOK_REGEX_STRING);
    public static final Pattern YOUTUBE_REGEX = exact(YOUTUBE_REGEX_STRING);
    public static final Pattern YOUTUBE_REGEX_GLOBAL = global(YOUTUBE_REGEX_STRING);
    public static final Pattern TIKTOK_REGEX = exact(TIKTOK_REGEX_STRING);
    public static final Pattern TIKTOK_REGEX_GLOBAL = global(TIKTOK_REGEX_STRING);
    public static final Pattern PINTEREST_REGEX = exact(PINTEREST_REGEX_STRING);
    public static final Pattern PINTEREST_REGEX_GLOBAL = global(PINTEREST_REGEX_STRING);
    public static final Pattern DISCORD_REGEX = exact(DISCORD_REGEX_STRING);
    public static final Pattern DISCORD_REGEX_GLOBAL = global(DISCORD_REGEX_STRING);

    private Social() {
    }

    private static Pattern exact(String regex) {
        return Pattern.compile("^" + regex + "$", Pattern.CASE_INSENSITIVE);
    }

    private static Pattern global(String regex) {
        return Pattern.compile(regex, Pattern.CASE_INSENSITIVE);
    }

    /** All matches of a global pattern, in order, duplicates kept (JavaScript {@code String#match} with {@code g}). */
    public static List<String> findAll(Pattern globalPattern, String text) {
        List<String> matches = new ArrayList<>();
        if (text == null) {
            return matches;
        }
        Matcher matcher = globalPattern.matcher(text);
        while (matcher.find()) {
            matches.add(matcher.group());
        }
        return matches;
    }

    /** Extracts email addresses from a plain text, preserving order and duplicates. */
    public static List<String> emailsFromText(String text) {
        return findAll(EMAIL_REGEX_GLOBAL, text);
    }

    /**
     * Extracts email addresses from {@code mailto:} URLs. A {@code mailto:} URL can list several comma-separated,
     * percent-encoded addresses and end with a query such as {@code ?subject=Hello} (RFC 6068).
     */
    public static List<String> emailsFromUrls(Collection<String> urls) {
        if (urls == null) {
            throw new IllegalArgumentException("The \"urls\" parameter must be an array");
        }
        List<String> emails = new ArrayList<>();
        for (String url : urls) {
            if (url == null || url.isEmpty() || !EMAIL_URL_PREFIX_REGEX.matcher(url).find()) {
                continue;
            }
            String addresses = EMAIL_URL_PREFIX_REGEX.matcher(url).replaceFirst("").split("\\?", -1)[0];
            for (String address : addresses.split(",", -1)) {
                String email = percentDecode(address.trim()).trim();
                if (EMAIL_REGEX.matcher(email).matches()) {
                    emails.add(email);
                }
            }
        }
        return emails;
    }

    /** Attempts to extract phone numbers from a text; results may be inaccurate. */
    public static List<String> phonesFromText(String text) {
        List<String> phones = new ArrayList<>();
        for (String phone : findAll(PHONE_REGEX_GLOBAL, text)) {
            if (phone.isEmpty()) {
                continue;
            }
            // Skip too short phones, they are most likely incorrect
            if (countDigits(phone) < PHONE_MIN_DIGITS) {
                continue;
            }
            // Skip phone numbers matching specific patterns
            if (SKIP_PHONE_REGEX.matcher(phone).matches()) {
                continue;
            }
            phones.add(phone);
        }
        return phones;
    }

    /** Finds {@code tel:} style links in URLs and extracts the phone numbers from them. */
    public static List<String> phonesFromUrls(Collection<String> urls) {
        if (urls == null) {
            throw new IllegalArgumentException("The \"urls\" parameter must be an array");
        }
        List<String> phones = new ArrayList<>();
        for (String url : urls) {
            if (url == null || url.isEmpty() || !PHONE_URL_PREFIX_REGEX.matcher(url).find()) {
                continue;
            }
            // Per RFC 3966, parameters such as `;ext=89` can follow the number, and `-`, `.`, `(` and `)`
            // are only visual separators.
            String number = PHONE_URL_PREFIX_REGEX.matcher(url).replaceFirst("").split(";", -1)[0];
            String phone = percentDecode(number.trim()).trim();
            if (PHONE_REGEX.matcher(phone).matches()
                    || PHONE_REGEX.matcher(PHONE_SEPARATORS.matcher(phone).replaceAll("")).matches()) {
                phones.add(phone);
            }
        }
        return phones;
    }

    /**
     * Extracts emails, phone numbers and social profile URLs from an HTML document. The resulting lists are
     * de-duplicated and sorted.
     *
     * @param html HTML text
     * @param data optional map that receives the {@code text} (plain text of the page) and {@code document}
     *     (the parsed jsoup Document) so the caller does not need to parse the HTML again; may be null
     */
    public static SocialHandles parseHandlesFromHtml(String html, Map<String, Object> data) {
        if (html == null) {
            return SocialHandles.empty();
        }
        Document document = Jsoup.parse(html);
        if (data != null) {
            data.put("document", document);
        }
        String text = HtmlText.htmlToText(document);
        if (data != null) {
            data.put("text", text);
        }

        // NOTE: we need to parse each text separately, otherwise we might concatenate unrelated texts
        // e.g. `<div>6HT<a>eva@example.com</a></div>` would become 6HTeva@example.com
        List<String> texts = new ArrayList<>();
        for (Element element : document.getAllElements()) {
            for (TextNode textNode : element.textNodes()) {
                texts.add(textNode.getWholeText().trim());
            }
        }

        List<String> linkUrls = new ArrayList<>();
        for (Element link : document.select("a[href]")) {
            linkUrls.add(link.attr("href"));
        }

        List<String> emails = new ArrayList<>(emailsFromUrls(linkUrls));
        for (String t : texts) {
            emails.addAll(emailsFromText(t));
        }

        return new SocialHandles(
                sortedUnique(emails),
                sortedUnique(phonesFromUrls(linkUrls)),
                sortedUnique(phonesFromText(text)),
                sortedUnique(findAll(LINKEDIN_REGEX_GLOBAL, html)),
                sortedUnique(findAll(TWITTER_REGEX_GLOBAL, html)),
                sortedUnique(findAll(INSTAGRAM_REGEX_GLOBAL, html)),
                sortedUnique(findAll(FACEBOOK_REGEX_GLOBAL, html)),
                sortedUnique(findAll(YOUTUBE_REGEX_GLOBAL, html)),
                sortedUnique(findAll(TIKTOK_REGEX_GLOBAL, html)),
                sortedUnique(findAll(PINTEREST_REGEX_GLOBAL, html)),
                sortedUnique(findAll(DISCORD_REGEX_GLOBAL, html)));
    }

    public static SocialHandles parseHandlesFromHtml(String html) {
        return parseHandlesFromHtml(html, new LinkedHashMap<>());
    }

    private static List<String> sortedUnique(Collection<String> values) {
        return new ArrayList<>(new TreeSet<>(values));
    }

    private static int countDigits(String s) {
        int count = 0;
        Matcher m = DIGIT.matcher(s);
        while (m.find()) {
            count++;
        }
        return count;
    }

    /** JavaScript {@code decodeURIComponent}: keeps the raw value when the percent-encoding is invalid. */
    static String percentDecode(String value) {
        if (value.indexOf('%') < 0) {
            return value;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(value.length());
        int i = 0;
        while (i < value.length()) {
            char c = value.charAt(i);
            if (c == '%') {
                if (i + 2 >= value.length()) {
                    return value;
                }
                int hi = Character.digit(value.charAt(i + 1), 16);
                int lo = Character.digit(value.charAt(i + 2), 16);
                if (hi < 0 || lo < 0) {
                    return value;
                }
                out.write((hi << 4) | lo);
                i += 3;
            } else {
                byte[] bytes = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
                out.write(bytes, 0, bytes.length);
                i++;
            }
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
