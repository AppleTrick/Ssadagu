package com.twotwo.ssadagu.global.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AesUtilTest {

    private final AesUtil aes = new AesUtil("test-key-0123456789-abcdefghijkl");

    @Test
    @DisplayName("새로 암호화한 값은 v2이고, 같은 계좌번호도 매번 다르며, 다시 풀린다")
    void v2RoundTrip() {
        String a = aes.encrypt("0011234567890");
        String b = aes.encrypt("0011234567890");
        assertThat(a).startsWith("v2:").isNotEqualTo(b);
        assertThat(aes.decrypt(a)).isEqualTo("0011234567890");
    }

    @Test
    @DisplayName("예전 ECB 값과 평문 값도 읽는다")
    void readsLegacy() throws Exception {
        byte[] key = new byte[32];
        byte[] raw = "test-key-0123456789-abcdefghijkl".getBytes(StandardCharsets.UTF_8);
        System.arraycopy(raw, 0, key, 0, Math.min(raw.length, 32));
        Cipher ecb = Cipher.getInstance("AES/ECB/PKCS5Padding");
        ecb.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"));
        String legacy = Base64.getEncoder().encodeToString(ecb.doFinal("0019998887776".getBytes(StandardCharsets.UTF_8)));

        assertThat(aes.decrypt(legacy)).isEqualTo("0019998887776");
        assertThat(aes.decrypt("111-2222")).isEqualTo("111-2222");
    }

    @Test
    @DisplayName("v2 값이 바뀌었거나 키가 다르면 암호문을 계좌번호처럼 돌려주지 않고 실패한다")
    void tamperedOrWrongKeyFails() {
        String enc = aes.encrypt("0011234567890");
        byte[] bytes = Base64.getDecoder().decode(enc.substring(3));
        bytes[bytes.length - 1] ^= 0x01; // 암호문 마지막 바이트 한 비트 바꿈
        String tampered = "v2:" + Base64.getEncoder().encodeToString(bytes);
        assertThatThrownBy(() -> aes.decrypt(tampered)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new AesUtil("another-key-for-test-purposes-xx").decrypt(enc)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("계좌 해시는 같은 계좌면 같고(하이픈 무시), 64자 16진수다")
    void accountHashIsDeterministic() {
        String h1 = aes.accountHash("001-1234-567890");
        assertThat(h1).hasSize(64).matches("[0-9a-f]+");
        assertThat(aes.accountHash("0011234567890")).isEqualTo(h1);
        assertThat(aes.accountHash("0011234567891")).isNotEqualTo(h1);
    }
}
