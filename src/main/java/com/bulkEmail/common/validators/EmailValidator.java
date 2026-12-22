package com.bulkEmail.common.validators;

import lombok.extern.slf4j.Slf4j;

import java.util.Locale;
import java.util.regex.Pattern;

@Slf4j
public final class EmailValidator {
    private static final Pattern EMAIL = Pattern.compile(
            "^[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)+$");

    private EmailValidator() {
    }

    public static String normalize(String email) {
        return email == null ? null : email.trim().toLowerCase(Locale.ROOT);
    }

    public static boolean isValid(String email) {
        boolean valid = email != null && email.length() <= 254 && !email.contains("..") && EMAIL.matcher(email).matches();
        if (!valid) log.debug("Email validation failed for '{}'", email);
        return valid;
    }
}
