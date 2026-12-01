package net.taptech.jcrawler.core

import spock.lang.Specification

class JcrawlerVersionSpec extends Specification {

    def "version is filtered in from the Maven build"() {
        expect:
        JcrawlerVersion.get() != "unknown"
        !JcrawlerVersion.get().contains('${')
    }
}
