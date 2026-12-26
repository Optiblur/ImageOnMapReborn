package pl.iomreborn.image;

import java.io.IOException;
import java.net.InetAddress;
import java.net.MalformedURLException;
import java.net.Socket;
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
        return parseUrl(null, raw);
    }

    /** The same for the target of a redirect, which may leave out what it has in common with {@code from}. */
    private static URL parseUrl(URL from, String raw) throws RenderException {
        // A line break would end the line of the request the link is in, and start another one.
        if (raw.chars().anyMatch(Character::isISOControl)) {
            throw new RenderException("error.invalid-url");
        }
        URL url;
        try {
            url = new URL(from, raw.trim());
        } catch (MalformedURLException ex) {
            throw new RenderException("error.invalid-url");
        }
        String protocol = url.getProtocol().toLowerCase(Locale.ROOT);
        if (!protocol.equals("http") && !protocol.equals("https")) {
            throw new RenderException("error.unsupported-protocol");
        }
        if (url.getHost() == null || url.getHost().isEmpty() || url.getPort() > 65535) {
            throw new RenderException("error.invalid-url");
        }
        return url;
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
        WebConnection.Allowance allowance =
                new WebConnection.Allowance(request.maxBytes() + request.maxBytes() / 16 + 1024 * 1024);
        for (int redirects = 0; ; redirects++) {
            InetAddress address = addressOf(url.getHost(), request.blockPrivateAddresses());
            int timeout = deadline.timeout(request.timeoutMillis());
            try (Socket socket = deadline.watch(new Socket())) {
                WebConnection website = new WebConnection(socket, url, address, timeout, request.userAgent(),
                        "image/webp,image/png,image/jpeg,image/gif,image/bmp,image/*;q=0.8,*/*;q=0.5", allowance);
                int code = website.status();
                if (code >= 300 && code < 400) {
                    String location = website.header("Location");
                    if (location == null || location.isBlank()) {
                        throw new RenderException("error.http", code, website.reason());
                    }
                    if (redirects >= MAX_REDIRECTS) {
                        throw new RenderException("error.too-many-redirects");
                    }
                    url = parseUrl(url, location);
                    checkWhitelist(url, request);
                    continue;
                }
                if (code / 100 != 2) {
                    throw new RenderException("error.http", code, website.reason());
                }
                return website.file(request.maxBytes());
            } catch (WebConnection.TooLargeException ex) {
                throw new RenderException("error.download-too-large", request.maxBytes() / (1024 * 1024));
            } catch (SocketTimeoutException ex) {
                throw new RenderException("error.timeout");
            } catch (IOException ex) {
                if (deadline.passed()) {
                    throw new RenderException("error.timeout");
                }
                throw new RenderException("error.download-failed", describe(ex));
            }
        }
    }

    /** Time limit of a whole download: once the time is up, a watchdog thread closes the connection. */
    private static final class Deadline implements AutoCloseable {

        /** How often the watchdog closes the connection again, in case a new one was opened a moment later. */
        private static final long RETRY_MILLIS = 100;

        private final long end;
        private final Thread watchdog;
        private volatile Socket open;

        Deadline(long millis) {
            end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis);
            watchdog = new Thread(this::closeInTime, "ImageOnMapReborn-download-timeout");
            watchdog.setDaemon(true);
            watchdog.start();
        }

        boolean passed() {
            return System.nanoTime() - end >= 0;
        }

        /** Connect and read timeout of the next connection: {@code limit}, or less when the deadline is closer. */
        int timeout(int limit) throws RenderException {
            long left = TimeUnit.NANOSECONDS.toMillis(end - System.nanoTime());
            if (left <= 0) {
                throw new RenderException("error.timeout");
            }
            return (int) Math.min(limit, left);
        }

        /** From now on, this is the connection to close. */
        Socket watch(Socket socket) {
            open = socket;
            return socket;
        }

        private void closeInTime() {
            try {
                long left;
                while ((left = end - System.nanoTime()) > 0) {
                    TimeUnit.NANOSECONDS.sleep(left);
                }
                while (true) {
                    close(open);
                    Thread.sleep(RETRY_MILLIS);
                }
            } catch (InterruptedException ended) {
                // the download is over
            }
        }

        private static void close(Socket socket) {
            try {
                if (socket != null) {
                    socket.close();
                }
            } catch (IOException ignored) {
                // tried again soon
            }
        }

        @Override
        public void close() {
            watchdog.interrupt();
        }
    }

    /** Looks up the address of a website once, so the one that is checked is the one that is used. */
    private static InetAddress addressOf(String host, boolean blockPrivate) throws RenderException {
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (UnknownHostException ex) {
            throw new RenderException("error.unknown-host", host);
        }
        for (InetAddress address : addresses) {
            if (blockPrivate && isPrivateAddress(address)) {
                throw new RenderException("error.private-address");
            }
        }
        return addresses[0];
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
}
