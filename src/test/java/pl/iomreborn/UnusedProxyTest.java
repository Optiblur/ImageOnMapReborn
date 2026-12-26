package pl.iomreborn;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Pictures are downloaded without an HTTP proxy, so a server that has one is told at startup. */
class UnusedProxyTest {

    private static final List<String> OPTIONS =
            List.of("http.proxyHost", "https.proxyHost", "java.net.useSystemProxies", "socksProxyHost");

    @AfterEach
    void removeTheOptions() {
        OPTIONS.forEach(System::clearProperty);
    }

    @Test
    void findsEveryKindOfHttpProxy() {
        assertNull(ImageOnMapReborn.unusedProxy());
        System.setProperty("java.net.useSystemProxies", "true");
        assertEquals("java.net.useSystemProxies", ImageOnMapReborn.unusedProxy());
        System.setProperty("https.proxyHost", "proxy.example");
        assertEquals("https.proxyHost", ImageOnMapReborn.unusedProxy());
        System.setProperty("http.proxyHost", "proxy.example");
        assertEquals("http.proxyHost", ImageOnMapReborn.unusedProxy());
    }

    @Test
    void saysNothingWithoutOne() {
        System.setProperty("http.proxyHost", " ");
        System.setProperty("java.net.useSystemProxies", "false");
        System.setProperty("socksProxyHost", "proxy.example");
        assertNull(ImageOnMapReborn.unusedProxy());
    }
}
