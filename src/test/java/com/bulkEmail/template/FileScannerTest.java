package com.bulkEmail.template;

import com.bulkEmail.middleWare.FileScanner;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.*;

class FileScannerTest {
    private final FileScanner scanner = new FileScanner();

    @Test
    void acceptsMatchingSignature() {
        assertThat(scanner.scan("pdf", "%PDF-1.7 ...".getBytes())).isNotBlank();
        assertThat(scanner.scan("txt", "hello".getBytes())).isNotBlank();
    }

    @Test
    void rejectsExecutablesAndMismatches() {
        assertThatThrownBy(() -> scanner.scan("pdf", new byte[]{'M', 'Z', 0, 0})).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> scanner.scan("png", "%PDF".getBytes())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> scanner.scan("csv", new byte[]{'a', 0, 'b'})).isInstanceOf(IllegalArgumentException.class);
    }
}