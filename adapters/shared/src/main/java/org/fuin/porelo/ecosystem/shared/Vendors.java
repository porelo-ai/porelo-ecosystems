package org.fuin.porelo.ecosystem.shared;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;
import org.fuin.porelo.ecosystem.api.EcosystemProtocol;
import org.fuin.porelo.ecosystem.api.Finding;
import org.fuin.porelo.forge.http.HttpObserver;
import org.fuin.porelo.wire.LimitFactors;
import org.jspecify.annotations.Nullable;

/**
 * How an adapter asks its tools' vendors in one call, with the proxies and limits Porelo passed.
 */
public final class Vendors {
    private final Function<String, @Nullable String> environment;
    private final BiFunction<Map<String, String>, LimitFactors, VendorFetch> connect;
    private final LimitFactors limits;

    /**
     * As an installed adapter asks: its environment holds what Porelo passed for the call.
     *
     * @param agent the adapter's package name, which a vendor reads as who asks
     * @param observer is told of each request
     */
    public Vendors(String agent, HttpObserver observer) {
        this(
                System::getenv,
                (proxies, limits) -> new VendorHttp(agent, proxies, limits, observer),
                LimitFactors.DEFAULT);
    }

    /**
     * As a test asks.
     *
     * @param environment the environment
     * @param connect what connects, given the proxy variables and the limits
     * @param limits the factors the time limits follow
     */
    public Vendors(
            Function<String, @Nullable String> environment,
            BiFunction<Map<String, String>, LimitFactors, VendorFetch> connect,
            LimitFactors limits) {
        this.environment = environment;
        this.connect = connect;
        this.limits = limits;
    }

    /**
     * The same with other limits.
     *
     * @param factors the factors Porelo handed on
     * @return what asks by them
     */
    public Vendors withLimits(LimitFactors factors) {
        return new Vendors(environment, connect, factors);
    }

    /**
     * Makes tools exact in one call, whose connections end with it.
     *
     * @param resolving what asks, given how an address is read
     * @return its answer; with a proxy that cannot be read, each request fails and says so
     */
    public List<Finding> ask(Function<VendorFetch, List<Finding>> resolving) {
        Map<String, String> proxies = new LinkedHashMap<>();
        for (String name : EcosystemProtocol.PROXY_VARIABLES) {
            String value = environment.apply(name);
            if (value != null) {
                proxies.put(name, value);
            }
        }
        VendorFetch fetch;
        try {
            fetch = connect.apply(proxies, limits);
        } catch (ToolUnavailable e) {
            // Each tool then says this as why it was not found.
            fetch =
                    (route, uri) -> {
                        throw e;
                    };
        }
        try {
            return resolving.apply(fetch);
        } finally {
            if (fetch instanceof VendorHttp http) {
                http.close();
            }
        }
    }
}
