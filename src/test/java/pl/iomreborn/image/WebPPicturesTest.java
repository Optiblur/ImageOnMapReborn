package pl.iomreborn.image;

import com.twelvemonkeys.imageio.plugins.webp.WebPImageReaderSpi;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Ordinary WebP pictures of every kind must pass the check of the sizes inside the file, and look as they should. The
 * samples in {@code src/test/resources/webp/} were drawn by {@link #drawn} and encoded by a web browser (Chromium).
 */
class WebPPicturesTest {

    private static final int WIDTH = 96;
    private static final int HEIGHT = 64;

    private static byte[] sample(String name) throws IOException {
        try (InputStream in = WebPPicturesTest.class.getResourceAsStream("/webp/" + name + ".webp")) {
            return in.readAllBytes();
        }
    }

    /** The color the browser was told to draw at a point. The transparent samples have an empty and a pale strip. */
    private static int drawn(int x, int y, boolean transparent) {
        int alpha = !transparent || x >= 48 ? 255 : x < 32 ? 0 : 128;
        int blue = ((x >> 4) + (y >> 4)) % 2 != 0 ? 200 : 40;
        return alpha << 24 | x * 2 << 16 | y * 3 << 8 | blue;
    }

    /** What the reader makes of a file when nothing is checked, as before the check was added. */
    private static BufferedImage unchecked(byte[] data) throws IOException {
        ImageReader reader = new WebPImageReaderSpi().createReaderInstance(null);
        reader.setInput(new MemoryCacheImageInputStream(new ByteArrayInputStream(data)), true, true);
        return ImageProcessing.toArgb(reader.read(0));
    }

    private static int[] pixels(BufferedImage image) {
        return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
    }

    /**
     * @param tolerance how far the colors may be from the drawing on average (0-255), as lossy files change them
     * @param sizes     the sizes that have to be checked: of the pictures inside the file, then of the whole
     */
    private static void isShownAsDrawn(String name, boolean transparent, double tolerance, String... sizes)
            throws Exception {
        byte[] data = sample(name);
        List<String> checked = new ArrayList<>();
        BufferedImage image = ImageDecoder.decode(data, (width, height) -> checked.add(width + "x" + height));

        assertEquals(List.of(sizes), checked);
        assertEquals(WIDTH, image.getWidth());
        assertEquals(HEIGHT, image.getHeight());
        assertArrayEquals(pixels(unchecked(data)), pixels(image), "exactly the same picture as without the check");

        long difference = 0;
        int opaque = 0;
        for (int y = 0; y < HEIGHT; y++) {
            for (int x = 0; x < WIDTH; x++) {
                int expected = drawn(x, y, transparent);
                int actual = image.getRGB(x, y);
                assertEquals(expected >>> 24, actual >>> 24, "transparency at " + x + ", " + y);
                if (expected >>> 24 == 255) {
                    opaque++;
                    for (int shift = 0; shift < 24; shift += 8) {
                        difference += Math.abs((expected >> shift & 0xFF) - (actual >> shift & 0xFF));
                    }
                }
            }
        }
        double average = difference / (3.0 * opaque);
        assertTrue(average <= tolerance, name + ": colors are off by " + average + " on average");
    }

    @Test
    void lossy() throws Exception {
        isShownAsDrawn("lossy", false, 6, "96x64", "96x64");
    }

    @Test
    void lossless() throws Exception {
        isShownAsDrawn("lossless", false, 0, "96x64");
    }

    @Test
    void lossyAndTransparent() throws Exception {
        isShownAsDrawn("lossy-transparent", true, 6, "96x64", "96x64");
    }

    @Test
    void losslessAndTransparent() throws Exception {
        isShownAsDrawn("lossless-transparent", true, 0, "96x64");
    }

    /** Two frames, the second one only changes a part of the picture. The first one is used, as always. */
    @Test
    void animated() throws Exception {
        isShownAsDrawn("animated", false, 6, "96x64", "32x32", "96x64");
    }

    /**
     * The same files, but the picture inside claims to be 16383 x 16383 px. The reader does not look at the start
     * code in front of that size, so a file with a wrong one must not get around the check.
     */
    @Test
    void aHugePictureInsideIsFoundInEveryKindOfFile() throws Exception {
        for (String name : List.of("lossy", "lossy-transparent", "animated")) {
            for (boolean wrongStartCode : new boolean[] {false, true}) {
                byte[] data = sample(name);
                int part = new String(data, StandardCharsets.ISO_8859_1).indexOf("VP8 ");
                ByteBuffer file = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
                file.putShort(part + 14, (short) 16383).putShort(part + 16, (short) 16383);
                if (wrongStartCode) {
                    data[part + 11] = 0;
                }
                RenderException refused = assertThrows(RenderException.class,
                        () -> ImageDecoder.decode(data, (width, height) -> {
                            if (width > WIDTH || height > HEIGHT) {
                                throw new RenderException("error.image-too-big", width, height);
                            }
                        }), name);
                assertEquals("error.image-too-big", refused.getKey(), name);
                assertArrayEquals(new Object[] {16383, 16383}, refused.getArgs(), name);
            }
        }
    }
}
