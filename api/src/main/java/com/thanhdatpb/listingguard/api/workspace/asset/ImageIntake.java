package com.thanhdatpb.listingguard.api.workspace.asset;

import com.thanhdatpb.listingguard.api.workspace.asset.AssetModels.AssetException;
import com.thanhdatpb.listingguard.api.workspace.asset.AssetModels.Inspected;
import com.thanhdatpb.listingguard.api.workspace.asset.AssetModels.Problem;
import com.thanhdatpb.listingguard.image.ImageIoRuntime;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.Locale;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

/**
 * Accepts an image only by what it is (ADR-081 §1.4, as ADR-008): the type comes from the first bytes and from the decoder, never from the file name or the
 * Content-Type the browser sent. PNG and JPEG are read with ImageIO, the same runtime as the image checker ({@link ImageIoRuntime}, no disk cache): the header
 * is read first, the number of pixels is refused above the limit before anything is decoded, and then the image is decoded once, reduced while it is read, so
 * a file that is only dressed as an image fails here. WebP has no ImageIO reader in the JDK, so its container is parsed to the end (every chunk, the sizes, the
 * dimensions) but its pixels are not decoded. The bytes that were checked are the bytes that are stored: nothing is re-encoded. At most
 * {@code decodeConcurrency} checks run at once.
 */
public final class ImageIntake {

    private static final long WAIT_MILLIS = 2_000;
    /** The decoded copy is reduced to about this many pixels: enough to prove the data decodes, small enough to hold in memory. */
    private static final long CHECK_PIXELS = 1_000_000;

    private final long maxBytes;
    private final long maxPixels;
    private final Semaphore slots;

    public ImageIntake(long maxBytes, long maxPixels, int concurrency) {
        ImageIoRuntime.cacheDisabled();
        this.maxBytes = maxBytes;
        this.maxPixels = maxPixels;
        this.slots = new Semaphore(concurrency, true);
    }

    /** Reads at most {@code maxBytes} from the stream; one more byte is a refusal, so a huge body is never held. */
    public byte[] read(InputStream in) {
        try {
            byte[] bytes = in.readNBytes((int) Math.min(maxBytes + 1, Integer.MAX_VALUE - 8));
            if (bytes.length > maxBytes) {
                throw new AssetException(Problem.TOO_LARGE);
            }
            if (bytes.length == 0) {
                throw new AssetException(Problem.EMPTY);
            }
            return bytes;
        } catch (IOException e) {
            throw new AssetException(Problem.CORRUPT);
        }
    }

    public Inspected inspect(byte[] bytes) {
        if (bytes.length == 0) {
            throw new AssetException(Problem.EMPTY);
        }
        if (bytes.length > maxBytes) {
            throw new AssetException(Problem.TOO_LARGE);
        }
        String mime = mimeOf(bytes);
        if (mime == null) {
            throw new AssetException(Problem.UNSUPPORTED);
        }
        boolean acquired = false;
        try {
            acquired = slots.tryAcquire(WAIT_MILLIS, TimeUnit.MILLISECONDS);
            if (!acquired) {
                throw new AssetException(Problem.BUSY);
            }
            // the JPEG decoder of the JDK fills what is missing with grey and only warns, so a cut-off file must be caught by its missing end marker
            int[] size = "image/webp".equals(mime) ? WebpContainer.size(bytes) : "image/jpeg".equals(mime) && !endsLikeAJpeg(bytes) ? null : decode(bytes, mime);
            if (size == null) {
                throw new AssetException(Problem.CORRUPT);
            }
            if ((long) size[0] * size[1] > maxPixels) {
                throw new AssetException(Problem.TOO_MANY_PIXELS);
            }
            return new Inspected(mime, size[0], size[1], sha256(bytes), bytes.length);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssetException(Problem.BUSY);
        } finally {
            if (acquired) {
                slots.release();
            }
        }
    }

    /** The type the first bytes say, or null. A name or a declared type plays no part. */
    static String mimeOf(byte[] b) {
        if (b.length >= 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G' && b[4] == 0x0D && b[5] == 0x0A && b[6] == 0x1A && b[7] == 0x0A) {
            return "image/png";
        }
        if (b.length >= 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        if (b.length >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F' && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') {
            return "image/webp";
        }
        return null;
    }

    /** Whether the end-of-image marker (FF D9) is in the last bytes; a file cut short has none. */
    private static boolean endsLikeAJpeg(byte[] b) {
        for (int i = b.length - 2; i >= 0 && i >= b.length - 64; i--) {
            if ((b[i] & 0xFF) == 0xFF && (b[i + 1] & 0xFF) == 0xD9) {
                return true;
            }
        }
        return false;
    }

    /** The size in pixels of a PNG or JPEG, after one real decode. */
    private int[] decode(byte[] bytes, String mime) {
        try (ImageInputStream stream = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            if (stream == null) {
                return null;
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) {
                return null;
            }
            ImageReader reader = readers.next();
            try {
                String format = reader.getFormatName().toLowerCase(Locale.ROOT);
                boolean agrees = "image/png".equals(mime) ? format.equals("png") : format.equals("jpeg") || format.equals("jpg");
                if (!agrees) {
                    return null;
                }
                reader.setInput(stream, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width < 1 || height < 1) {
                    return null;
                }
                if ((long) width * height > maxPixels) {
                    throw new AssetException(Problem.TOO_MANY_PIXELS);
                }
                ImageReadParam param = reader.getDefaultReadParam();
                int step = (int) Math.max(1, Math.ceil(Math.sqrt((double) ((long) width * height) / CHECK_PIXELS)));
                param.setSourceSubsampling(step, step, 0, 0);
                if (reader.read(0, param) == null) {
                    return null;
                }
                return new int[] {width, height};
            } finally {
                reader.dispose();
            }
        } catch (AssetException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            // a file that is not what it says, a truncated one, a CMYK JPEG: the reason is not told (it could echo the file)
            return null;
        }
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
