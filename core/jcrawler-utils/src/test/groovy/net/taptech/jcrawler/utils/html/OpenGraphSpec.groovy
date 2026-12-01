package net.taptech.jcrawler.utils.html

import org.jsoup.Jsoup
import spock.lang.Specification

/** Ported from test/utils/open-graph-parser.test.ts. */
class OpenGraphSpec extends Specification {

    def "scrapes properties"() {
        expect:
        OpenGraph.parse(Jsoup.parse('<meta property="og:title" content="Under Pressure"/><meta property="og:type" content="music.song"/>')) ==
                [title: 'Under Pressure', type: 'music.song']
    }

    def "returns a property as a list when it repeats"() {
        when:
        def parsed = OpenGraph.parse('<meta property="video:actor" content="foo"/><meta property="video:actor" content="bar"/><meta property="video:actor" content="baz"/>')
        def parsed2 = OpenGraph.parse('<meta property="og:locale" content="test"/><meta property="og:locale:alternate" content="foo"/><meta property="og:locale:alternate" content="bar"/>')

        then:
        parsed.videoInfo.actor.actorValue.containsAll(['foo', 'bar', 'baz'])
        parsed2.locale.localeValue == 'test'
        parsed2.locale.alternate.containsAll(['foo', 'bar'])
    }

    def "parses properties regardless of nesting depth"() {
        expect:
        OpenGraph.parse('<meta property="music:song:disc" content="hello"/><meta property="music:song:track" content="world"/>') ==
                [musicInfo: [song: [disc: 'hello', track: 'world']]]
    }

    def "accepts additional properties"() {
        expect:
        OpenGraph.parse('<meta property="og:custom:test" content="hello"/>',
                [OpenGraphProperty.of('og:custom', 'custom', OpenGraphProperty.of('og:custom:test', 'test'))]) ==
                [custom: [test: 'hello']]
    }

    def "accepts raw HTML"() {
        expect:
        OpenGraph.parse('<meta property="og:title" content="My Website"/><meta property="og:type" content="website"/>') ==
                [title: 'My Website', type: 'website']
    }

    def "parses article properties into articleInfo"() {
        expect:
        OpenGraph.parse('''<meta property="og:type" content="article"/>
            <meta property="article:published_time" content="2024-01-01T00:00:00Z"/>
            <meta property="article:modified_time" content="2024-01-02T00:00:00Z"/>
            <meta property="article:expiration_time" content="2024-01-03T00:00:00Z"/>
            <meta property="article:author" content="Jane Doe"/>
            <meta property="article:section" content="Tech"/>
            <meta property="article:tag" content="ai"/>''') == [type: 'article', articleInfo: [
                publishedTime: '2024-01-01T00:00:00Z', modifiedTime: '2024-01-02T00:00:00Z',
                expirationTime: '2024-01-03T00:00:00Z', author: 'Jane Doe', section: 'Tech', tag: 'ai']]
    }
}
