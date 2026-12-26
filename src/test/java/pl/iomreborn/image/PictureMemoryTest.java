package pl.iomreborn.image;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Which pictures a server has enough memory for. */
class PictureMemoryTest {

    private static final long GB = 1L << 30;

    private static boolean isMade(long serverMemory, boolean webPPhoto, int width, int height) {
        return RenderService.memoryNeeded(webPPhoto, width, height) <= RenderService.memoryForOnePicture(serverMemory);
    }

    @Test
    void picturesUpTo4kAreMadeOnEveryServer() {
        for (long memory : new long[] {GB / 4, GB / 2, GB, 2 * GB, 16 * GB}) {
            for (int[] size : new int[][] {{3840, 2160}, {2160, 3840}, {4096, 2160}, {4096, 2304}, {1, 1}}) {
                assertTrue(isMade(memory, true, size[0], size[1]), size[0] + " x " + size[1] + ", WebP");
                assertTrue(isMade(memory, false, size[0], size[1]), size[0] + " x " + size[1]);
            }
        }
    }

    /** Except WebP photos, whatever the default max-image-pixels (4000 x 4000 px) allows is made on every server. */
    @Test
    void otherFormatsAreMadeUpToTheDefaultLimit() {
        assertTrue(isMade(GB / 4, false, 4000, 4000));
        assertFalse(isMade(GB, true, 4000, 4000));
        assertTrue(isMade(2 * GB, true, 4000, 4000));
    }

    @Test
    void aPictureLeavesThreeQuartersOfTheMemoryToTheServer() {
        for (int gigabytes = 1; gigabytes <= 16; gigabytes++) {
            assertEquals(gigabytes * GB / 4, RenderService.memoryForOnePicture(gigabytes * GB));
        }
    }

    @Test
    void knowsWebPPhotosByTheFirstPartOfTheFile() {
        assertTrue(ImageDecoder.mayBeWebPPhoto(file("RIFF....WEBPVP8 ........")));
        assertTrue(ImageDecoder.mayBeWebPPhoto(file("RIFF....WEBPVP8X........")));
        assertFalse(ImageDecoder.mayBeWebPPhoto(file("RIFF....WEBPVP8L........")));
        assertFalse(ImageDecoder.mayBeWebPPhoto(file("RIFF....WEBP")));
        assertFalse(ImageDecoder.mayBeWebPPhoto(file("GIF89a..................")));
    }

    private static byte[] file(String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }
}
