package org.fuin.porelo.ecosystem.shared;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A JDK a checkout pins by its archive's address and digest, read from the archive's own file name.
 *
 * @param vendor whose JDK it is, {@code GraalVM} or {@code Temurin}
 * @param major its major version
 * @param processor the one it runs on
 * @param download the archive, checked as a vendor's answer is
 */
public record JdkPin(String vendor, int major, Processor processor, ToolDownload download) {
    private static final Pattern TEMURIN =
            Pattern.compile(
                    "OpenJDK(\\d{1,4})U-jdk_(x64|aarch64)_linux_hotspot_([0-9][0-9A-Za-z._-]{0,39})\\.tar\\.gz");

    private static final List<String> LINUX_PROCESSORS =
            List.of("x64", "x86_64", "amd64", "aarch64", "arm64");

    /**
     * Whether an address names a JDK archive for Linux on x86-64 or arm64, of any vendor.
     *
     * @param url the address as written
     * @return true when its file name says so
     */
    public static boolean isLinuxJdk(String url) {
        String name = fileName(url).toLowerCase(Locale.ROOT);
        return name.contains("jdk")
                && name.contains("linux")
                && LINUX_PROCESSORS.stream().anyMatch(name::contains)
                && (name.endsWith(".tar.gz") || name.endsWith(".tgz") || name.endsWith(".zip"));
    }

    /**
     * Reads a pin.
     *
     * @param url the archive's address
     * @param digest its hex digest as written, trimmed and in either case
     * @return the pin
     * @throws ToolUnavailable when the file name is no known vendor's, the JDK is open to
     *     Java4Shell, or the address or digest would not be taken from a vendor either
     */
    public static JdkPin of(String url, String digest) {
        String hex = digest.strip().toLowerCase(Locale.ROOT);
        String name = fileName(url);
        Matcher graalvm = JdkDownloads.GRAALVM_ASSET.matcher(name);
        if (graalvm.matches()) {
            int major = JdkDownloads.graalvmMajor(graalvm);
            String version = graalvm.group("version");
            Java4Shell.refuseOpen("GraalVM CE", major, graalvm.group("release"), version);
            return new JdkPin(
                    "GraalVM",
                    major,
                    processor(graalvm.group("processor")),
                    new ToolDownload(version, url, hex, JdkDownloads.HOSTS));
        }
        Matcher temurin = TEMURIN.matcher(name);
        if (temurin.matches()) {
            int major = Integer.parseInt(temurin.group(1));
            Java4Shell.refuseOpen("Temurin", major, null, temurin.group(3));
            return new JdkPin(
                    "Temurin",
                    major,
                    processor(temurin.group(2)),
                    new ToolDownload(temurin.group(3), url, hex, JdkDownloads.HOSTS));
        }
        throw new ToolUnavailable("its file name " + name + " is no GraalVM CE or Temurin archive");
    }

    /**
     * Whether two pins are one release of one JDK, each for its own processor.
     *
     * @param other the other pin
     * @return true when their archives' names differ in the processor alone
     */
    public boolean isForTheOtherProcessor(JdkPin other) {
        return processor != other.processor && release().equals(other.release());
    }

    private String release() {
        return fileName(download.url()).replace(processor.jdk(), "");
    }

    private static Processor processor(String named) {
        return named.equals(Processor.ARM64.jdk()) ? Processor.ARM64 : Processor.X86_64;
    }

    private static String fileName(String url) {
        return url.substring(url.lastIndexOf('/') + 1);
    }
}
