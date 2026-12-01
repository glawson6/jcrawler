package net.taptech.jcrawler.utils.html

import java.nio.charset.StandardCharsets
import org.jsoup.Jsoup
import spock.lang.Specification

/** Ported from test/utils/cheerio.test.ts. */
class HtmlTextSpec extends Specification {

    private static void check(String html, String expected, boolean hasBody = false) {
        assert HtmlText.htmlToText(html) == expected
        if (!hasBody) {
            String html2 = """
            <html>
                <head>
                    <title>Title should be ignored</title>
                    <style>
                        .styles_should_be_ignored_too {}
                    </style>
                    <script type="application/javascript">
                        scriptsShouldBeIgnoredToo();
                    </script>
                </head>
                <body>
                    ${html}
                </body>
            </html>"""
            assert HtmlText.htmlToText(html2) == expected
        }
    }

    def "handles invalid args"() {
        expect:
        HtmlText.htmlToText((String) null) == ""
        HtmlText.htmlToText("") == ""
    }

    def "handles basic HTML elements correctly"() {
        expect:
        check('Plain text node', 'Plain text node')
        check('   Plain    text     node    ', 'Plain text node')
        check('   \nPlain    text     node  \n  ', 'Plain text node')

        check('<h1>Header 1</h1> <h2>Header 2</h2>', 'Header 1\nHeader 2')
        check('<h1>Header 1</h1> <h2>Header 2</h2><br>', 'Header 1\nHeader 2')
        check('<h1>Header 1</h1> <h2>Header 2</h2><br><br>', 'Header 1\nHeader 2')
        check('<h1>Header 1</h1> <h2>Header 2</h2><br><br><br>', 'Header 1\nHeader 2')

        check('<h1>Header 1</h1><br><h2>Header 2</h2><br><br><br>', 'Header 1\n\nHeader 2')
        check('<h1>Header 1</h1> <br> <h2>Header 2</h2><br><br><br>', 'Header 1\n\nHeader 2')
        check('<h1>Header 1</h1>  \n <br>\n<h2>Header 2</h2><br><br><br>', 'Header 1\n\nHeader 2')
        check('<h1>Header 1</h1>  \n <br>\n<br><h2>Header 2</h2><br><br><br>', 'Header 1\n\n\nHeader 2')
        check('<h1>Header 1</h1>  \n <br>\n<br><br><h2>Header 2</h2><br><br><br>', 'Header 1\n\n\n\nHeader 2')

        check('<div><div>Div</div><p>Paragraph</p></div>', 'Div\nParagraph')
        check('<div>Div1</div><!-- Some comments --><div>Div2</div>', 'Div1\nDiv2')

        check('<div>Div1</div><style>Skip styles</style>', 'Div1')
        check('<script>Skip_scripts();</script><div>Div1</div>', 'Div1')
        check('<SCRIPT>Skip_scripts();</SCRIPT><div>Div1</div>', 'Div1')
        check('<svg>Skip svg</svg><div>Div1</div>', 'Div1')
        check('<canvas>Skip canvas</canvas><div>Div1</div>', 'Div1')
        check('<template><div>Skip {{ template }}</div></template><div>Div1</div>', 'Div1')
        check('<ul><template x-for="item in items"><li x-text="item.name">Placeholder</li></template><li>Item 1</li></ul>', 'Item 1')
        check('<div>Div1</div><iframe src="/map">Your browser does not support iframes.</iframe><div>Div2</div>', 'Div1\nDiv2')
        check('<div>Div1</div><noembed>Install the plugin</noembed>', 'Div1')
        check('<noframes><p>This page uses frames.</p></noframes><div>Div1</div>', 'Div1')

        check('<b>A  B  C  D  E\n\nF  G</b>', 'A B C D E F G')
        check('<pre>A  B  C  D  E\n\nF  G</pre>', 'A  B  C  D  E\n\nF  G')
        check('<pre><code>A  B\n  C</code></pre>', 'A  B\n  C')
        check('<pre>A  <b>B\n  <i>C  D</i></b></pre>', 'A  B\n  C  D')
        check('<pre><code><span>a</span><br><span>    b</span></code></pre>', 'a\n    b')

        check('<h1>Heading 1</h1><div><div><div><div>Deep  Div</div></div></div></div><h2>Heading       2</h2>',
                'Heading 1\nDeep Div\nHeading 2')

        check('<a>this_word</a>_should_<b></b>be_<span>one</span>', 'this_word_should_be_one')
        check('<span attributes="should" be="ignored">some <span>text</span></span>', 'some text')

        check('''<table>
                <tr>
                    <td>Cell    A1</td><td>Cell A2</td>
                    <td>    Cell A3    </td>
                </tr>
                <tr>
                    <td>Cell    B1</td><td>Cell B2</td>
                </tr>
            </table>''', 'Cell A1\tCell A2\tCell A3 \t\nCell B1\tCell B2')
    }

    def "separates HTML5 block elements and table header cells"() {
        expect:
        check('<section>Call 555-1234</section><section>9876 Main St</section>', 'Call 555-1234\n9876 Main St')
        check('<header>Head</header><nav>Menu</nav><main><article>One</article><article>Two</article></main><aside>Side</aside><footer>Foot</footer>',
                'Head\nMenu\nOne\nTwo\nSide\nFoot')
        check('A<hr>B', 'A\nB')
        check('<dl><dt>Term</dt><dd>Definition</dd></dl>', 'Term\nDefinition')
        check('<figure><img src="x.png"><figcaption>Caption</figcaption></figure>After', 'Caption\nAfter')
        check('<details><summary>Summary</summary>Details</details>', 'Summary\nDetails')
        check('<table><tr><th>Name</th><th>Phone</th></tr><tr><td>Alice</td><td>555-1234</td></tr></table>',
                'Name\tPhone\t\nAlice\t555-1234')
    }

    def "handles HTML entities correctly"() {
        expect:
        check('<span>&aacute; &eacute;</span>', 'á é')
    }

    def "handles larger HTML documents"() {
        given:
        String html = HtmlTextSpec.getResourceAsStream("/data/html-to-text.html").getText(StandardCharsets.UTF_8.name())
        String text = HtmlTextSpec.getResourceAsStream("/data/html-to-text.txt").getText(StandardCharsets.UTF_8.name())

        expect:
        check(html, text, true)
    }

    def "handles documents with many nodes in linear time"() {
        given:
        int count = 160_000
        String html = "<html><body><div>" + ("<i> a</i>" * count) + "</div></body></html>"

        when:
        long start = System.nanoTime()
        String text = HtmlText.htmlToText(html)

        then:
        (System.nanoTime() - start) / 1_000_000 < 10_000
        text == (["a"] * count).join(" ")
    }

    def "works with a parsed Document"() {
        expect:
        HtmlText.htmlToText(Jsoup.parse('<html><body>Some text</body></html>')) == 'Some text'
        HtmlText.htmlToText(Jsoup.parse('<h1>Text outside of body</h1>')) == 'Text outside of body'
    }
}
