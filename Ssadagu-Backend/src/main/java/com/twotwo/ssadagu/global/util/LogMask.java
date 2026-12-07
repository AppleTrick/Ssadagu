package com.twotwo.ssadagu.global.util;

/**
 * 로그에 개인정보를 그대로 남기지 않도록 가리는 도구.
 * 계좌번호는 끝 4자리만, 이메일은 앞 한 글자와 도메인만 남긴다.
 */
public final class LogMask {

    private LogMask() {
    }

    public static String account(String accountNo) {
        if (accountNo == null || accountNo.isBlank()) {
            return "(없음)";
        }
        String digits = accountNo.replaceAll("[^0-9]", "");
        if (digits.length() <= 4) {
            return "****";
        }
        return "****" + digits.substring(digits.length() - 4);
    }

    public static String email(String email) {
        if (email == null || email.isBlank()) {
            return "(없음)";
        }
        int at = email.indexOf('@');
        if (at <= 0) {
            return "***";
        }
        return email.charAt(0) + "***" + email.substring(at);
    }
}
