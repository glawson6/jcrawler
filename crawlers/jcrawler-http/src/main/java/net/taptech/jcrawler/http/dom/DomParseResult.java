package net.taptech.jcrawler.http.dom;

/** What a {@link DomParser} produces; at minimum the body text the document was parsed from. */
public interface DomParseResult {
    String body();
}
