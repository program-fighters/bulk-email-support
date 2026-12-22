package com.bulkEmail.middleWare;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.Map;

/**
 * Content validation: verifies magic bytes match the declared extension (blocks renamed executables).
 * Hook point for an AV engine (e.g. ClamAV via clamd INSTREAM) - integrate in {@link #scan}.
 */
@Slf4j
@Component
public class FileScanner {
    private static final byte[] PDF = {'%', 'P', 'D', 'F'};
    private static final byte[] ZIP = {'P', 'K', 3, 4};
    private static final byte[] OLE = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0};
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G'};
    private static final byte[] JPG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
    private static final byte[] MZ = {'M', 'Z'};
    private static final byte[] ELF = {0x7F, 'E', 'L', 'F'};

    private static final Map<String, byte[][]> SIGNATURES = Map.of(
            "pdf", new byte[][]{PDF},
            "docx", new byte[][]{ZIP}, "xlsx", new byte[][]{ZIP},
            "doc", new byte[][]{OLE}, "xls", new byte[][]{OLE},
            "png", new byte[][]{PNG},
            "jpg", new byte[][]{JPG}, "jpeg", new byte[][]{JPG});

    public String scan(String extension, byte[] content) {
        log.debug("Scanning file ext={} size={} bytes", extension, content.length);
        if (startsWith(content, MZ) || startsWith(content, ELF)) {
            log.debug("Scan rejected: executable signature detected (ext={})", extension);
            throw new IllegalArgumentException("Executable content is not allowed");
        }
        byte[][] sigs = SIGNATURES.get(extension);
        if (sigs != null && Arrays.stream(sigs).noneMatch(s -> startsWith(content, s))) {
            log.debug("Scan rejected: magic bytes do not match .{}", extension);
            throw new IllegalArgumentException("File content does not match extension ." + extension);
        }
        if (("csv".equals(extension) || "txt".equals(extension)) && containsNul(content)) {
            log.debug("Scan rejected: binary content in text file .{}", extension);
            throw new IllegalArgumentException("Text file contains binary content");
        }
        log.debug("Scan passed ext={}", extension);
        return "CLEAN_SIGNATURE_CHECK";
    }

    private static boolean startsWith(byte[] c, byte[] p) {
        if (c.length < p.length) return false;
        for (int i = 0; i < p.length; i++) if (c[i] != p[i]) return false;
        return true;
    }

    private static boolean containsNul(byte[] c) {
        int n = Math.min(c.length, 8192);
        for (int i = 0; i < n; i++) if (c[i] == 0) return true;
        return false;
    }
}
