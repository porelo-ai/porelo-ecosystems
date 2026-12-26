package org.fuin.porelo.ecosystem.shared;

import java.util.List;

/** What an image line fetches a tool from: one archive for every processor, or one for each. */
public sealed interface ToolSource permits ToolDownload, ToolArchives {
    /**
     * The archives the line may fetch.
     *
     * @return them, at least one
     */
    List<ToolDownload> downloads();
}
