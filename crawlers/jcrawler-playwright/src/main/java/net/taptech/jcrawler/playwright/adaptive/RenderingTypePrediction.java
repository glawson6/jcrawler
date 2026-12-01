package net.taptech.jcrawler.playwright.adaptive;

/** A prediction plus how strongly the predictor recommends verifying it with a detection run (0..1). */
public record RenderingTypePrediction(RenderingType renderingType, double detectionProbabilityRecommendation) {
}
