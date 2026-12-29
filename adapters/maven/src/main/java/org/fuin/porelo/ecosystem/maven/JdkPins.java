package org.fuin.porelo.ecosystem.maven;

import static org.fuin.porelo.ecosystem.maven.PluginSettings.propertyPlace;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.apache.maven.model.Model;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.ecosystem.api.ToolAsk;
import org.fuin.porelo.ecosystem.shared.Answers;
import org.fuin.porelo.ecosystem.shared.JdkPin;
import org.fuin.porelo.ecosystem.shared.Place;
import org.fuin.porelo.ecosystem.shared.ToolUnavailable;
import org.fuin.porelo.ecosystem.shared.Tools;

/** The JDKs a build's poms pin by address and digest in their properties. */
final class JdkPins {
    private final LeftOut leftOut;
    private final List<ToolAsk> asks = new ArrayList<>();
    private final List<ToolAsk> graalvm = new ArrayList<>();
    // Each JDK a pom pins by address and digest, once for each such pair.
    private final Map<String, Finding> jdkPins = new LinkedHashMap<>();

    /** The version of each pin taken, with its place. */
    List<ToolAsk> asks() {
        return List.copyOf(asks);
    }

    /** The same of the pins that are a GraalVM. */
    List<ToolAsk> graalvm() {
        return List.copyOf(graalvm);
    }

    JdkPins(LeftOut leftOut) {
        this.leftOut = leftOut;
    }

    // The model is the effective one: its properties are filled in, a child's over its parent's.
    void read(Model model, Places places) {
        for (String name : new TreeSet<>(model.getProperties().stringPropertyNames())) {
            String url = model.getProperties().getProperty(name).strip();
            if (!name.endsWith(".url") || !JdkPin.isLinuxJdk(url)) {
                continue;
            }
            String prefix = name.substring(0, name.length() - ".url".length());
            String digest = model.getProperties().getProperty(prefix + ".sha256", "").strip();
            if (digest.isEmpty()) {
                digest = model.getProperties().getProperty(prefix + ".sha512", "").strip();
            }
            Place place = propertyPlace(model, name, places);
            if (digest.isEmpty()) {
                leftOut.failed(
                        place,
                        "a JDK is pinned by the property "
                                + name
                                + " without a digest beside it (.sha256 or .sha512), so it is not"
                                + " taken");
                continue;
            }
            try {
                JdkPin pin = JdkPin.of(url, digest);
                String value = pin.download().url() + " " + pin.download().digest();
                if (jdkPins.containsKey(value)) {
                    continue;
                }
                // Two modules may pin two JDKs under one name.
                Set<String> used = new HashSet<>();
                jdkPins.values().forEach(f -> used.add(f.key()));
                String key = "jdk.pin." + prefix;
                for (int n = 2; used.contains(key); n++) {
                    key = "jdk.pin." + prefix + "." + n;
                }
                List<ToolAsk> ask = Tools.ask(pin.download().version(), place).stream().toList();
                asks.addAll(ask);
                if (pin.vendor().equals("GraalVM")) {
                    graalvm.addAll(ask);
                }
                jdkPins.put(
                        value,
                        Answers.tool(
                                key,
                                value,
                                place,
                                pin.vendor()
                                        + " "
                                        + pin.download().version()
                                        + " for "
                                        + pin.processor().shown()
                                        + ", the JDK the properties "
                                        + name
                                        + " and its digest pin"));
            } catch (ToolUnavailable e) {
                leftOut.failed(
                        place,
                        "a JDK is pinned by the property "
                                + name
                                + ", which is not taken: "
                                + e.getMessage());
            }
        }
    }

    /** Each JDK pinned, once for each address and digest, in the order first read. */
    List<Finding> findings() {
        return new ArrayList<>(jdkPins.values());
    }
}
