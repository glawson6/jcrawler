///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 21
//DEPS net.taptech.jcrawler:jcrawler-cli:0.1.0-SNAPSHOT
//REPOS mavenLocal,central,taptech=https://tooling.taptech.net/repository/maven-public/

/**
 * JBang launcher for the jcrawler CLI (Spring Shell). Every command and switch is identical to the exec jar:
 *
 *   jbang Jcrawler.java crawl https://crawlee.dev --max-requests 10 --output ndjson
 *   jbang Jcrawler.java create my-crawler --template jsoup
 *   jbang Jcrawler.java storage ls
 *
 * Data goes to stdout, logs to stderr. With no arguments the interactive shell starts.
 */
public class Jcrawler {
    public static void main(String[] args) {
        net.taptech.jcrawler.cli.JcrawlerCliApplication.main(args);
    }
}
