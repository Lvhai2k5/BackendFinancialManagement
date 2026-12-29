package ute.fit.financemanagement.service.impl;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

/** Small, dependency-free contrast and scale pass for supported desktop image codecs. */
final class ReceiptImagePreprocessor {
    private static final long MAX_PIXELS = 24_000_000L;
    private static final long MAX_OUTPUT_PIXELS = 10_000_000L;
    private static final int MAX_OUTPUT_EDGE = 3_000;

    private ReceiptImagePreprocessor() { }

    static byte[] preprocess(byte[] imageBytes) {
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(imageBytes))) {
            if (input == null) return imageBytes;
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) return imageBytes; // e.g. WebP without an ImageIO plugin
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                long pixels = (long) width * height;
                if (width <= 0 || height <= 0 || pixels > MAX_PIXELS) return imageBytes;

                BufferedImage source = reader.read(0);
                if (source == null) return imageBytes;
                BufferedImage gray = toEnhancedGrayscale(source);
                double scale = Math.min(2.0, (double) MAX_OUTPUT_EDGE / Math.max(width, height));
                scale = Math.min(scale, Math.sqrt((double) MAX_OUTPUT_PIXELS / pixels));
                if (scale <= 1.02) return encodePng(gray);

                int targetWidth = Math.max(1, (int) Math.round(width * scale));
                int targetHeight = Math.max(1, (int) Math.round(height * scale));
                BufferedImage enlarged = new BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_BYTE_GRAY);
                Graphics2D graphics = enlarged.createGraphics();
                try {
                    graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                            RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                    graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
                    graphics.drawImage(gray, 0, 0, targetWidth, targetHeight, null);
                } finally {
                    graphics.dispose();
                }
                return encodePng(enlarged);
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException ignored) {
            // Preserve the original: OCR may still succeed on formats/codecs this JRE cannot preprocess.
            return imageBytes;
        }
    }

    private static BufferedImage toEnhancedGrayscale(BufferedImage source) {
        int width = source.getWidth();
        int height = source.getHeight();
        int[] histogram = new int[256];
        byte[] values = new byte[width * height];
        for (int y = 0, index = 0; y < height; y++) {
            for (int x = 0; x < width; x++, index++) {
                int rgb = source.getRGB(x, y);
                int gray = (int) (((rgb >>> 16 & 0xFF) * 0.299)
                        + ((rgb >>> 8 & 0xFF) * 0.587) + ((rgb & 0xFF) * 0.114));
                values[index] = (byte) gray;
                histogram[gray]++;
            }
        }

        int pixels = width * height;
        int low = percentile(histogram, (int) (pixels * 0.01));
        int high = percentile(histogram, (int) (pixels * 0.99));
        if (high <= low) {
            low = 0;
            high = 255;
        }
        BufferedImage result = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY);
        var raster = result.getRaster();
        for (int y = 0, index = 0; y < height; y++) {
            for (int x = 0; x < width; x++, index++) {
                int original = values[index] & 0xFF;
                int enhanced = Math.max(0, Math.min(255, (original - low) * 255 / (high - low)));
                raster.setSample(x, y, 0, enhanced);
            }
        }
        return result;
    }

    private static int percentile(int[] histogram, int targetCount) {
        int accumulated = 0;
        for (int value = 0; value < histogram.length; value++) {
            accumulated += histogram[value];
            if (accumulated >= targetCount) return value;
        }
        return histogram.length - 1;
    }

    private static byte[] encodePng(BufferedImage image) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(image, "png", output);
        return output.toByteArray();
    }
}
