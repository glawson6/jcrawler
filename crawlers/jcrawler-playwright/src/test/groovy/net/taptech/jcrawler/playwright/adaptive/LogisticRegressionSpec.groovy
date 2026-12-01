package net.taptech.jcrawler.playwright.adaptive

import spock.lang.Specification

class LogisticRegressionSpec extends Specification {

    def "separates two classes and round-trips through the mljs JSON shape"() {
        given:
        def lr = new LogisticRegression(1000, 0.05)
        double[][] x = [[0, 1], [1, 0], [0.1, 0.9], [0.9, 0.2], [0.2, 0.8], [0.8, 0.1]] as double[][]
        int[] y = [0, 1, 0, 1, 0, 1] as int[]

        when:
        lr.train(x, y)

        then:
        lr.numberClasses() == 2
        lr.predict([[0.05, 0.95]] as double[][])[0] == 0
        lr.predict([[0.95, 0.05]] as double[][])[0] == 1
        lr.classifiers()[1].testScores([[0.95, 0.05]] as double[][])[0] > 0.5

        when:
        Map json = lr.toJson()
        def restored = LogisticRegression.fromJson(json)

        then:
        json.name == "LogisticRegression"
        json.classifiers*.name == ["LogisticRegressionTwoClasses", "LogisticRegressionTwoClasses"]
        json.classifiers[0].weights.keySet() == ["rows", "columns", "data"] as Set
        restored.predict([[0.05, 0.95]] as double[][])[0] == 0
        restored.classifiers()[0].weights() == lr.classifiers()[0].weights()
    }

    def "an untrained model reports no classifiers"() {
        expect:
        !new LogisticRegression(10, 0.1).isTrained()
        LogisticRegression.fromJson([name: "LogisticRegression"]).classifiers().isEmpty()
    }
}
