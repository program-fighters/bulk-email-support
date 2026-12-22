package com.bulkEmail.common.utils;

import lombok.extern.slf4j.Slf4j;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Admin-authored template HTML is trusted-but-verified: reject active content that email clients
 * would block anyway and that could be dangerous in the admin preview UI.
 */
@Slf4j
public final class HtmlSanitizer {
    private static final Pattern DANGEROUS = Pattern.compile(
            "(?is)<\\s*(script|iframe|object|embed|form|meta|base)\\b|\\bon[a-z]+\\s*=|javascript\\s*:|vbscript\\s*:|data\\s*:\\s*text/html");

    private HtmlSanitizer() {
    }

    public static void assertSafe(String field, String html) {
        if (html == null) return;
        Matcher m = DANGEROUS.matcher(html);
        if (m.find()) {
            log.debug("HTML sanitizer rejected field={} match='{}' at index={}", field, m.group(), m.start());
            throw new IllegalArgumentException(field + " contains disallowed active content (scripts, event handlers, iframes, forms)");
        }
        log.debug("HTML sanitizer passed field={} length={}", field, html.length());
    }
}
