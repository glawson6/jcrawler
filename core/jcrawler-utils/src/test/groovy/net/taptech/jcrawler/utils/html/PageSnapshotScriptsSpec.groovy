package net.taptech.jcrawler.utils.html

import spock.lang.Specification

class PageSnapshotScriptsSpec extends Specification {

    def "ships the browser-side scripts as resources"() {
        expect:
        PageSnapshotScripts.expandShadowRoots().contains("function expandShadowRoots(document)")
        PageSnapshotScripts.snapshotPageWithIframes().contains("function snapshotPageWithIframes(document, serialize)")
        PageSnapshotScripts.snapshotPageWithIframes().contains("data-crawlee-iframe-id")
    }
}
