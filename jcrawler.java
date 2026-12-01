///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 21
//DEPS net.taptech.jcrawler:jcrawler-cli:0.1.0-SNAPSHOT
//REPOS mavenLocal,central,taptech=https://tooling.taptech.net/repository/maven-public/

/**
 * JBang launcher for the jcrawler CLI. Resolves the CLI jar (plus transitive
 * dependencies) from Maven and delegates to the Spring Shell application, so
 * every command and switch is identical to the exec jar:
 *
 *   jbang jcrawler.java crawl https://crawlee.dev --max-requests 10
 */
public class jcrawler {
    public static void main(String[] args) {
        net.taptech.jcrawler.cli.JcrawlerCliApplication.main(args);
    }
}
