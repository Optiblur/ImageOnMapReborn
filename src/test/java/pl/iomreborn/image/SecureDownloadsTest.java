package pl.iomreborn.image;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.net.ssl.ExtendedSSLSession;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManagerFactory;
import java.io.IOException;
import java.io.InputStream;
import java.net.IDN;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** HTTPS: a picture is only taken from a website with a valid certificate made out to the name in the link. */
class SecureDownloadsTest {

    private static final char[] PASSWORD = "secret".toCharArray();
    private static final byte[] PICTURE = "picture".getBytes(StandardCharsets.US_ASCII);

    @TempDir
    static Path folder;
    private static SSLSocketFactory usual;
    private static KeyStore authority;
    private static KeyStore website;

    /** An authority for certificates of its own, and the key of a website. */
    @BeforeAll
    static void makeKeys() throws Exception {
        usual = HttpsURLConnection.getDefaultSSLSocketFactory();
        keytool("-genkeypair", "-alias", "authority", "-keyalg", "EC", "-dname", "CN=Test authority", "-ext", "bc:c",
                "-validity", "3650", "-keystore", "authority.p12");
        keytool("-genkeypair", "-alias", "website", "-keyalg", "EC", "-dname", "CN=Website", "-keystore", "website.p12");
        keytool("-certreq", "-alias", "website", "-file", "website.csr", "-keystore", "website.p12");
        authority = load("authority.p12");
        website = load("website.p12");
    }

    private static void keytool(String... arguments) throws Exception {
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "keytool").toString());
        command.addAll(List.of(arguments));
        command.addAll(List.of("-storetype", "PKCS12", "-storepass", new String(PASSWORD)));
        Path output = folder.resolve("keytool.txt");
        Process process = new ProcessBuilder(command).directory(folder.toFile()).redirectErrorStream(true)
                .redirectOutput(output.toFile()).start();
        assertEquals(0, process.waitFor(), () -> "keytool failed, see " + output);
    }

    private static KeyStore load(String file) throws Exception {
        KeyStore keys = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(folder.resolve(file))) {
            keys.load(in, PASSWORD);
        }
        return keys;
    }

    @AfterEach
    void trustAsUsual() {
        HttpsURLConnection.setDefaultSSLSocketFactory(usual);
    }

    /** From now on, certificates of the test authority are as good as any other. */
    private static void trustTheAuthority() throws Exception {
        KeyStore trusted = KeyStore.getInstance("PKCS12");
        trusted.load(null, null);
        trusted.setCertificateEntry("authority", authority.getCertificate("authority"));
        TrustManagerFactory managers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        managers.init(trusted);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, managers.getTrustManagers(), null);
        HttpsURLConnection.setDefaultSSLSocketFactory(context.getSocketFactory());
    }

    /** A website whose certificate is for {@code names} and valid from {@code start} for {@code days}. */
    private static final class Website implements AutoCloseable {
        private final SSLServerSocket server;
        private final CompletableFuture<List<String>> askedFor = new CompletableFuture<>();

        Website(String names, String start, int days) throws Exception {
            keytool("-gencert", "-alias", "authority", "-infile", "website.csr", "-outfile", "website.cer", "-ext",
                    "san=" + names, "-startdate", start, "-validity", String.valueOf(days), "-keystore", "authority.p12");
            Certificate certificate;
            try (InputStream in = Files.newInputStream(folder.resolve("website.cer"))) {
                certificate = CertificateFactory.getInstance("X.509").generateCertificate(in);
            }
            KeyStore keys = KeyStore.getInstance("PKCS12");
            keys.load(null, null);
            keys.setKeyEntry("website", (PrivateKey) website.getKey("website", PASSWORD), PASSWORD,
                    new Certificate[] {certificate, authority.getCertificate("authority")});
            KeyManagerFactory managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            managers.init(keys, PASSWORD);
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(managers.getKeyManagers(), null, null);
            server = (SSLServerSocket) context.getServerSocketFactory().createServerSocket(0, 5,
                    InetAddress.getByName(names.startsWith("ip:0") ? "::1" : "127.0.0.1"));
            Thread thread = new Thread(this::answer);
            thread.setDaemon(true);
            thread.start();
        }

        private void answer() {
            while (!server.isClosed()) {
                try (SSLSocket client = (SSLSocket) server.accept()) {
                    client.startHandshake();
                    List<String> names = new ArrayList<>();
                    ((ExtendedSSLSession) client.getSession()).getRequestedServerNames()
                            .forEach(name -> names.add(((SNIHostName) name).getAsciiName()));
                    client.getInputStream().read(new byte[8192]);
                    askedFor.complete(names);
                    client.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 7\r\n\r\npicture".getBytes(
                            StandardCharsets.US_ASCII));
                } catch (IOException refused) {
                    // the plugin did not like the certificate
                }
            }
        }

        int port() {
            return server.getLocalPort();
        }

        @Override
        public void close() throws IOException {
            server.close();
        }
    }

    private static byte[] download(String host, Website website) throws RenderException {
        return ImageDownloader.download(new ImageDownloader.Request("https://" + host + ":" + website.port() + "/a.png",
                5000, 1024, false, "test", List.of(), false));
    }

    private static void assertRefused(String host, Website website, String reason) {
        RenderException ex = assertThrows(RenderException.class, () -> download(host, website));
        assertEquals("error.download-failed", ex.getKey());
        assertTrue(ex.getArgs()[0].toString().contains(reason), ex.getArgs()[0].toString());
        assertTrue(!website.askedFor.isDone(), "the website got a request in spite of its certificate");
    }

    @Test
    void takesPicturesFromAWebsiteWithAValidCertificate() throws Exception {
        trustTheAuthority();
        try (Website website = new Website("dns:localhost", "-1d", 30)) {
            assertArrayEquals(PICTURE, download("localhost", website));
        }
        try (Website website = new Website("ip:0:0:0:0:0:0:0:1", "-1d", 30)) {
            assertArrayEquals(PICTURE, download("[::1]", website));
        }
    }

    @Test
    void refusesACertificateThatRanOut() throws Exception {
        trustTheAuthority();
        try (Website website = new Website("dns:localhost", "-30d", 20)) {
            assertRefused("localhost", website, "validity check failed");
        }
    }

    @Test
    void refusesACertificateNobodyKnows() throws Exception {
        try (Website website = new Website("dns:localhost", "-1d", 30)) {
            assertRefused("localhost", website, "unable to find valid certification path");
        }
    }

    @Test
    void refusesTheCertificateOfAnotherWebsite() throws Exception {
        trustTheAuthority();
        try (Website website = new Website("dns:example.com", "-1d", 30)) {
            assertRefused("localhost", website, "No subject alternative DNS name matching localhost found");
            assertRefused("127.0.0.1", website, "No subject alternative names matching IP address 127.0.0.1 found");
        }
    }

    /** Many websites share one address; the name tells the server whose certificate to show (SNI). */
    @Test
    void tellsTheServerWhichWebsiteItWants() throws Exception {
        trustTheAuthority();
        try (Website website = new Website("dns:pictures.example", "-1d", 30)) {
            assertEquals(200, connect("https://pictures.example:" + website.port() + "/a.png").status());
            assertEquals(List.of("pictures.example"), website.askedFor.get(5, TimeUnit.SECONDS));
            assertThrows(SSLHandshakeException.class, () -> connect("https://other.example:" + website.port() + "/"));
        }
        String polish = IDN.toASCII("\u017c\u00f3\u0142w.example");
        try (Website website = new Website("dns:" + polish, "-1d", 30)) {
            assertEquals(200, connect("https://\u017c\u00f3\u0142w.example:" + website.port() + "/a.png").status());
            assertEquals(List.of(polish), website.askedFor.get(5, TimeUnit.SECONDS));
        }
    }

    /** Asks the server on this computer, whatever website the link names. */
    private static WebConnection connect(String url) throws IOException {
        return new WebConnection(new Socket(), new URL(url), InetAddress.getByName("127.0.0.1"), 5000, "test", "*/*",
                new WebConnection.Allowance(10_000));
    }
}
