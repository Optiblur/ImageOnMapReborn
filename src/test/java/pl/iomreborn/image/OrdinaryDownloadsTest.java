package pl.iomreborn.image;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManagerFactory;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.List;
import java.util.Random;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The different ways ordinary websites send a picture. */
class OrdinaryDownloadsTest {

    private static final byte[] PICTURE = new byte[200_000];

    static {
        new Random(1).nextBytes(PICTURE);
    }

    private static byte[] download(String url, long maxBytes) throws RenderException {
        return ImageDownloader.download(new ImageDownloader.Request(url, 5000, maxBytes, false, "test agent", List.of(),
                false));
    }

    private static String failure(String url, long maxBytes) {
        return assertThrows(RenderException.class, () -> download(url, maxBytes)).getKey();
    }

    /** Sends the same bytes whatever it is asked, then closes the connection or keeps it open like many websites. */
    private static byte[] downloadAnswer(boolean keepOpen, long maxBytes, byte[]... answer) throws Exception {
        try (ServerSocket server = new ServerSocket(0, 8, InetAddress.getLoopbackAddress())) {
            Thread thread = new Thread(() -> {
                try (Socket client = server.accept()) {
                    client.getInputStream().read(new byte[8192]);
                    for (byte[] part : answer) {
                        client.getOutputStream().write(part);
                    }
                    if (keepOpen) {
                        TimeUnit.SECONDS.sleep(20);
                    }
                } catch (IOException | InterruptedException ignored) {
                    // the download is over
                }
            });
            thread.setDaemon(true);
            thread.start();
            long start = System.nanoTime();
            byte[] result = download("http://127.0.0.1:" + server.getLocalPort() + "/a.png", maxBytes);
            assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(4), "waited for more than the picture");
            return result;
        }
    }

    private static byte[] text(String text) {
        return text.getBytes(StandardCharsets.ISO_8859_1);
    }

    @Test
    void takesAPictureOfKnownLength() throws Exception {
        byte[] head = text("HTTP/1.1 200 OK\r\ncontent-length: " + PICTURE.length + "\r\nContent-Type: image/png\r\n\r\n");
        assertArrayEquals(PICTURE, downloadAnswer(true, PICTURE.length, head, PICTURE));
        assertArrayEquals(PICTURE, downloadAnswer(false, 1 << 20, head, PICTURE));
    }

    @Test
    void takesAPictureThatEndsWithTheConnection() throws Exception {
        assertArrayEquals(PICTURE, downloadAnswer(false, PICTURE.length, text("HTTP/1.0 200 OK\r\n\r\n"), PICTURE));
        assertArrayEquals(PICTURE, downloadAnswer(false, PICTURE.length, text("HTTP/1.1 200\r\nConnection: close\r\n\r\n"),
                PICTURE));
    }

    @Test
    void takesAPictureInPieces() throws Exception {
        byte[] first = java.util.Arrays.copyOf(PICTURE, 0x1a2B);
        byte[] second = java.util.Arrays.copyOfRange(PICTURE, 0x1a2B, PICTURE.length);
        byte[] head = text("HTTP/1.1 200 OK\r\ntransfer-encoding: Chunked\r\n\r\n1a2B\r\n");
        byte[] middle = text("\r\n" + Integer.toHexString(second.length) + " ; name=value\r\n");
        assertArrayEquals(PICTURE, downloadAnswer(true, PICTURE.length, head, first, middle, second,
                text("\r\n0\r\n\r\n")));
        assertArrayEquals(PICTURE, downloadAnswer(false, PICTURE.length, head, first, middle, second,
                text("\r\n0\r\nX-Checksum: 5\r\n\r\n")));
    }

    @Test
    void ignoresAnAnswerBeforeTheAnswer() throws Exception {
        assertArrayEquals(PICTURE, downloadAnswer(true, PICTURE.length, text("HTTP/1.1 100 Continue\r\n\r\n"
                + "HTTP/1.1 200 OK\r\nContent-Length: " + PICTURE.length + "\r\n\r\n"), PICTURE));
    }

    @Test
    void takesWebsitesWithManyHeaders() throws Exception {
        assertArrayEquals(PICTURE, downloadAnswer(true, PICTURE.length, text("HTTP/1.1 200 OK\r\n"
                + "Content-Security-Policy: " + "https://example.com ".repeat(1000) + "\r\n"
                + "Set-Cookie: a=b\r\n".repeat(100) + "Content-Length: " + PICTURE.length + "\r\n\r\n"), PICTURE));
    }

    private interface Handler {
        void answer(HttpExchange exchange, String file) throws IOException;
    }

    private static HttpServer start(HttpServer server, Handler handler) throws IOException {
        server.createContext("/", exchange -> {
            try (exchange) {
                handler.answer(exchange, exchange.getRequestURI().toString());
            }
        });
        server.start();
        return server;
    }

    private static InetSocketAddress anyPort() {
        return new InetSocketAddress(InetAddress.getLoopbackAddress(), 0);
    }

    @Test
    void asksLikeABrowser() throws Exception {
        String[] seen = new String[4];
        HttpServer server = start(HttpServer.create(anyPort(), 0), (exchange, file) -> {
            seen[0] = exchange.getRequestMethod() + " " + file;
            seen[1] = exchange.getRequestHeaders().getFirst("Host");
            seen[2] = exchange.getRequestHeaders().getFirst("User-Agent");
            seen[3] = exchange.getRequestHeaders().getFirst("Accept");
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write(PICTURE);
        });
        try {
            String host = "localhost:" + server.getAddress().getPort();
            assertArrayEquals(PICTURE, download("http://" + host + "/a%20b/c.png?ex=1&is=%2F#part", 1 << 20));
            assertEquals("GET /a%20b/c.png?ex=1&is=%2F", seen[0]);
            assertEquals(host, seen[1]);
            assertEquals("test agent", seen[2]);
            assertTrue(seen[3].startsWith("image/webp,image/png"), seen[3]);
            download("http://" + host, 1 << 20);
            assertEquals("GET /", seen[0]);
            download("http://" + host + "?a", 1 << 20);
            assertEquals("GET /?a", seen[0]);
        } finally {
            server.stop(0);
        }
    }

    /** What the server is asked for in the first line of a request, with its escapes (%C5%BC) undone. */
    private static String fileAskedFor(String linkBeforePort, String linkAfterPort, String address) throws Exception {
        try (ServerSocket server = new ServerSocket(0, 8, InetAddress.getByName(address))) {
            String[] line = new String[1];
            Thread thread = new Thread(() -> {
                try (Socket client = server.accept()) {
                    byte[] request = new byte[8192];
                    int length = client.getInputStream().read(request);
                    line[0] = new String(request, 0, length, StandardCharsets.ISO_8859_1);
                    client.getOutputStream().write(text("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok"));
                } catch (IOException ignored) {
                    // line stays null
                }
            });
            thread.start();
            assertArrayEquals(text("ok"), download(linkBeforePort + server.getLocalPort() + linkAfterPort, 1024));
            thread.join();
            String host = linkBeforePort.substring(linkBeforePort.indexOf("//") + 2) + server.getLocalPort();
            assertTrue(line[0].contains("\r\nHost: " + host + "\r\n"), line[0]);
            String file = line[0].substring("GET ".length(), line[0].indexOf(" HTTP/1.1\r\n"));
            return URLDecoder.decode(file.replace("+", "%2B").replace("%25", "%2525"), StandardCharsets.ISO_8859_1);
        }
    }

    private static String utf8(String text) {
        return new String(text.getBytes(StandardCharsets.UTF_8), StandardCharsets.ISO_8859_1);
    }

    @Test
    void takesLinksWithPolishLettersAndEscapes() throws Exception {
        String polish = "/za\u017c\u00f3\u0142\u0107/g\u0119\u015bl\u0105.png?kot=\u017b\u00d3\u0141\u0106";
        assertEquals(utf8(polish), fileAskedFor("http://127.0.0.1:", polish, "127.0.0.1"));
        assertEquals("/a b/" + utf8("\u017c") + ".png?a=1+2&b=c d",
                fileAskedFor("http://localhost:", "/a%20b/%C5%BC.png?a=1+2&b=c%20d", "127.0.0.1"));
        assertEquals("/100%25.png", fileAskedFor("http://127.0.0.1:", "/100%25.png", "127.0.0.1"));
    }

    @Test
    void takesLinksWithAnIpv6Address() throws Exception {
        assertEquals("/a.png", fileAskedFor("http://[::1]:", "/a.png", "::1"));
        assertEquals("/", fileAskedFor("http://[0:0:0:0:0:0:0:1]:", "", "::1"));
    }

    @Test
    void followsRedirectsWithSpacesAndPolishLetters() throws Exception {
        String[] asked = new String[1];
        byte[] redirect = "HTTP/1.1 302 Found\r\nLocation: /m\u00f3j kot.png\r\n\r\n".getBytes(StandardCharsets.UTF_8);
        try (ServerSocket server = new ServerSocket(0, 8, InetAddress.getLoopbackAddress())) {
            Thread thread = new Thread(() -> {
                for (byte[] answer : new byte[][] {redirect, text("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok")}) {
                    try (Socket client = server.accept()) {
                        byte[] request = new byte[8192];
                        int length = client.getInputStream().read(request);
                        asked[0] = new String(request, 0, length, StandardCharsets.ISO_8859_1).split("\r\n")[0];
                        client.getOutputStream().write(answer);
                    } catch (IOException ignored) {
                        // the download fails
                    }
                }
            });
            thread.setDaemon(true);
            thread.start();
            assertArrayEquals(text("ok"), download("http://127.0.0.1:" + server.getLocalPort() + "/", 1024));
            assertEquals("GET /m%C3%B3j%20kot.png HTTP/1.1", asked[0]);
        }
    }

    @Test
    void followsEveryKindOfRedirect() throws Exception {
        HttpServer server = start(HttpServer.create(anyPort(), 0), (exchange, file) -> {
            String host = "http://" + exchange.getRequestHeaders().getFirst("Host");
            String next = switch (file) {
                case "/x/301" -> host + "/x/302";
                case "/x/302" -> "303?a=b";
                case "/x/303?a=b" -> "../307";
                case "/307" -> "//" + host.substring(7) + "/308";
                case "/308" -> "/picture.png";
                case "/again" -> "/again";
                case "/nowhere" -> "";
                default -> null;
            };
            if (next == null) {
                boolean found = file.equals("/picture.png");
                exchange.sendResponseHeaders(found ? 200 : 404, PICTURE.length);
                exchange.getResponseBody().write(PICTURE);
                return;
            }
            if (!next.isEmpty()) {
                exchange.getResponseHeaders().set("Location", next);
            }
            exchange.sendResponseHeaders(file.startsWith("/x/") ? Integer.parseInt(file.substring(3, 6))
                    : file.equals("/308") ? 308 : 307, 0);
            exchange.getResponseBody().write("Moved".getBytes(StandardCharsets.US_ASCII));
        });
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort();
            assertArrayEquals(PICTURE, download(url + "/x/301", 1 << 20));
            assertEquals("error.too-many-redirects", failure(url + "/again", 1 << 20));
            assertEquals("error.http", failure(url + "/nowhere", 1 << 20));
            assertEquals("error.http", failure(url + "/missing.png", 1 << 20));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void refusesPicturesBiggerThanTheLimit() throws Exception {
        HttpServer server = start(HttpServer.create(anyPort(), 0), (exchange, file) -> {
            exchange.sendResponseHeaders(200, file.equals("/pieces") ? 0 : PICTURE.length);
            exchange.getResponseBody().write(PICTURE);
        });
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort();
            for (String file : List.of("/pieces", "/known")) {
                assertArrayEquals(PICTURE, download(url + file, PICTURE.length));
                assertEquals("error.download-too-large", failure(url + file, PICTURE.length - 1));
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    void tellsWhenThereIsNoWebsite() throws Exception {
        int port;
        try (ServerSocket closed = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = closed.getLocalPort();
        }
        assertEquals("error.download-failed", failure("http://127.0.0.1:" + port + "/", 1024));
        assertEquals("error.unknown-host", failure("http://pictures.invalid/", 1024));
    }

    /** Only the certificate decides: the name in it has to be the one of the link. */
    @Test
    void takesPicturesOverHttps(@TempDir Path folder) throws Exception {
        SSLSocketFactory usual = HttpsURLConnection.getDefaultSSLSocketFactory();
        Path file = folder.resolve("keys.p12");
        Process keytool = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                "-genkeypair", "-alias", "a", "-keyalg", "RSA", "-dname", "CN=localhost", "-ext", "san=dns:localhost",
                "-storetype", "PKCS12", "-keystore", file.toString(), "-storepass", "secret")
                .redirectErrorStream(true).redirectOutput(folder.resolve("keytool.txt").toFile()).start();
        assertEquals(0, keytool.waitFor(), () -> "keytool failed");
        KeyStore keys = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(file)) {
            keys.load(in, "secret".toCharArray());
        }
        KeyManagerFactory own = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        own.init(keys, "secret".toCharArray());
        TrustManagerFactory trusted = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trusted.init(keys);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(own.getKeyManagers(), trusted.getTrustManagers(), null);

        HttpsServer https = HttpsServer.create(anyPort(), 0);
        https.setHttpsConfigurator(new HttpsConfigurator(context));
        HttpServer server = start(https, (exchange, path) -> {
            exchange.sendResponseHeaders(200, path.equals("/pieces") ? 0 : PICTURE.length);
            exchange.getResponseBody().write(PICTURE);
        });
        try {
            String port = ":" + server.getAddress().getPort();
            assertEquals("error.download-failed", failure("https://localhost" + port + "/a.png", 1 << 20),
                    "a certificate nobody trusts");
            HttpsURLConnection.setDefaultSSLSocketFactory(context.getSocketFactory());
            assertArrayEquals(PICTURE, download("https://localhost" + port + "/a.png", 1 << 20));
            assertArrayEquals(PICTURE, download("https://localhost" + port + "/pieces", 1 << 20));
            assertEquals("error.download-failed", failure("https://127.0.0.1" + port + "/a.png", 1 << 20),
                    "the certificate of another website");
        } finally {
            HttpsURLConnection.setDefaultSSLSocketFactory(usual);
            server.stop(0);
        }
    }
}
