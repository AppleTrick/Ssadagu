package com.twotwo.ssadagu.global.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class S3ServiceTest {

    private final S3Service s3Service = new S3Service(null);
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0};

    @Test
    @DisplayName("PNG 파일은 통과하고 소문자 확장자를 돌려준다")
    void acceptsPng() {
        assertThat(s3Service.validateImage(new MockMultipartFile("f", "A.PNG", "image/png", PNG))).isEqualTo(".png");
    }

    @Test
    @DisplayName("HTML·SVG 같은 확장자는 거부한다")
    void rejectsHtml() {
        assertThatThrownBy(() -> s3Service.validateImage(new MockMultipartFile("f", "x.html", "image/png", PNG)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> s3Service.validateImage(new MockMultipartFile("f", "x.svg", "image/svg+xml", PNG)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("확장자만 jpg이고 내용이 이미지가 아니면 거부한다")
    void rejectsDisguisedFile() {
        byte[] html = "<script>alert(1)</script>".getBytes();
        assertThatThrownBy(() -> s3Service.validateImage(new MockMultipartFile("f", "x.jpg", "image/jpeg", html)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
