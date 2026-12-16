package org.fuin.porelo.ecosystem.shared;

/**
 * Breaks the package rule on purpose: uses a class of a listed package that a jar the pom does not
 * declare holds; only its test imports it.
 */
final class PlantedSplitReach {
    private PlantedSplitReach() {}

    static boolean reach() {
        return org.fuin.porelo.wire.SocketContext.available();
    }
}
