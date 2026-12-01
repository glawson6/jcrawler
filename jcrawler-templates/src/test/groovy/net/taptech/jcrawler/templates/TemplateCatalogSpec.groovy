package net.taptech.jcrawler.templates

import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path

class TemplateCatalogSpec extends Specification {

    @TempDir
    Path dir

    def "lists the bundled templates from the manifest"() {
        given:
        TemplateCatalog catalog = new TemplateCatalog()

        expect:
        catalog.list()*.name().contains("empty")
        catalog.find("empty").get().files().contains("pom.xml")
        catalog.find("nope").isEmpty()
    }

    def "renders a template substituting placeholders in paths and contents"() {
        given:
        TemplateCatalog catalog = new TemplateCatalog()
        Path dest = dir.resolve("demo")

        when:
        List<Path> written = catalog.render("empty", new TemplateCatalog.Variables("com.acme", "demo", "com.acme.demo", "9.9.9"), dest)

        then:
        written.size() == 6
        Files.exists(dest.resolve("src/main/java/com/acme/demo/Main.java"))
        Files.exists(dest.resolve("Dockerfile"))
        Files.exists(dest.resolve(".gitignore"))
        Files.exists(dest.resolve(".sdkmanrc"))
        Files.readString(dest.resolve("src/main/java/com/acme/demo/Main.java")).startsWith("package com.acme.demo;")
        Files.readString(dest.resolve("pom.xml")).contains("<artifactId>demo</artifactId>")
        Files.readString(dest.resolve("pom.xml")).contains("<jcrawler.version>9.9.9</jcrawler.version>")
        !Files.readString(dest.resolve("pom.xml")).contains("__")
    }

    def "renders the jsoup template with routes, renamed dotfiles and substituted placeholders"() {
        given:
        TemplateCatalog catalog = new TemplateCatalog()
        Path dest = dir.resolve("shop")

        when:
        List<Path> written = catalog.render("jsoup", new TemplateCatalog.Variables("org.shop", "shop-crawler", "org.shop.crawler", "1.2.3"), dest)

        then:
        written.size() == 7
        Files.exists(dest.resolve(".gitignore"))
        Files.exists(dest.resolve(".sdkmanrc"))
        Files.exists(dest.resolve("Dockerfile"))
        !Files.exists(dest.resolve("_gitignore"))
        Files.readString(dest.resolve("src/main/java/org/shop/crawler/Main.java")).startsWith("package org.shop.crawler;")
        Files.readString(dest.resolve("src/main/java/org/shop/crawler/Routes.java")).contains("JsoupCrawler.createRouter()")
        Files.readString(dest.resolve("src/main/java/org/shop/crawler/Routes.java")).contains('includeGlobs("https://crawlee.dev/**")')
        Files.readString(dest.resolve(".gitignore")).contains("storage/")

        and:
        String pom = Files.readString(dest.resolve("pom.xml"))
        pom.contains("<groupId>org.shop</groupId>")
        pom.contains("<artifactId>shop-crawler</artifactId>")
        pom.contains("<artifactId>jcrawler-jsoup</artifactId>")
        pom.contains("<jcrawler.version>1.2.3</jcrawler.version>")
        pom.contains("<exec.mainClass>org.shop.crawler.Main</exec.mainClass>")

        and: "no placeholder survives in any rendered file"
        written.every { !Files.readString(it).contains("__") }
    }

    def "every manifest file of every template exists as a resource"() {
        given:
        TemplateCatalog catalog = new TemplateCatalog()

        expect:
        catalog.list()*.name().toSet() == ["jsoup", "playwright", "adaptive", "empty"].toSet()
        catalog.list().every { template ->
            template.files().every { file ->
                getClass().classLoader.getResource("templates/${template.name()}/${file}") != null
            }
        }
    }

    def "refuses unknown templates, non-empty destinations and invalid packages"() {
        given:
        TemplateCatalog catalog = new TemplateCatalog()
        TemplateCatalog.Variables vars = new TemplateCatalog.Variables("g", "a", "p.q", null)

        when:
        catalog.render("nope", vars, dir.resolve("x"))

        then:
        thrown(IllegalArgumentException)

        when:
        Path full = dir.resolve("full")
        Files.createDirectories(full)
        Files.writeString(full.resolve("f"), "x")
        catalog.render("empty", vars, full)

        then:
        thrown(IllegalStateException)

        when:
        new TemplateCatalog.Variables("g", "a", "1bad", null)

        then:
        thrown(IllegalArgumentException)
    }

    def "manifest parsing and substitution helpers"() {
        expect:
        TemplateCatalog.parseManifest('{"templates":[{"name":"a","description":"d","files":["x","y/z"]}]}')[0].files() == ["x", "y/z"]
        TemplateCatalog.substitute("__PACKAGE_PATH__/__UNKNOWN__", [PACKAGE_PATH: "a/b"]) == "a/b/__UNKNOWN__"
        TemplateCatalog.targetName("a/_gitignore") == "a/.gitignore"
        TemplateCatalog.targetName("_x") == ".x"
        TemplateCatalog.targetName("src/Main.java") == "src/Main.java"
    }
}
