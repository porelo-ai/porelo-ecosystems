package org.fuin.porelo.ecosystem.shared;

import java.util.List;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.api.ToolAsk;

/**
 * What a checkout asks of one tool: the finding that decides, and every place it follows from.
 *
 * @param finding what is asked, or that it is unknown
 * @param asks each place that asks, none when nothing does
 */
public record Asked(Finding finding, List<ToolAsk> asks) {
    /** Copies the list. */
    public Asked {
        asks = List.copyOf(asks);
    }

    /**
     * What nothing in particular asks.
     *
     * @param finding what is taken then
     * @return it, with no place that asks
     */
    public static Asked byNobody(Finding finding) {
        return new Asked(finding, List.of());
    }
}
