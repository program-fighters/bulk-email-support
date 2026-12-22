package com.bulkEmail.group;

import com.bulkEmail.common.validators.EmailValidator;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class EmailValidatorTest {
    @Test
    void validatesAndNormalizes() {
        assertThat(EmailValidator.isValid("user1@example.com")).isTrue();
        assertThat(EmailValidator.isValid("bad@")).isFalse();
        assertThat(EmailValidator.isValid("no-at.example.com")).isFalse();
        assertThat(EmailValidator.normalize("  User@Example.COM ")).isEqualTo("user@example.com");
    }
}