package org.openkaryon.karyoforge.notebook.editor;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Base64;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

/** Decode on the preview worker after inspecting dimensions; retained pixels have an aggregate owner budget. */
final class NotebookOutputImage {
    record Embedded(String uri, long pixels, long sourcePixels) {}
    private record Decoded(BufferedImage image, long sourcePixels) {}

    static final int MAX_ENCODED = 4 * 1024 * 1024;
    private static final long MAX_PREVIEW_PIXELS = 2L * 1024 * 1024;

    static BufferedImage prepare(String encoded, String format) throws Exception {
        return decode(encoded, MAX_PREVIEW_PIXELS, 16L * 1024 * 1024, format).image();
    }

    /** Only inline PNG/JPEG, decoded under budgets and rewritten as a bounded PNG before SVG sees it. */
    static Embedded embedded(String uri, long pixels, long sourcePixels) throws Exception {
        if (uri.length() > 1_000_000 || pixels < 1 || sourcePixels < 1)
            throw new IllegalArgumentException("Embedded SVG image limit");
        String format, encoded;
        if (uri.regionMatches(true, 0, "data:image/png;base64,", 0, 22)) {
            format = "png"; encoded = uri.substring(22);
        } else if (uri.regionMatches(true, 0, "data:image/jpeg;base64,", 0, 23)) {
            format = "jpeg"; encoded = uri.substring(23);
        } else throw new IllegalArgumentException("Only inline PNG/JPEG SVG images are supported");
        var decoded = decode(encoded, Math.min(250_000, pixels), sourcePixels, format);
        var image = decoded.image();
        try {
            var bytes = new ByteArrayOutputStream();
            if (!ImageIO.write(image, "PNG", bytes)) throw new IllegalArgumentException("PNG writer unavailable");
            // A decoded thumbnail is bounded even when the source has extreme compression.
            String safe = "data:image/png;base64," + Base64.getEncoder().encodeToString(bytes.toByteArray());
            if (safe.length() > 1_000_000) throw new IllegalArgumentException("Embedded SVG PNG size limit");
            return new Embedded(safe, (long) image.getWidth() * image.getHeight(), decoded.sourcePixels());
        } finally { image.flush(); }
    }

    private static Decoded decode(String encoded, long budget, long sourceBudget, String format) throws Exception {
        if (encoded.length() > MAX_ENCODED || budget < 1 || sourceBudget < 1)
            throw new IllegalArgumentException("Image preview limit");
        byte[] bytes = Base64.getDecoder().decode(encoded.replaceAll("\\s", ""));
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new IllegalArgumentException("Unsupported image");
            var reader = readers.next();
            try {
                if (!(format.equals("png") || format.equals("jpeg")) || !format.equalsIgnoreCase(reader.getFormatName()))
                    throw new IllegalArgumentException("Image MIME/format mismatch");
                reader.setInput(input, true, true);
                int w = reader.getWidth(0), h = reader.getHeight(0);
                long sourcePixels = (long) w * h;
                if (w < 1 || h < 1 || sourcePixels > Math.min(64_000_000, sourceBudget))
                    throw new IllegalArgumentException("Image dimension limit");
                int sample = (int) Math.max(Math.ceil((double) Math.max(w, h) / budget),
                        Math.ceil(Math.sqrt((double) sourcePixels / budget)));
                while ((long) ((w + sample - 1) / sample) * ((h + sample - 1) / sample) > budget) sample++;
                var parameters = reader.getDefaultReadParam();
                parameters.setSourceSubsampling(sample, sample, 0, 0);
                var image = reader.read(0, parameters);
                if (image == null || (long) image.getWidth() * image.getHeight() > budget) {
                    if (image != null) image.flush();
                    throw new IllegalArgumentException("Decoded image pixel limit");
                }
                return new Decoded(image, sourcePixels);
            } finally { reader.dispose(); }
        }
    }
}
