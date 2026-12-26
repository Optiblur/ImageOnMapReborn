package pl.iomreborn.image;

import com.twelvemonkeys.imageio.plugins.webp.WebPImageReaderSpi;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Iterator;
import java.util.Locale;
import java.util.Set;

/**
 * Decodes downloaded bytes into an image. PNG, JPEG, GIF (first frame) and BMP use the JDK readers,
 * WebP uses the bundled TwelveMonkeys reader (never registered globally, so other plugins are not affected).
 * The image size is checked before the pixels are decoded.
 */
public final class ImageDecoder {

    @FunctionalInterface
    public interface SizeCheck {
        void check(int width, int height) throws RenderException;
    }

    /**
     * Formats accepted besides WebP. The JDK reads others too, and other plugins may add more to it, but nobody made
     * sure that those are safe: a TIFF of a few bytes can make it reserve gigabytes of memory.
     */
    private static final Set<String> FORMATS = Set.of("png", "jpeg", "jpg", "gif", "bmp");
    /**
     * A JPEG can be sent in several scans, each making it a bit sharper, and each takes time for every pixel. Ordinary
     * files have at most 14; of a file with thousands only the first ones are used.
     */
    static final int MAX_SCANS = 30;
    /** Types of the parts of a WebP: "VP8X", "VP8 ", "ANMF" and "ICCP", read as little-endian numbers. */
    private static final int WEBP_EXTENDED = 0x58385056;
    private static final int WEBP_PICTURE = 0x20385056;
    private static final int WEBP_FRAME = 0x464D4E41;
    private static final int WEBP_PROFILE = 0x50434349;

    private ImageDecoder() {
    }

    public static BufferedImage decode(byte[] data, SizeCheck sizeCheck) throws RenderException {
        if (data == null || data.length < 8) {
            throw new RenderException("error.not-an-image");
        }
        try {
            if (isWebP(data)) {
                ByteBuffer file = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
                if (data.length >= 20 && file.getInt(12) == WEBP_EXTENDED) {
                    if (hasImpossibleProfile(file)) {
                        throw new RenderException("error.not-an-image");
                    }
                    checkPicturesInWebP(file, 20 + (file.getInt(16) & 0xFFFFFFFFL), data.length, false, sizeCheck);
                }
                ImageReader reader = new WebPImageReaderSpi().createReaderInstance(null);
                try {
                    return read(reader, data, sizeCheck);
                } catch (IOException | RuntimeException ex) {
                    throw new RenderException("error.damaged-image");
                }
            }
            if (GifDecoder.isGif(data)) {
                data = GifDecoder.withoutTexts(data);
            }
            if (isWrapperBmp(data)) {
                throw new RenderException("error.not-an-image");
            }
            try (ImageInputStream probe = new MemoryCacheImageInputStream(new ByteArrayInputStream(data))) {
                Iterator<ImageReader> readers = ImageIO.getImageReaders(probe);
                while (readers.hasNext()) {
                    ImageReader reader = readers.next();
                    if (FORMATS.contains(reader.getFormatName().toLowerCase(Locale.ROOT))) {
                        return read(reader, data, sizeCheck);
                    }
                }
                throw new RenderException("error.not-an-image");
            }
        } catch (RenderException ex) {
            throw ex;
        } catch (IOException | RuntimeException ex) {
            throw new RenderException("error.not-an-image");
        }
    }

    private static BufferedImage read(ImageReader reader, byte[] data, SizeCheck sizeCheck)
            throws IOException, RenderException {
        try (ImageInputStream input = new MemoryCacheImageInputStream(new ByteArrayInputStream(data))) {
            reader.setInput(input, true, true);
            int width = reader.getWidth(0);
            int height = reader.getHeight(0);
            if (width <= 0 || height <= 0) {
                throw new RenderException("error.not-an-image");
            }
            sizeCheck.check(width, height);
            ImageReadParam param = reader.getDefaultReadParam();
            param.setSourceProgressivePasses(0, MAX_SCANS);
            BufferedImage image = reader.read(0, param);
            if (image == null) {
                throw new RenderException("error.not-an-image");
            }
            return ImageProcessing.toArgb(image);
        } finally {
            reader.dispose();
        }
    }

    /**
     * A picture inside a WebP has a size of its own, and the reader makes room for that one even if the header of the
     * file claims a smaller size. So it has to pass the same check. This goes through the parts of the file exactly
     * like the reader: a type and a length (4 bytes each), then the data, filled up to an even length.
     */
    private static void checkPicturesInWebP(ByteBuffer file, long from, long to, boolean inFrame, SizeCheck sizeCheck)
            throws RenderException {
        for (long part = from; part < to && part + 18 <= file.limit(); ) {
            int at = (int) part;
            int type = file.getInt(at);
            long length = file.getInt(at + 4) & 0xFFFFFFFFL;
            if (type == WEBP_PICTURE) {
                sizeCheck.check(file.getShort(at + 14) & 0x3FFF, file.getShort(at + 16) & 0x3FFF);
            } else if (type == WEBP_FRAME && !inFrame) {
                // 16 bytes about the frame, then parts of its own.
                checkPicturesInWebP(file, part + 24, part + 8 + length, true, sizeCheck);
            }
            part += 8 + length + (length & 1);
        }
    }

    /**
     * True when the color profile of a WebP claims to be longer than the whole file: the reader makes room for that
     * length before it looks whether so much is there. Like the reader, this takes the first profile after the header,
     * whatever comes before it.
     */
    private static boolean hasImpossibleProfile(ByteBuffer file) {
        for (long part = 30; part + 12 <= file.limit(); ) {
            int at = (int) part;
            if (file.getInt(at) == WEBP_PROFILE) {
                // The profile starts with its own length, written the other way round than the rest of a WebP.
                return Integer.reverseBytes(file.getInt(at + 8)) > file.limit();
            }
            long length = file.getInt(at + 4) & 0xFFFFFFFFL;
            part += 8 + length + (length & 1);
        }
        return false;
    }

    /**
     * A BMP that only wraps a JPEG (compression 4) or a PNG (5), which is meant for printers. The JDK makes room for
     * whatever length and size the wrapped picture claims.
     */
    private static boolean isWrapperBmp(byte[] data) {
        if (data.length < 34 || data[0] != 'B' || data[1] != 'M') {
            return false;
        }
        ByteBuffer header = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        int compression = header.getInt(30);
        return header.getInt(14) >= 40 && (compression == 4 || compression == 5);
    }

    /**
     * Whether a picture may be a photo saved as WebP, which takes far more memory to read than others. The name of the
     * first part of the file tells: with "VP8L" it is a WebP without loss, "VP8 " is a photo and "VP8X" can be both.
     */
    static boolean mayBeWebPPhoto(byte[] data) {
        return isWebP(data) && data.length > 15 && data[15] != 'L';
    }

    static boolean isWebP(byte[] data) {
        return data.length >= 12
                && data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F'
                && data[8] == 'W' && data[9] == 'E' && data[10] == 'B' && data[11] == 'P';
    }
}
