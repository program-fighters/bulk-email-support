package com.bulkEmail.middleWare;

import org.owasp.encoder.Encode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Logic-less {{placeholder}} engine. No expression evaluation: a placeholder is only ever replaced with
 * a literal value looked up by name. Values inserted into HTML are HTML-encoded.
 */
@Slf4j
@Component
public class PlaceholderEngine {
    public static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([A-Za-z][A-Za-z0-9_.]{0,63})\\s*}}");
    private static final Pattern ANY_BRACES = Pattern.compile("\\{\\{[^}]*}}");

    public Set<String> extract(String... texts) {
        Set<String> result = new LinkedHashSet<>();
        for (String t : texts) {
            if (t == null) continue;
            Matcher m = PLACEHOLDER.matcher(t);
            while (m.find()) result.add(m.group(1));
        }
        log.debug("Extracted placeholders {}", result);
        return result;
    }

    /** Returns malformed tokens such as "{{ 1bad }}" or "{{a-b}}". */
    public Set<String> malformed(String... texts) {
        Set<String> bad = new TreeSet<>();
        for (String t : texts) {
            if (t == null) continue;
            Matcher m = ANY_BRACES.matcher(t);
            while (m.find()) {
                if (!PLACEHOLDER.matcher(m.group()).matches()) bad.add(m.group());
            }
        }
        if (!bad.isEmpty()) log.debug("Malformed placeholders found {}", bad);
        return bad;
    }

    public Set<String> missing(Set<String> required, Map<String, String> data) {
        Set<String> missing = new TreeSet<>();
        for (String p : required) {
            String v = data.get(p);
            if (v == null) missing.add(p);
        }
        log.debug("Placeholder check required={} missing={}", required, missing);
        return missing;
    }

    public String render(String text, Map<String, String> data, boolean html) {
        if (text == null) return null;
        Matcher m = PLACEHOLDER.matcher(text);
        StringBuilder sb = new StringBuilder();
        int replaced = 0;
        while (m.find()) {
            String key = m.group(1);
            String value = data.get(key);
            if (value == null) {
                log.debug("Unresolved placeholder '{}' (available keys={})", key, data.keySet());
                throw new UnresolvedPlaceholderException(key);
            }
            String safe = html ? Encode.forHtml(value) : value;
            m.appendReplacement(sb, Matcher.quoteReplacement(safe));
            replaced++;
        }
        m.appendTail(sb);
        log.trace("Rendered text html={} placeholdersReplaced={} length={}", html, replaced, sb.length());
        return sb.toString();
    }

    /** Subjects are header values: strip CR/LF to prevent header injection. */
    public String renderSubject(String subject, Map<String, String> data) {
        return render(subject, data, false).replaceAll("[\\r\\n]+", " ").trim();
    }

    public static class UnresolvedPlaceholderException extends RuntimeException {
        public UnresolvedPlaceholderException(String key) {
            super("Unresolved placeholder: " + key);
        }
    }
}
