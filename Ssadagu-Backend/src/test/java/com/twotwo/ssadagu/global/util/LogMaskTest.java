package com.twotwo.ssadagu.global.util;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LogMaskTest {

    @Test
    void masksAccountAndEmail() {
        assertThat(LogMask.account("001-1234-5678-90")).isEqualTo("****7890");
        assertThat(LogMask.account(null)).isEqualTo("(없음)");
        assertThat(LogMask.email("someone@example.com")).isEqualTo("s***@example.com");
    }
}
