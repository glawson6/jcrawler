package net.taptech.jcrawler.utils.social;

import java.util.List;

/**
 * Social handles parsed from an HTML page.
 *
 * <p>Ported from {@code packages/utils/src/internals/social.ts} ({@code SocialHandles}). All lists are sorted and
 * de-duplicated.
 */
public record SocialHandles(
        List<String> emails,
        List<String> phones,
        List<String> phonesUncertain,
        List<String> linkedIns,
        List<String> twitters,
        List<String> instagrams,
        List<String> facebooks,
        List<String> youtubes,
        List<String> tiktoks,
        List<String> pinterests,
        List<String> discords) {

    public SocialHandles {
        emails = copy(emails);
        phones = copy(phones);
        phonesUncertain = copy(phonesUncertain);
        linkedIns = copy(linkedIns);
        twitters = copy(twitters);
        instagrams = copy(instagrams);
        facebooks = copy(facebooks);
        youtubes = copy(youtubes);
        tiktoks = copy(tiktoks);
        pinterests = copy(pinterests);
        discords = copy(discords);
    }

    public static SocialHandles empty() {
        return new SocialHandles(List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of());
    }

    private static List<String> copy(List<String> list) {
        return list == null ? List.of() : List.copyOf(list);
    }
}
