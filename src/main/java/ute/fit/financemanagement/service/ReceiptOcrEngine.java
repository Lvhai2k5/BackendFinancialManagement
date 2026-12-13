package ute.fit.financemanagement.service;

/** Runs local OCR on an image and preserves recognized word positions; the image is not persisted. */
public interface ReceiptOcrEngine {
    Recognition recognize(byte[] imageBytes);

    /** OCR text plus line/word coordinates emitted by the OCR engine. */
    record Recognition(String rawText, String largestTextLine, java.util.List<TextLine> lines) {
        public Recognition(String rawText, String largestTextLine) {
            this(rawText, largestTextLine, java.util.List.of());
        }
    }

    record TextLine(String text, int left, int top, int width, int height,
                    double confidence, java.util.List<TextWord> words) { }

    record TextWord(String text, int left, int top, int width, int height, double confidence) { }
}
