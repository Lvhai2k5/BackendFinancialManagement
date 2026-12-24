package ute.fit.financemanagement.service.impl;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import ute.fit.financemanagement.exception.ApiException;
import ute.fit.financemanagement.service.ReceiptOcrEngine;

@Component
public class TesseractCliOcrEngine implements ReceiptOcrEngine {
    private final String executable;
    private final String languages;
    private final long timeoutSeconds;

    public TesseractCliOcrEngine(
            @Value("${app.receipt-ocr.tesseract-command:tesseract}") String executable,
            @Value("${app.receipt-ocr.languages:vie+eng}") String languages,
            @Value("${app.receipt-ocr.timeout-seconds:45}") long timeoutSeconds) {
        this.executable = executable;
        this.languages = languages;
        this.timeoutSeconds = Math.max(1, timeoutSeconds);
    }

    @Override
    public Recognition recognize(byte[] imageBytes) {
        Path image = null;
        Path output = null;
        try {
            image = Files.createTempFile("finnest-receipt-", ".img");
            output = Files.createTempFile("finnest-receipt-ocr-", ".txt");
            Files.write(image, imageBytes);
            Process process = new ProcessBuilder(executable, image.toString(), "stdout", "-l", languages, "--psm", "6")
                    .redirectOutput(output.toFile())
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "OCR hết thời gian xử lý.");
            }
            String text = Files.readString(output, java.nio.charset.StandardCharsets.UTF_8).trim();
            if (process.exitValue() != 0) throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Tesseract không xử lý được ảnh.");
            String largest = text.lines().filter(line -> !line.isBlank())
                    .max(java.util.Comparator.comparingInt(String::length)).orElse(null);
            return new Recognition(text, largest);
        } catch (IOException exception) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Chưa cài Tesseract OCR hoặc chưa cấu hình đường dẫn thực thi.");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Yêu cầu OCR bị gián đoạn.");
        } finally {
            if (image != null) {
                try { Files.deleteIfExists(image); } catch (IOException ignored) { image.toFile().deleteOnExit(); }
            }
            if (output != null) {
                try { Files.deleteIfExists(output); } catch (IOException ignored) { output.toFile().deleteOnExit(); }
            }
        }
    }
}
