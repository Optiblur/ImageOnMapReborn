package pl.iomreborn.image;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.MalformedURLException;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Downloads images over HTTP(S) with size and time limits, manual redirect handling and an optional
 * private-network guard.
 */
public final class ImageDownloader {

    private static final int MAX_REDIRECTS = 5;
    /** A whole download, redirects included, may take this many times the connect/read timeout. */
    static final int TOTAL_TIME_FACTOR = 3;
    private static final Pattern IMGUR_PAGE = Pattern.compile("^/([A-Za-z0-9]{5,10})/?$");

    /**
     * Everything a download needs, captured on the main thread. {@code timeoutMillis} limits connecting and every
     * read; the whole download is stopped once it took three times as long ({@link #TOTAL_TIME_FACTOR}).
     */
    public record Request(String url, int timeoutMillis, long maxBytes, boolean blockPrivateAddresses,
                          String userAgent, List<String> whitelist, boolean enforceWhitelist) {
    }

    private ImageDownloader() {
    }

    /** Parses and checks a URL the way commands do before starting a download. */
    public static URL parseUrl(String raw) throws RenderException {
        URL url;
        try {
            url = new URL(raw.trim());
        } catch (MalformedURLException ex) {
            throw new RenderException("error.invalid-url");
        }
        checkProtocol(url);
        if (url.getHost() == null || url.getHost().isEmpty()) {
            throw new RenderException("error.invalid-url");
        }
        return url;
    }

    private static void checkProtocol(URL url) throws RenderException {
        String protocol = url.getProtocol().toLowerCase(Locale.ROOT);
        if (!protocol.equals("http") && !protocol.equals("https")) {
            throw new RenderException("error.unsupported-protocol");
        }
    }

    public static boolean isWhitelisted(String host, List<String> whitelist) {
        if (whitelist.isEmpty()) {
            return true;
        }
        String h = host.toLowerCase(Locale.ROOT);
        for (String entry : whitelist) {
            String allowed = entry.trim().toLowerCase(Locale.ROOT)
                    .replaceFirst("^https?://", "")
                    .replaceFirst("[/:].*$", "");
            if (allowed.isEmpty()) {
                continue;
            }
            if (allowed.startsWith("*.")) {
                String suffix = allowed.substring(1);
                if (h.endsWith(suffix) || h.equals(suffix.substring(1))) {
                    return true;
                }
            } else if (h.equals(allowed)) {
                return true;
            }
        }
        return false;
    }

    /** Turns imgur.com page links into direct image links, like ImageOnMap did. */
    static URL rewriteImgur(URL url) throws RenderException {
        String host = url.getHost().toLowerCase(Locale.ROOT);
        if (!host.equals("imgur.com") && !host.equals("www.imgur.com") && !host.equals("m.imgur.com")) {
            return url;
        }
        String path = url.getPath();
        if (path.startsWith("/gallery/") || path.startsWith("/a/") || path.startsWith("/t/")) {
            throw new RenderException("error.imgur-gallery");
        }
        Matcher matcher = IMGUR_PAGE.matcher(path);
        if (!matcher.matches()) {
            return url;
        }
        try {
            return new URL("https://i.imgur.com/" + matcher.group(1) + ".png");
        } catch (MalformedURLException ex) {
            return url;
        }
    }

    public static byte[] download(Request request) throws RenderException {
        URL url = rewriteImgur(parseUrl(request.url()));
        checkWhitelist(url, request);

        try (Deadline deadline = new Deadline((long) request.timeoutMillis() * TOTAL_TIME_FACTOR)) {
            return fetch(url, request, deadline);
        }
    }

    /**
     * Refuses websites missing from {@code images-hostnames-whitelist} when the list applies. Checked for the link
     * and for every redirect, before connecting, so an allowed website cannot send the download elsewhere.
     */
    private static void checkWhitelist(URL url, Request request) throws RenderException {
        if (request.enforceWhitelist() && !isWhitelisted(url.getHost(), request.whitelist())) {
            throw new RenderException("error.untrusted-host");
        }
    }

    private static byte[] fetch(URL url, Request request, Deadline deadline) throws RenderException {
        for (int redirects = 0; ; redirects++) {
            if (request.blockPrivateAddresses()) {
                checkPublicHost(url.getHost());
            }
            int timeout = deadline.timeout(request.timeoutMillis());
            HttpURLConnection connection = null;
            try {
                connection = (HttpURLConnection) url.openConnection();
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(timeout);
                connection.setReadTimeout(timeout);
                connection.setRequestProperty("User-Agent", request.userAgent());
                connection.setRequestProperty("Accept",
                        "image/webp,image/png,image/jpeg,image/gif,image/bmp,image/*;q=0.8,*/*;q=0.5");

                int code = deadline.responseCode(connection);
                if (code >= 300 && code < 400) {
                    String location = connection.getHeaderField("Location");
                    if (location == null || location.isBlank()) {
                        throw new RenderException("error.http", code, nullToEmpty(connection.getResponseMessage()));
                    }
                    if (redirects >= MAX_REDIRECTS) {
                        throw new RenderException("error.too-many-redirects");
                    }
                    try {
                        url = new URL(url, location.trim());
                    } catch (MalformedURLException ex) {
                        throw new RenderException("error.invalid-url");
                    }
                    checkProtocol(url);
                    checkWhitelist(url, request);
                    continue;
                }
                if (code / 100 != 2) {
                    throw new RenderException("error.http", code, nullToEmpty(connection.getResponseMessage()));
                }
                long length = connection.getContentLengthLong();
                if (length > request.maxBytes()) {
                    throw new RenderException("error.download-too-large", request.maxBytes() / (1024 * 1024));
                }
                try (InputStream in = connection.getInputStream()) {
                    return readLimited(in, request.maxBytes(), deadline);
                }
            } catch (SocketTimeoutException ex) {
                throw new RenderException("error.timeout");
            } catch (UnknownHostException ex) {
                throw new RenderException("error.unknown-host", url.getHost());
            } catch (IOException ex) {
                if (deadline.passed()) {
                    throw new RenderException("error.timeout");
                }
                throw new RenderException("error.download-failed", describe(ex));
            } catch (ClassCastException ex) {
                throw new RenderException("error.unsupported-protocol");
            } finally {
                if (connection != null) {
                    deadline.disconnect(connection);
                }
            }
        }
    }

    private static byte[] readLimited(InputStream in, long maxBytes, Deadline deadline)
            throws IOException, RenderException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(64 * 1024);
        byte[] buffer = new byte[16 * 1024];
        long total = 0;
        while (true) {
            int read = in.read(buffer);
            // A read returns as soon as some data came in, so a server sending a little at a time is stopped here.
            deadline.check();
            if (read == -1) {
                return out.toByteArray();
            }
            total += read;
            if (total > maxBytes) {
                throw new RenderException("error.download-too-large", maxBytes / (1024 * 1024));
            }
            out.write(buffer, 0, read);
        }
    }

    /**
     * Time limit of a whole download. While the body is read, every read returns as soon as some data comes in,
     * so {@link #check()} stops a server that sends one byte at a time. While a connection waits for the response
     * headers nothing returns until they are complete (each byte restarts the read timeout), so a watchdog thread
     * closes the connection once the time is up.
     */
    private static final class Deadline implements AutoCloseable {

        /** How often the watchdog tries again to close the waiting connection, once the time is up. */
        private static final long RETRY_MILLIS = 100;

        private final long end;
        private final Thread watchdog;
        /** The connection waiting for its response headers, if any. */
        private volatile HttpURLConnection waiting;

        Deadline(long millis) {
            end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis);
            watchdog = new Thread(this::watch, "ImageOnMapReborn-download-timeout");
            watchdog.setDaemon(true);
            watchdog.start();
        }

        boolean passed() {
            return System.nanoTime() - end >= 0;
        }

        void check() throws RenderException {
            if (passed()) {
                throw new RenderException("error.timeout");
            }
        }

        /** Connect and read timeout of the next connection: {@code limit}, or less when the deadline is closer. */
        int timeout(int limit) throws RenderException {
            long left = TimeUnit.NANOSECONDS.toMillis(end - System.nanoTime());
            if (left <= 0) {
                throw new RenderException("error.timeout");
            }
            return (int) Math.min(limit, left);
        }

        /** Sends the request and waits for the response headers, watched by the watchdog. */
        int responseCode(HttpURLConnection connection) throws IOException {
            waiting = connection;
            try {
                return connection.getResponseCode();
            } finally {
                waiting = null;
            }
        }

        /** Closes a connection; the watchdog and the download never do it at the same time. */
        synchronized void disconnect(HttpURLConnection connection) {
            connection.disconnect();
        }

        private void watch() {
            try {
                long left;
                while ((left = end - System.nanoTime()) > 0) {
                    TimeUnit.NANOSECONDS.sleep(left);
                }
                // A connection may start waiting a moment later: keep trying until the download gives up.
                while (true) {
                    HttpURLConnection connection = waiting;
                    if (connection != null) {
                        try {
                            disconnect(connection);
                        } catch (RuntimeException ignored) {
                            // the download is closing it too
                        }
                    }
                    Thread.sleep(RETRY_MILLIS);
                }
            } catch (InterruptedException ended) {
                // the download is over
            }
        }

        @Override
        public void close() {
            watchdog.interrupt();
        }
    }

    private static void checkPublicHost(String host) throws RenderException {
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (UnknownHostException ex) {
            throw new RenderException("error.unknown-host", host);
        }
        for (InetAddress address : addresses) {
            if (isPrivateAddress(address)) {
                throw new RenderException("error.private-address");
            }
        }
    }

    /** Loopback, LAN, link-local, carrier-grade NAT, unique-local IPv6, multicast and reserved ranges. */
    public static boolean isPrivateAddress(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) {
            return true;
        }
        byte[] bytes = address.getAddress();
        if (bytes.length == 4) {
            int first = bytes[0] & 0xFF;
            int second = bytes[1] & 0xFF;
            return first == 0
                    || (first == 100 && (second & 0xC0) == 64)
                    || (first == 198 && (second == 18 || second == 19))
                    || first >= 224;
        }
        return bytes.length == 16 && (bytes[0] & 0xFE) == 0xFC;
    }

    private static String describe(IOException ex) {
        String message = ex.getMessage();
        return message == null || message.isBlank() ? ex.getClass().getSimpleName() : message;
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
