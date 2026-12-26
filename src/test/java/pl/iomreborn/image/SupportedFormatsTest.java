package pl.iomreborn.image;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.spi.IIORegistry;
import javax.imageio.spi.ImageReaderSpi;
import javax.imageio.stream.ImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Only PNG, JPEG, GIF, BMP and WebP are accepted, whatever else Java or another plugin could read. */
class SupportedFormatsTest {

    private static final Set<String> SUPPORTED = Set.of("png", "jpeg", "jpg", "gif", "bmp");

    private static byte[] encode(String format) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        // The only kind of picture every format can store: black and white.
        BufferedImage image = new BufferedImage(30, 20, BufferedImage.TYPE_BYTE_BINARY);
        assertTrue(ImageIO.write(image, format, out), "cannot write " + format);
        return out.toByteArray();
    }

    private static void isRefused(String what, byte[] data) {
        RenderException refused = assertThrows(RenderException.class,
                () -> ImageDecoder.decode(data, (width, height) -> { }), what);
        assertEquals("error.not-an-image", refused.getKey(), what);
    }

    private static void isAccepted(String what, byte[] data) throws RenderException {
        BufferedImage image = ImageDecoder.decode(data, (width, height) -> { });
        assertEquals(30, image.getWidth(), what);
        assertEquals(20, image.getHeight(), what);
    }

    @Test
    void everyOtherFormatOfJavaIsRefused() throws Exception {
        Set<String> refused = new TreeSet<>();
        for (String name : ImageIO.getWriterFormatNames()) {
            String format = name.toLowerCase(Locale.ROOT);
            if (SUPPORTED.contains(format)) {
                isAccepted(format, encode(format));
                continue;
            }
            byte[] data = encode(format);
            assertTrue(ImageIO.getImageReaders(ImageIO.createImageInputStream(new ByteArrayInputStream(data)))
                    .hasNext(), "Java itself can read " + format);
            isRefused(format, data);
            refused.add(format);
        }
        assertTrue(refused.containsAll(List.of("tiff", "wbmp")), refused.toString());
    }

    @Test
    void filesThatAreNoPicturesAreRefused() {
        for (String text : List.of("<svg xmlns=\"http://www.w3.org/2000/svg\"/>", "%PDF-1.7 not a picture",
                "\0\0\0\u001cftypavif\0\0\0\0")) {
            isRefused(text, text.getBytes(StandardCharsets.ISO_8859_1));
        }
    }

    /** Readers are shared by the whole server: one added by another plugin may even come before those of Java. */
    @Test
    void aFormatAddedByAnotherPluginIsRefusedAndDoesNotGetInTheWay() throws Exception {
        IIORegistry registry = IIORegistry.getDefaultInstance();
        ForeignFormat foreign = new ForeignFormat();
        registry.registerServiceProvider(foreign, ImageReaderSpi.class);
        try {
            Iterator<ImageReaderSpi> others = registry.getServiceProviders(ImageReaderSpi.class, false);
            while (others.hasNext()) {
                ImageReaderSpi other = others.next();
                if (other != foreign) {
                    registry.setOrdering(ImageReaderSpi.class, foreign, other);
                }
            }
            byte[] png = encode("png");
            assertEquals("foreign", ImageIO.getImageReaders(ImageIO.createImageInputStream(
                    new ByteArrayInputStream(png))).next().getFormatName(), "it comes first");

            isRefused("foreign", "FOREIGN PICTURE".getBytes(StandardCharsets.US_ASCII));
            for (String format : SUPPORTED) {
                isAccepted(format, encode(format));
            }
        } finally {
            registry.deregisterServiceProvider(foreign, ImageReaderSpi.class);
        }
    }

    @Test
    void theMessageNamesTheSupportedFormatsInEveryLanguage() throws Exception {
        for (String language : List.of("en_US", "pl_PL", "de_DE", "es_ES", "fr_FR", "pt_BR", "ru_RU")) {
            try (InputStream in = SupportedFormatsTest.class.getResourceAsStream("/lang/" + language + ".yml")) {
                String message = YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8))
                        .getString("error.not-an-image", "");
                for (String format : List.of("PNG", "JPEG", "GIF", "BMP", "WebP")) {
                    assertTrue(message.contains(format), language + ": " + message);
                }
            }
        }
    }

    /** Claims to understand every file. */
    private static final class ForeignFormat extends ImageReaderSpi {

        ForeignFormat() {
            super("another plugin", "1", new String[] {"foreign"}, null, null, ImageReader.class.getName(),
                    new Class<?>[] {ImageInputStream.class}, null, false, null, null, null, null, false, null, null,
                    null, null);
        }

        @Override
        public boolean canDecodeInput(Object source) {
            return true;
        }

        @Override
        public ImageReader createReaderInstance(Object extension) {
            return new ImageReader(this) {
                @Override
                public int getNumImages(boolean allowSearch) {
                    return 1;
                }

                @Override
                public int getWidth(int index) {
                    return 1;
                }

                @Override
                public int getHeight(int index) {
                    return 1;
                }

                @Override
                public Iterator<ImageTypeSpecifier> getImageTypes(int index) {
                    return Collections.emptyIterator();
                }

                @Override
                public IIOMetadata getStreamMetadata() {
                    return null;
                }

                @Override
                public IIOMetadata getImageMetadata(int index) {
                    return null;
                }

                @Override
                public BufferedImage read(int index, ImageReadParam param) {
                    return new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
                }
            };
        }

        @Override
        public String getDescription(Locale locale) {
            return "a format of another plugin";
        }
    }
}
