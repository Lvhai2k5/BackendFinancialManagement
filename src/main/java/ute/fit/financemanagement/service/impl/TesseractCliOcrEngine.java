package ute.fit.financemanagement.service.impl;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import ute.fit.financemanagement.exception.ApiException;
import ute.fit.financemanagement.service.ReceiptOcrEngine;

@Component
public class TesseractCliOcrEngine implements ReceiptOcrEngine {
    private static final List<RecognitionPass> PASSES = List.of(
            new RecognitionPass(false, "6", "2"), // Original image, uniform text block + Sauvola.
            new RecognitionPass(true, "6", "2"), // Enhanced grayscale/upscale, uniform block + Sauvola.
            new RecognitionPass(true, "4", "1")); // Single-column receipt + adaptive Otsu.
    private final String executable;
    private final String languages;
    private final Duration timeout;

    public TesseractCliOcrEngine(
            @Value("${app.receipt-ocr.tesseract-command:tesseract}") String executable,
            @Value("${app.receipt-ocr.languages:vie+eng}") String languages,
            @Value("${app.receipt-ocr.timeout-seconds:45}") long timeoutSeconds) {
        this.executable = executable;
        this.languages = languages;
        this.timeout = Duration.ofSeconds(Math.max(1, timeoutSeconds));
    }

    @Override
    public Recognition recognize(byte[] imageBytes) {
        Path imagePath = null;
        Path enhancedImagePath = null;
        List<Path> outputPaths = new java.util.ArrayList<>();
        try {
            imagePath = Files.createTempFile("finnest-receipt-", ".img");
            Files.write(imagePath, imageBytes);
            Path enhancedPath = null;
            long deadline = System.nanoTime() + timeout.toNanos();
            String bestText = "";
            String bestLargestLine = null;
            List<TextLine> bestLines = List.of();
            int bestScore = -1;
            boolean hadSuccessfulPass = false;
            for (RecognitionPass pass : PASSES) {
                if (pass.enhanced() && enhancedPath == null) {
                    byte[] enhancedBytes = ReceiptImagePreprocessor.preprocess(imageBytes);
                    enhancedPath = imagePath;
                    if (!Arrays.equals(imageBytes, enhancedBytes)) {
                        enhancedImagePath = Files.createTempFile("finnest-receipt-enhanced-", ".png");
                        Files.write(enhancedImagePath, enhancedBytes);
                        enhancedPath = enhancedImagePath;
                    }
                }
                long remainingMillis = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
                if (remainingMillis <= 0) break;
                Path outputPath = Files.createTempFile("finnest-ocr-", ".txt");
                outputPaths.add(outputPath);
                Path passImage = pass.enhanced() ? enhancedPath : imagePath;
                Process process = new ProcessBuilder(executable, passImage.toString(), "stdout",
                        "-l", languages, "--psm", pass.pageSegmentationMode(),
                        "-c", "thresholding_method=" + pass.thresholdingMethod(),
                        "-c", "preserve_interword_spaces=1", "tsv")
                        .redirectOutput(outputPath.toFile())
                        .redirectError(ProcessBuilder.Redirect.DISCARD)
                        .start();
                if (!process.waitFor(remainingMillis, TimeUnit.MILLISECONDS)) {
                    process.destroyForcibly();
                    break;
                }
                if (process.exitValue() != 0) continue;
                hadSuccessfulPass = true;
                Recognition candidate = parseTsv(Files.readString(outputPath, StandardCharsets.UTF_8));
                if (ReceiptOcrServiceImpl.isReliableReceipt(candidate)) return candidate;
                int score = ReceiptOcrServiceImpl.ocrCandidateScore(candidate.rawText());
                if (score > bestScore) {
                    bestScore = score;
                    bestText = candidate.rawText();
                    bestLargestLine = candidate.largestTextLine();
                    bestLines = candidate.lines();
                }
            }
            if (!hadSuccessfulPass) {
                throw new ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                        "Không chạy được OCR Tesseract. Kiểm tra Tesseract và dữ liệu ngôn ngữ.");
            }
            return new Recognition(bestText, bestLargestLine, bestLines);
        } catch (IOException exception) {
            throw new ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                    "Chưa cài Tesseract OCR hoặc chưa cấu hình đường dẫn thực thi.");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                    "Yêu cầu OCR bị gián đoạn. Vui lòng thử lại.");
        } finally {
            if (enhancedImagePath != null) {
                try {
                    Files.deleteIfExists(enhancedImagePath);
                } catch (IOException ignored) {
                    enhancedImagePath.toFile().deleteOnExit();
                }
            }
            if (imagePath != null) {
                try {
                    Files.deleteIfExists(imagePath);
                } catch (IOException ignored) {
                    imagePath.toFile().deleteOnExit();
                }
            }
            for (Path outputPath : outputPaths) {
                try {
                    Files.deleteIfExists(outputPath);
                } catch (IOException ignored) {
                    outputPath.toFile().deleteOnExit();
                }
            }
        }
    }

    private static Recognition parseTsv(String tsv) {
        var lines = new java.util.LinkedHashMap<String, OcrLine>();
        for (String row : tsv.split("\\R")) {
            String[] fields = row.split("\\t", 12);
            if (fields.length < 12 || !"5".equals(fields[0])) continue;
            String word = fields[11].trim();
            if (word.isEmpty()) continue;
            try {
                String key = fields[1] + ":" + fields[2] + ":" + fields[3] + ":" + fields[4];
                int left = Integer.parseInt(fields[6]);
                int top = Integer.parseInt(fields[7]);
                int width = Integer.parseInt(fields[8]);
                int height = Integer.parseInt(fields[9]);
                double confidence = Double.parseDouble(fields[10]);
                lines.computeIfAbsent(key, ignored -> new OcrLine())
                        .add(word, left, top, width, height, confidence);
            } catch (NumberFormatException ignored) {
                // Skip malformed TSV word rows; the other recognized lines remain usable.
            }
        }
        String rawText = lines.values().stream().map(OcrLine::text).filter(text -> !text.isBlank())
                .collect(java.util.stream.Collectors.joining("\n"));
        List<TextLine> positionedLines = lines.values().stream().map(OcrLine::toTextLine).toList();
        String largestTextLine = lines.values().stream()
                .filter(line -> ReceiptOcrServiceImpl.isMeaningfulContentLine(line.text()))
                .max(java.util.Comparator.comparingDouble(OcrLine::averageHeight)
                        .thenComparingDouble(OcrLine::averageConfidence))
                .map(OcrLine::text)
                .orElse(null);
        return new Recognition(rawText, largestTextLine, positionedLines);
    }

    private static final class OcrLine {
        private final List<TextWord> words = new java.util.ArrayList<>();
        private double totalHeight;
        private double totalConfidence;
        private int left = Integer.MAX_VALUE;
        private int top = Integer.MAX_VALUE;
        private int right;
        private int bottom;

        void add(String word, int wordLeft, int wordTop, int width, int height, double confidence) {
            words.add(new TextWord(word, wordLeft, wordTop, width, height, confidence));
            left = Math.min(left, wordLeft);
            top = Math.min(top, wordTop);
            right = Math.max(right, wordLeft + width);
            bottom = Math.max(bottom, wordTop + height);
            totalHeight += height;
            totalConfidence += Math.max(0, confidence);
        }

        String text() { return words.stream().map(TextWord::text).collect(java.util.stream.Collectors.joining(" ")); }
        double averageHeight() { return words.isEmpty() ? 0 : totalHeight / words.size(); }
        double averageConfidence() { return words.isEmpty() ? 0 : totalConfidence / words.size(); }
        TextLine toTextLine() {
            return new TextLine(text(), left, top, right - left, bottom - top,
                    averageConfidence(), List.copyOf(words));
        }
    }

    private record RecognitionPass(boolean enhanced, String pageSegmentationMode, String thresholdingMethod) { }
}
