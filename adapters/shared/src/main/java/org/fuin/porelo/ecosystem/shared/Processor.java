package org.fuin.porelo.ecosystem.shared;

/** The processors an image can be built on. */
public enum Processor {
    /** Intel's and AMD's. */
    X86_64("x86_64", "x86-64"),
    /** ARM's of 64 bits. */
    ARM64("aarch64", "arm64");

    private final String machine;
    private final String shown;

    Processor(String machine, String shown) {
        this.machine = machine;
        this.shown = shown;
    }

    /**
     * Its name as Linux says it.
     *
     * @return what {@code uname -m} answers
     */
    public String machine() {
        return machine;
    }

    /**
     * Its name as a person reads it.
     *
     * @return the name
     */
    public String shown() {
        return shown;
    }
}
