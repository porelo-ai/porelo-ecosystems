package org.fuin.porelo.ecosystem.flutter;

/**
 * Uses a class of a listed package, which breaks the package rule once the jar holding it counts as
 * not declared; only its test imports it.
 */
final class PlantedUndeclaredReach {
    private PlantedUndeclaredReach() {}

    static Object reach() {
        return org.fuin.porelo.wire.LimitFactors.DEFAULT;
    }
}
