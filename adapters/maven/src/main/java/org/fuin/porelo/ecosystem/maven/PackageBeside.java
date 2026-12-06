package org.fuin.porelo.ecosystem.maven;

import org.fuin.porelo.ecosystem.api.Finding;

/** A package placed where what asks for it stands, so a person reads both in one place. */
final class PackageBeside {
    private PackageBeside() {}

    static Finding of(Finding asked, String name, boolean unknown, String note) {
        return new Finding(
                Finding.Part.TOOLS,
                "package." + name,
                unknown ? "" : name,
                asked.file(),
                asked.line(),
                asked.origin(),
                unknown,
                note);
    }
}
