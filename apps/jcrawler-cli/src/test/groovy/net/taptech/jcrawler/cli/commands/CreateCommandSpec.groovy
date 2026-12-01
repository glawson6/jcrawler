package net.taptech.jcrawler.cli.commands

import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path

class CreateCommandSpec extends Specification {

    @TempDir
    Path tmp

    def "create renders the template with substituted coordinates"() {
        given:
        CreateCommand command = new CreateCommand()
        Path dest = tmp.resolve("my-crawler")

        when:
        String message = command.create("my-crawler", "empty", "org.acme", "", dest.toString())

        then:
        message.contains("created from template 'empty'")
        Files.readString(dest.resolve("pom.xml")).contains("<groupId>org.acme</groupId>")
        Files.readString(dest.resolve("pom.xml")).contains("<artifactId>my-crawler</artifactId>")
        Files.exists(dest.resolve("src/main/java/org/acme/mycrawler/Main.java"))
        Files.exists(dest.resolve(".gitignore"))
    }

    def "create rejects bad names and lists templates"() {
        given:
        CreateCommand command = new CreateCommand()

        when:
        command.create("-bad", "empty", "org.acme", "", tmp.resolve("x").toString())

        then:
        thrown(IllegalArgumentException)
        command.templates().contains("empty")
        CreateCommand.toPackageSegment("123-My.App") == "app123myapp"
    }
}
