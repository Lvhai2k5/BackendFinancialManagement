package ute.fit.financemanagement.service;

/** Runs OCR locally and returns text without persisting the uploaded image. */
public interface ReceiptOcrEngine {
    Recognition recognize(byte[] imageBytes);

    record Recognition(String rawText, String largestTextLine) { }
}
