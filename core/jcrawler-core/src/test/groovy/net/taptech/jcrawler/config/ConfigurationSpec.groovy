package net.taptech.jcrawler.config

import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration

class ConfigurationSpec extends Specification {

    @TempDir
    Path dir

    def "defaults match Crawlee"() {
        when:
        Configuration c = Configuration.defaults()

        then:
        c.purgeOnStart()
        c.maxUsedCpuRatio() == 0.95d
        c.availableMemoryRatio() == 0.25d
        c.memoryMbytes().empty
        c.persistStateInterval() == Duration.ofMillis(60_000)
        c.internalTimeout().empty
        c.systemInfoInterval() == Duration.ofMillis(1_000)
        c.headless()
        !c.xvfb()
        !c.disableBrowserSandbox()
        c.persistStorage()
        c.storageDir() == Path.of("./storage")
        c.containerized().empty
    }

    def "precedence: explicit > JCRAWLER_ > CRAWLEE_ > jcrawler.json > crawlee.json > default"() {
        given:
        Files.writeString(dir.resolve("crawlee.json"), '{ "storageDir": "from-crawlee-json", "headless": false, "memoryMbytes": 100 }')
        Files.writeString(dir.resolve("jcrawler.json"), '// comment\n{ "storageDir": "from-jcrawler-json", }')
        Map<String, String> env = [
                CRAWLEE_STORAGE_DIR : "from-crawlee-env",
                CRAWLEE_HEADLESS    : "true",
                JCRAWLER_HEADLESS   : "0",
                CRAWLEE_MEMORY_MBYTES: "200",
        ]

        when:
        Configuration c = ConfigurationLoader.load(Configuration.builder().memoryMbytes(300L), env, dir)

        then:
        c.storageDir() == Path.of("from-crawlee-env")   // env beats files
        !c.headless()                                     // JCRAWLER_ beats CRAWLEE_
        c.memoryMbytes().get() == 300L                     // explicit beats everything
        c.raw().storageDir == "from-crawlee-env"
    }

    def "jcrawler.json beats crawlee.json when no env is set"() {
        given:
        Files.writeString(dir.resolve("crawlee.json"), '{ "storageDir": "a" }')
        Files.writeString(dir.resolve("jcrawler.json"), '{ "storageDir": "b" }')

        expect:
        ConfigurationLoader.load(Configuration.builder(), [:], dir).storageDir() == Path.of("b")
    }

    def "boolean coercion follows Crawlee: only 0 and false are false"() {
        expect:
        ConfigurationLoader.bool(value) == expected

        where:
        value   | expected
        "0"     | false
        "false" | false
        "FALSE" | false
        "1"     | true
        "true"  | true
        "yes"   | true
        ""      | true
    }

    def "invalid env values are ignored with a warning instead of failing"() {
        when:
        Configuration c = ConfigurationLoader.load(Configuration.builder(), [CRAWLEE_MEMORY_MBYTES: "lots"], dir)

        then:
        c.memoryMbytes().empty
    }

    def "internal timeout is max(2 x handler, 5 minutes) unless configured"() {
        expect:
        ConfigurationLoader.internalTimeout(Configuration.defaults(), Duration.ofSeconds(60)) == Duration.ofMinutes(5)
        ConfigurationLoader.internalTimeout(Configuration.defaults(), Duration.ofMinutes(10)) == Duration.ofMinutes(20)
        ConfigurationLoader.internalTimeout(Configuration.builder().internalTimeout(Duration.ofSeconds(7)).build(), Duration.ofMinutes(10)) == Duration.ofSeconds(7)
    }

    def "ratios are validated"() {
        when:
        Configuration.builder().availableMemoryRatio(1.5d).build()

        then:
        thrown(IllegalArgumentException)
    }
}
