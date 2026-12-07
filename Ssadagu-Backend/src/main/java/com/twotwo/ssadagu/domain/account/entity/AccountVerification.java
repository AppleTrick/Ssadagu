package com.twotwo.ssadagu.domain.account.entity;

import com.twotwo.ssadagu.domain.user.entity.User;
import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

@Entity
@Table(name = "account_verifications")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class AccountVerification {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "verification_id")
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "account_id", nullable = false)
    private UserAccount account;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(name = "sent_amount", nullable = false)
    private Integer sentAmount;

    @Column(name = "verify_code_hash", nullable = false)
    private String verifyCodeHash;

    @Column(nullable = false, length = 20)
    private String status;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    @Column(name = "requested_at", nullable = false)
    private LocalDateTime requestedAt;

    @Column(name = "verified_at")
    private LocalDateTime verifiedAt;

    /** 틀린 횟수. 예전 데이터는 null일 수 있다 */
    @Column(name = "fail_count")
    private Integer failCount;

    public static final int MAX_FAILS = 5;

    /**
     * 틀린 횟수를 올리고, 한도에 닿으면 이 인증 요청을 막는다.
     * 4자리 코드는 1만 개뿐이라 횟수 제한이 없으면 5분 안에 모두 넣어 볼 수 있었다.
     *
     * @return 남은 시도 횟수
     */
    public int recordFailure() {
        this.failCount = (failCount == null ? 0 : failCount) + 1;
        if (failCount >= MAX_FAILS) {
            this.status = "FAILED";
        }
        return Math.max(0, MAX_FAILS - failCount);
    }

    public void verify(LocalDateTime verifiedAt) {
        this.status = "VERIFIED";
        this.verifiedAt = verifiedAt;
    }
}
