package net.taptech.jcrawler.cli.commands

import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.core.WireMockConfiguration
import net.taptech.jcrawler.core.Json
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Timeout

import java.nio.file.Files
import java.nio.file.Path

import static com.github.tomakehurst.wiremock.client.WireMock.*

@Timeout(120)
class CrawlCommandSpec extends Specification {

    @Shared
    WireMockServer server = new WireMockServer(WireMockConfiguration.options().dynamicPort().gzipDisabled(true))
    @Shared
    String url

    @TempDir
    Path tmp

    def setupSpec() {
        server.start()
        url = "http://127.0.0.1:${server.port()}"
        (1..5).each { i ->
            String links = (1..5).collect { "<a href=\"/p/${it}\">p${it}</a>" }.join("") + '<a href="/other/x">other</a>'
            server.stubFor(get(urlEqualTo("/p/${i}")).willReturn(ok().withHeader("content-type", "text/html; charset=utf-8")
                    .withBody("<html><head><title>Page ${i}</title></head><body><h1>Heading ${i}</h1><p>Body ${i}</p>${links}</body></html>")))
        }
        server.stubFor(get(urlEqualTo("/other/x")).willReturn(ok().withHeader("content-type", "text/html").withBody("<html><title>Other</title></html>")))
    }

    def cleanupSpec() {
        server.stop()
    }

    def "crawl prints items as json to stdout and a summary to stderr"() {
        given:
        ByteArrayOutputStream out = new ByteArrayOutputStream()
        ByteArrayOutputStream err = new ByteArrayOutputStream()
        CrawlCommand command = new CrawlCommand(new PrintStream(out, true, "UTF-8"), new PrintStream(err, true, "UTF-8"))

        when:
        command.crawl("${url}/p/1".toString(), "same-hostname", 20, -1, "${url}/p/*".toString(), "", "h1", "title,text", "json", "",
                false, false, 2, "", false, false, true, 0, tmp.resolve("storage").toString(), "", "jdk")
        def items = Json.mapper().readValue(out.toString("UTF-8"), List)

        then:
        items.size() == 5
        items*.title.toSet() == (1..5).collect { "Page ${it}".toString() }.toSet()
        items.every { it.selected == [it.title.replace("Page", "Heading")] && it.text.contains("Body") }
        err.toString("UTF-8").contains("Crawled 5 pages, 0 failed, 5 items")
        Files.isDirectory(tmp.resolve("storage/datasets/default"))
    }

    def "crawl writes ndjson to a file and honours max-requests"() {
        given:
        ByteArrayOutputStream out = new ByteArrayOutputStream()
        CrawlCommand command = new CrawlCommand(new PrintStream(out, true, "UTF-8"), new PrintStream(new ByteArrayOutputStream()))
        Path file = tmp.resolve("out/items.ndjson")

        when:
        command.crawl("${url}/p/1".toString(), "same-hostname", 2, -1, "", "", "", "title", "ndjson", file.toString(),
                false, false, 1, "", false, false, true, 0, tmp.resolve("storage2").toString(), "", "jdk")

        then:
        out.size() == 0
        Files.readAllLines(file).size() >= 2
        Files.readAllLines(file).every { Json.parseTree(it).has("title") }
    }
}
