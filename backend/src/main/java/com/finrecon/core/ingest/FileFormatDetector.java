package com.finrecon.core.ingest;

import com.finrecon.core.model.FileFormat;

import java.util.Locale;

/** Detects the real format from the file's bytes first (magic numbers), falling back to the extension. */
public final class FileFormatDetector {

    private FileFormatDetector() {
    }

    public static FileFormat detect(String fileName, byte[] bytes) {
        String ext = extension(fileName);
        if (bytes.length >= 4 && bytes[0] == '%' && bytes[1] == 'P' && bytes[2] == 'D' && bytes[3] == 'F') {
            return FileFormat.PDF;
        }
        if (bytes.length >= 4 && bytes[0] == 'P' && bytes[1] == 'K' && bytes[2] == 3 && bytes[3] == 4) {
            return FileFormat.XLSX; // OOXML is a zip; .xlsx/.xlsm both handled by POI
        }
        if (bytes.length >= 8 && (bytes[0] & 0xFF) == 0xD0 && (bytes[1] & 0xFF) == 0xCF
                && (bytes[2] & 0xFF) == 0x11 && (bytes[3] & 0xFF) == 0xE0) {
            return FileFormat.XLS;
        }
        String head = DelimitedTextReader.decode(slice(bytes, 2048)).stripLeading();
        if (head.startsWith("{") || head.startsWith("[")) {
            return FileFormat.JSON;
        }
        if (head.startsWith("<?xml") || (head.startsWith("<") && !head.toLowerCase(Locale.ROOT).startsWith("<html"))) {
            return FileFormat.XML;
        }
        if (ext.equals("tsv") || ext.equals("tab")) {
            return FileFormat.TSV;
        }
        if (ext.equals("txt") && DelimitedTextReader.sniffDelimiter(head) == '\t') {
            return FileFormat.TSV;
        }
        if (looksBinary(bytes)) {
            return FileFormat.UNKNOWN;
        }
        return switch (ext) {
            case "txt" -> head.contains(",") || head.contains(";") || head.contains("|") ? FileFormat.CSV : FileFormat.TXT;
            default -> FileFormat.CSV;
        };
    }

    public static String extension(String fileName) {
        if (fileName == null) {
            return "";
        }
        int dot = fileName.lastIndexOf('.');
        return dot < 0 ? "" : fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static boolean looksBinary(byte[] bytes) {
        int n = Math.min(bytes.length, 1024);
        int control = 0;
        for (int i = 0; i < n; i++) {
            int b = bytes[i] & 0xFF;
            if (b == 0) {
                return true;
            }
            if (b < 0x09 || (b > 0x0D && b < 0x20)) {
                control++;
            }
        }
        return n > 0 && control > n / 10;
    }

    private static byte[] slice(byte[] bytes, int max) {
        if (bytes.length <= max) {
            return bytes;
        }
        byte[] out = new byte[max];
        System.arraycopy(bytes, 0, out, 0, max);
        return out;
    }
}
