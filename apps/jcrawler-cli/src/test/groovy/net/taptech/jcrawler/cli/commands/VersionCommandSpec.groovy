package net.taptech.jcrawler.cli.commands

import spock.lang.Specification

class VersionCommandSpec extends Specification {

    def "version command reports the jcrawler version"() {
        when:
        String out = new VersionCommand().version()

        then:
        out.startsWith("jcrawler ")
        out.contains("SNAPSHOT") || out ==~ /jcrawler \d+\.\d+\.\d+.*/
    }
}
