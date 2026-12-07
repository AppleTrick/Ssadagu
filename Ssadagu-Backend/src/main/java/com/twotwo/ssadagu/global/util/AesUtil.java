package com.twotwo.ssadagu.global.util;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/**
 * 계좌번호 암호화와 계좌 해시.
 *
 * 암호화 형식
 * - 새로 저장: "v2:" + Base64(IV 12바이트 + AES-GCM 암호문). 같은 계좌번호도 매번 다른 값이 되고, 값이 바뀌면 복호화가 실패한다.
 * - 예전 값: 접두어 없는 AES/ECB. 같은 계좌번호가 늘 같은 값이 돼 "누구와 누구의 계좌가 같은지"가 드러났다.
 *   읽기만 지원하고, 계좌 정보가 바뀌어 다시 저장될 때 v2가 된다.
 *
 * 키: ENCRYPT_SECRET_KEY 환경변수. 없으면 예전 기본값을 쓰되 기동 때 경고한다.
 * 기본값은 공개 저장소에 있으므로 운영에서는 반드시 따로 정해야 한다 (이미 기본값으로 저장된 데이터가 있으면
 * 기본값으로 복호화해 새 키로 다시 저장하는 이전 작업이 필요하다).
 */
@Slf4j
@Component
public class AesUtil {

    static final String LEGACY_DEFAULT_KEY = "aB3v9XqE2pL7mK5dR8wN4tC1yU0hF6zJ";
    private static final String V2_PREFIX = "v2:";
    private static final int IV_LENGTH = 12;
    private static final int TAG_BITS = 128;

    private final SecretKeySpec secretKeySpec;
    private final byte[] hashKey;
    private final SecureRandom random = new SecureRandom();

    public AesUtil(@Value("${ENCRYPT_SECRET_KEY:" + LEGACY_DEFAULT_KEY + "}") String secretKey) {
        if (LEGACY_DEFAULT_KEY.equals(secretKey)) {
            log.warn("[Security] ENCRYPT_SECRET_KEY가 설정되지 않아 저장소에 공개된 기본 키로 계좌번호를 암호화합니다. 운영에서는 반드시 설정하세요.");
        }
        // 예전과 같은 방식으로 32바이트 키를 만든다 (예전 데이터를 읽기 위해)
        byte[] keyBytes = secretKey.getBytes(StandardCharsets.UTF_8);
        byte[] validKeyBytes = new byte[32];
        System.arraycopy(keyBytes, 0, validKeyBytes, 0, Math.min(keyBytes.length, validKeyBytes.length));
        this.secretKeySpec = new SecretKeySpec(validKeyBytes, "AES");
        this.hashKey = hmac(validKeyBytes, "ssadagu-account-hash");
    }

    public String encrypt(String plainText) {
        if (plainText == null || plainText.isEmpty()) {
            return plainText;
        }
        try {
            byte[] iv = new byte[IV_LENGTH];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, secretKeySpec, new GCMParameterSpec(TAG_BITS, iv));
            byte[] encrypted = cipher.doFinal(plainText.getBytes(StandardCharsets.UTF_8));
            byte[] out = ByteBuffer.allocate(iv.length + encrypted.length).put(iv).put(encrypted).array();
            return V2_PREFIX + Base64.getEncoder().encodeToString(out);
        } catch (Exception e) {
            throw new IllegalStateException("Encryption failed", e);
        }
    }

    public String decrypt(String encryptedText) {
        if (encryptedText == null || encryptedText.isEmpty()) {
            return encryptedText;
        }
        if (encryptedText.startsWith(V2_PREFIX)) {
            // v2가 풀리지 않으면 키가 틀렸거나 값이 바뀐 것. 암호문을 계좌번호처럼 돌려주지 않고 실패시킨다
            try {
                byte[] in = Base64.getDecoder().decode(encryptedText.substring(V2_PREFIX.length()));
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.DECRYPT_MODE, secretKeySpec, new GCMParameterSpec(TAG_BITS, in, 0, IV_LENGTH));
                return new String(cipher.doFinal(in, IV_LENGTH, in.length - IV_LENGTH), StandardCharsets.UTF_8);
            } catch (Exception e) {
                throw new IllegalStateException("Decryption failed", e);
            }
        }
        return decryptLegacy(encryptedText);
    }

    /** 예전 ECB 값. 풀리지 않으면 암호화 이전의 평문 데이터로 보고 그대로 돌려준다 (예전 동작 유지) */
    private String decryptLegacy(String text) {
        try {
            Cipher cipher = Cipher.getInstance("AES/ECB/PKCS5Padding");
            cipher.init(Cipher.DECRYPT_MODE, secretKeySpec);
            return new String(cipher.doFinal(Base64.getDecoder().decode(text)), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return text;
        }
    }

    /**
     * 계좌 해시: 숫자만 남긴 계좌번호의 HMAC-SHA256 (64자 16진수).
     * 같은 계좌는 늘 같은 값이라 "이미 다른 사람이 등록한 계좌"를 찾을 수 있다.
     * 예전에는 BCrypt(매번 다른 소금)를 써서 unique 제약이 있어도 같은 계좌를 막지 못했다.
     */
    public String accountHash(String accountNo) {
        String digits = accountNo == null ? "" : accountNo.replaceAll("[^0-9]", "");
        return HexFormat.of().formatHex(hmac(hashKey, digits));
    }

    private static byte[] hmac(byte[] key, String message) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(message.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("HMAC failed", e);
        }
    }
}
