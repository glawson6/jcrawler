package net.taptech.jcrawler.utils.social

import java.nio.charset.StandardCharsets
import spock.lang.Specification

/** Ported from test/utils/social.test.ts. */
class SocialSpec extends Specification {

    def "emailsFromText works with no emails"() {
        expect:
        Social.emailsFromText(null) == []
        Social.emailsFromText('') == []
        Social.emailsFromText('         ') == []
        Social.emailsFromText('  \n\n\r\t\n   ') == []
    }

    def "emailsFromText extracts emails correctly"() {
        expect:
        Social.emailsFromText(' info@example.com ') == ['info@example.com']
        Social.emailsFromText('''
                info@example.com
                info+something@example.NET
                john.bob.dole@some-domain.co.uk
            ''') == ['info@example.com', 'info+something@example.NET', 'john.bob.dole@some-domain.co.uk']
        Social.emailsFromText('''
                this'is'also'valid'email@EXAMPLE.travel
                easy-address@some-domain.co.uk \n\n
                 easy-address@some-domain.co.uk
                  not @ an.email.com
                  @also.not.an.email
                  ''') == ["this'is'also'valid'email@EXAMPLE.travel", 'easy-address@some-domain.co.uk', 'easy-address@some-domain.co.uk']
        Social.emailsFromText(' some.super.long.email.address@some.super.long.domain.name.co.br ') ==
                ['some.super.long.email.address@some.super.long.domain.name.co.br']
    }

    def "emailsFromText does not hang on adversarial input"() {
        when:
        long started = System.currentTimeMillis()
        List<String> a = Social.emailsFromText('x' + ('.a' * 50000) + '@')
        List<String> b = Social.emailsFromText('a@' + ('a-' * 50000) + '!')

        then:
        a == []
        b == []
        System.currentTimeMillis() - started < 5000
    }

    def "emailsFromUrls throws on null and extracts mailto links"() {
        when:
        Social.emailsFromUrls(null)

        then:
        IllegalArgumentException e = thrown()
        e.message.contains('must be an array')

        expect:
        Social.emailsFromUrls([]) == []
        Social.emailsFromUrls(['fwef', null, '']) == []
        Social.emailsFromUrls(['mailto:info@example.com']) == ['info@example.com']
        Social.emailsFromUrls(['http://www.example.com', 'mailto:info@example.com', 'mailto:info@example.com',
                               'email.without.mailto.prefix@example.com', '', '\n\n\n']) == ['info@example.com', 'info@example.com']
    }

    def "emailsFromUrls handles queries, several recipients and percent-encoding"() {
        expect:
        Social.emailsFromUrls(['mailto:a@example.com?subject=Hello', 'mailto:b@example.com,c@example.com',
                               'mailto:d%40example.com', 'MAILTO:e@example.com', 'mailto:not%ZZvalid']) ==
                ['a@example.com', 'b@example.com', 'c@example.com', 'd@example.com', 'e@example.com']
    }

    def "phonesFromText works with no phones"() {
        expect:
        Social.phonesFromText(null) == []
        Social.phonesFromText('') == []
        Social.phonesFromText('         ') == []
        Social.phonesFromText('  \n\n\r\t\n   ') == []
    }

    def "phonesFromText extracts phones correctly"() {
        expect:
        Social.phonesFromText('''
                +420775123456 +420775123456

                +420 775 123 456

                775123456 775123456   \n\n
                00420775123456
                1234567 1234567890
                +44 7911 123456
            ''') == ['+420775123456', '+420775123456', '+420 775 123 456', '775123456', '775123456',
                     '00420775123456', '1234567', '1234567890', '+44 7911 123456']

        Social.phonesFromText('''
                413-577-1234
                00413-577-1234
                981-413-777-8888
                413.233.2343  +413.233.2343  or 413 233 2343
                562-3113
                123456789  401 311 7898  123456789
            ''') == ['413-577-1234', '00413-577-1234', '981-413-777-8888', '413.233.2343', '+413.233.2343',
                     '413 233 2343', '562-3113', '123456789', '401 311 7898', '123456789']

        Social.phonesFromText('''
                1 (413) 555-2378
                +1 (413) 555-2378
                1(413)555-2378
                001 (413) 555-2378  1 (413) 555 2378
                1(413)555-2378 or 1(413)555.2378 or 1 (413) 555-2378 or 1 (413) 555 2378 or (303) 494-2320
            ''') == ['1 (413) 555-2378', '+1 (413) 555-2378', '1(413)555-2378', '001 (413) 555-2378', '1 (413) 555 2378',
                     '1(413)555-2378', '1(413)555.2378', '1 (413) 555-2378', '1 (413) 555 2378', '(303) 494-2320']

        Social.phonesFromText('''
                123-456-789
                123 456 789
                  123.456.789
                   123.456.789.123
                   +123.456.789.123
            ''') == ['123-456-789', '123 456 789', '123.456.789', '123.456.789.123', '+123.456.789.123']

        Social.phonesFromText('''
               (000)000-0000
                (000)000 0000
                (000)000.0000
                (000) 000-0000
                (000) 000 0000
                (000) 000.0000
            ''') == ['(000)000-0000', '(000)000 0000', '(000)000.0000', '(000) 000-0000', '(000) 000 0000', '(000) 000.0000']

        Social.phonesFromText('''
               000-0000
                000 0000
                000.0000

                0000000
                0000000000
                (000)0000000
            ''') == ['000-0000', '000 0000', '000.0000', '0000000', '0000000000', '(000)0000000']
    }

    def "phonesFromText skips invalid phones"() {
        expect:
        Social.phonesFromText('''
                2018-10-11  123
                456789  345
                1 2 3 4 5 6 7 8
            ''') == []
    }

    def "phonesFromUrls throws on null and extracts phone links"() {
        when:
        Social.phonesFromUrls(null)

        then:
        IllegalArgumentException e = thrown()
        e.message.contains('must be an array')

        expect:
        Social.phonesFromUrls([]) == []
        Social.phonesFromUrls(['fwef', null]) == []
        Social.phonesFromUrls(['tel:12345678', 'tel:/22345678', 'tel://32345678', 'PHONE:42345678', 'phone:/52345678',
                               'phone://62345678', 'telephone:72345678', 'telephone:/82345678', 'telephone://92345678',
                               'callto:97345678', 'CALLTO:/+98345678', 'callto://9992345678']) ==
                ['12345678', '22345678', '32345678', '42345678', '52345678', '62345678', '72345678', '82345678',
                 '92345678', '97345678', '+98345678', '9992345678']
        Social.phonesFromUrls(['https://www.example.com', 'ftp://www.example.com', '1234567', '+42055555567',
                               'tel://+42012345678', 'tel://+420.123.456', 'http://www.example.com']) ==
                ['+42012345678', '+420.123.456']
    }

    def "phonesFromUrls handles country codes, separators, parameters and percent-encoding"() {
        expect:
        Social.phonesFromUrls(['tel:+1-555-123-4567', 'tel:+1 555 123 4567', 'tel:+1.555.123.4567', 'tel:+1 (555) 123-4567',
                               'tel:%2B1%20555%20123%204567', 'tel:5551234567;ext=89', 'tel:+1-555']) ==
                ['+1-555-123-4567', '+1 555 123 4567', '+1.555.123.4567', '+1 (555) 123-4567', '+1 555 123 4567', '5551234567']
    }

    def "parseHandlesFromHtml handles invalid and empty input"() {
        expect:
        Social.parseHandlesFromHtml(null) == SocialHandles.empty()
        Social.parseHandlesFromHtml('') == SocialHandles.empty()
        Social.parseHandlesFromHtml('         ') == SocialHandles.empty()
    }

    def "parseHandlesFromHtml extracts youtube links from markdown-ish text"() {
        given:
        String html = 'use the data in this [YouTube Video](https://www.youtube.com/watch?v=BsidLZKdYWQ).\\n\\n## Sample result\\n' +
                'use the data in this [YouTube Video](https://www.youtube.com/watch?v=BsidLZKd123).\\\\n\\\\n## Sample result\\\\n'

        expect:
        Social.parseHandlesFromHtml(html).youtubes() ==
                ['https://www.youtube.com/watch?v=BsidLZKd123', 'https://www.youtube.com/watch?v=BsidLZKdYWQ']
    }

    def "parseHandlesFromHtml works on the Crawlee fixture"() {
        given:
        String html = SocialSpec.getResourceAsStream('/data/social-handles.html').getText(StandardCharsets.UTF_8.name())

        when:
        SocialHandles result = Social.parseHandlesFromHtml(html)

        then:
        result.discords() == ['discord.gg/discord-developers', 'https://discord.com/invite/jyEM2PRvMU/']
        result.emails() == ['alice@example.com', 'bob@example.com', 'carl@example.com', 'david@example.com', 'eva@example.com']
        result.phones() == ['+42077533333']
        result.phonesUncertain() == ['+4207751111111', '+420775222222', '123456789012345']
        result.linkedIns() == ['http://www.linkedin.com/in/nohttps/', 'https://cz.linkedin.com/in/somecountry',
                               'https://www.linkedin.com/in/alicenewman/', 'https://www.linkedin.com/in/bobnewman',
                               'https://www.linkedin.com/in/carl-newman-5555555a/', 'https://www.linkedin.com/in/carl-newman/',
                               'https://www.linkedin.com/in/first-last-123456a', 'https://www.linkedin.com/in/jancurn',
                               'www.linkedin.com/company/delegatus']
        result.instagrams() == ['https://www.instagram.com/newyorkarea/', 'https://www.instagram.com/old_prague/',
                                'https://www.instagram.com/york', 'https://www.instagram.com/york2/', 'instagram.com/old_prague']
        result.pinterests() == ['https://pinterest.com/pin/10084556789', 'https://uk.pinterest.com/user/board/',
                                'https://www.pinterest.com/jack', 'pinterest.com/my_username']
        result.tiktoks() == ['https://tiktok.com/@jack1234', 'https://www.tiktok.com/@username/video/1234567890123456789',
                             'https://www.tiktok.com/embed/1234567890123456789/',
                             'https://www.tiktok.com/trending?shareId=1234567890123456789/', 'm.tiktok.com/v/1234567890123456789']
        result.twitters() == ['https://www.twitter.com/apify', 'twitter.com/betasomething', 'twitter.com/cblabla/', 'x.com/apify', 'x.com/cblabla/']
        result.facebooks() == ['facebook.com/carl.username123/', 'fb.com/dada5678', 'fb.com/pages/page-name/142434434',
                               'http://www.facebook.com/alice.username123', 'https://www.facebook.com/bob.username123/',
                               'https://www.facebook.com/pages/category/category-name/page-name-and-ID/',
                               'https://www.facebook.com/profile.php?id=1155802082']
        result.youtubes() == ['https://youtu.be/kM7YfhfkiEE', 'https://youtube.com/@channel']
    }

    def "parseHandlesFromHtml fills the data map"() {
        given:
        Map<String, Object> data = [:]

        when:
        Social.parseHandlesFromHtml('<html><head><title>Bla</title></head><body>Body content</body></html>', data)

        then:
        ((org.jsoup.nodes.Document) data.document).body().text().trim() == 'Body content'
        ((String) data.text).trim() == 'Body content'
    }

    def "EMAIL_REGEX matches exactly one address"() {
        expect:
        Social.EMAIL_REGEX.matcher('bob@example.com').matches()
        Social.EMAIL_REGEX.matcher('ALICE@EXAMPLE.COM').matches()
        Social.EMAIL_REGEX.matcher('bob+something@example.co.uk').matches()
        Social.EMAIL_REGEX.matcher('really.long.email.address@really.long.domain.name.travel').matches()
        !Social.EMAIL_REGEX.matcher('a alice@example.com').matches()
        !Social.EMAIL_REGEX.matcher('bob@example.com alice@example.com').matches()
        !Social.EMAIL_REGEX.matcher('').matches()
        !Social.EMAIL_REGEX.matcher('dummy').matches()
        Social.EMAIL_REGEX_GLOBAL.matcher('bob@example.com').find()
    }

    def "LINKEDIN_REGEX works"() {
        expect:
        ['https://www.linkedin.com/in/bobnewman', 'https://www.linkedin.com/in/bobnewman/', 'http://www.linkedin.com/in/bobnewman',
         'http://ie.linkedin.com/in/bobnewman', 'https://linkedin.com/in/bobnewman', 'https://www.linkedin.com/in/carl-newman',
         'https://www.linkedin.com/in/first-last-123456a', 'https://www.linkedin.com/in/first_last_1%23456a',
         'HTTPS://WWW.LINKEDIN.COM/IN/CARL-NEWMAN', 'www.linkedin.com/in/bobnewman', 'linkedin.com/in/bobnewman',
         'en.linkedin.com/in/alan-turing', 'https://www.linkedin.com/company/delegatus'].every {
            Social.LINKEDIN_REGEX.matcher(it).matches()
        }
        ['', 'dummy', 'a https://www.linkedin.com/in/bobnewman', 'https://linkedin.com/in/bobnewman/sub-page',
         'xhttps://www.linkedin.com/in/carl-newman', '0https://www.linkedin.com/in/carl-newman', '_https://www.linkedin.com/in/carl-newman',
         'xlinkedin.com/in/bobnewman', '_linkedin.com/in/bobnewman', '0linkedin.com/in/bobnewman',
         'https://www.linkedin.com/in/bobnewman/?param=bla', '://linkedin.com/in/bobnewman',
         'https://www.linkedin.com/in/bob https://www.linkedin.com/in/alice'].every {
            !Social.LINKEDIN_REGEX.matcher(it).matches()
        }
    }

    def "INSTAGRAM_REGEX works"() {
        expect:
        ['https://www.instagram.com/old_prague', 'https://www.instagram.com/old_prague/', 'http://www.instagram.com/old_prague/',
         'https://instagram.com/old_prague/', 'HTTPS://INSTAGR.AM/OLD_PRAGUE/', 'http://instagr.am/old_prague/',
         'https://www.instagr.am/old_prague/', 'www.instagram.com/old_prague/', 'instagram.com/old_prague/',
         'www.instagr.am/old_prague/', 'instagr.am/old_prague/'].every { Social.INSTAGRAM_REGEX.matcher(it).matches() }
        ['', 'dummy', 'https://www.instagram.com/explore/', 'https://www.instagram.com/_n/',
         'https://www.instagram.com/cristiano/followers'].every { !Social.INSTAGRAM_REGEX.matcher(it).matches() }
    }

    def "TWITTER_REGEX works"() {
        expect:
        ['https://www.twitter.com/apify', 'twitter.com/apify', 'x.com/apify', 'https://x.com/@apify'].every {
            Social.TWITTER_REGEX.matcher(it).matches()
        }
        ['https://www.twitter.com/apify/following', 'https://twitter.com/login', 'https://business.x.com/apify', ''].every {
            !Social.TWITTER_REGEX.matcher(it).matches()
        }
    }

    def "FACEBOOK, YOUTUBE, TIKTOK, PINTEREST and DISCORD regexes work"() {
        expect:
        Social.FACEBOOK_REGEX.matcher('https://www.facebook.com/apifytech').matches()
        Social.FACEBOOK_REGEX.matcher('fb.com/apifytech').matches()
        Social.FACEBOOK_REGEX.matcher('https://www.facebook.com/profile.php?id=123456789').matches()
        !Social.FACEBOOK_REGEX.matcher('https://www.facebook.com/apifytech/photos').matches()
        !Social.FACEBOOK_REGEX.matcher('https://www.facebook.com/login').matches()
        Social.YOUTUBE_REGEX.matcher('https://www.youtube.com/watch?v=kM7YfhfkiEE').matches()
        Social.YOUTUBE_REGEX.matcher('https://youtu.be/kM7YfhfkiEE').matches()
        Social.YOUTUBE_REGEX.matcher('https://www.youtube.com/c/TrapNation').matches()
        Social.YOUTUBE_REGEX.matcher('https://www.youtube.com/channel/UCklie6BM0fhFvzWYqQVoCTA').matches()
        Social.YOUTUBE_REGEX.matcher('https://www.youtube.com/user/pewdiepie').matches()
        Social.TIKTOK_REGEX.matcher('https://www.tiktok.com/trending?shareId=123456789').matches()
        Social.TIKTOK_REGEX.matcher('https://m.tiktok.com/v/123456789').matches()
        Social.TIKTOK_REGEX.matcher('https://www.tiktok.com/@user-account.pro').matches()
        Social.TIKTOK_REGEX.matcher('https://www.tiktok.com/@user/video/123456789').matches()
        Social.PINTEREST_REGEX.matcher('https://pinterest.com/pin/123456789').matches()
        Social.PINTEREST_REGEX.matcher('https://www.pinterest.cz/pin/123456789').matches()
        Social.PINTEREST_REGEX.matcher('https://www.pinterest.co.uk/user').matches()
        Social.PINTEREST_REGEX.matcher('pinterest.com/user_name.gold').matches()
        Social.PINTEREST_REGEX.matcher('https://cz.pinterest.com/user/board').matches()
        Social.DISCORD_REGEX.matcher('https://discord.gg/discord-developers').matches()
        Social.DISCORD_REGEX.matcher('https://discord.com/invite/jyEM2PRvMU').matches()
        Social.DISCORD_REGEX.matcher('https://discordapp.com/channels/1234').matches()
        Social.DISCORD_REGEX.matcher('https://discord.com/channels/1234/1234').matches()
        Social.DISCORD_REGEX.matcher('discord.gg/discord-developers').matches()
    }
}
