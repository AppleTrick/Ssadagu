package com.twotwo.ssadagu.domain.account.service;

import com.twotwo.ssadagu.domain.account.dto.AccountVerifyRequestDto;
import com.twotwo.ssadagu.domain.account.entity.AccountVerification;
import com.twotwo.ssadagu.domain.account.repository.AccountVerificationRepository;
import com.twotwo.ssadagu.domain.account.repository.UserAccountRepository;
import com.twotwo.ssadagu.domain.user.entity.User;
import com.twotwo.ssadagu.domain.user.repository.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;

@ExtendWith(MockitoExtension.class)
class UserAccountServiceTest {

    @InjectMocks
    private UserAccountService service;
    @Mock
    private UserAccountRepository userAccountRepository;
    @Mock
    private AccountVerificationRepository verificationRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private PasswordEncoder passwordEncoder;

    @Test
    @DisplayName("1원 인증 번호를 5번 틀리면 그 인증 요청은 막힌다")
    void blocksAfterFiveFailures() {
        User user = User.builder().id(1L).build();
        AccountVerification v = AccountVerification.builder()
                .user(user).status("PENDING").verifyCodeHash("hash")
                .expiresAt(LocalDateTime.now().plusMinutes(5)).build();
        given(verificationRepository.findTopByAccountIdAndStatusOrderByRequestedAtDesc(10L, "PENDING")).willReturn(Optional.of(v));
        given(passwordEncoder.matches(any(), any())).willReturn(false);
        AccountVerifyRequestDto wrong = new AccountVerifyRequestDto();
        ReflectionTestUtils.setField(wrong, "code", "0000");

        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> service.verifyAuth(user, 10L, wrong)).hasMessageContaining("남은 횟수");
        }
        assertThatThrownBy(() -> service.verifyAuth(user, 10L, wrong)).hasMessageContaining("다시 요청");
        assertThat(v.getStatus()).isEqualTo("FAILED");
    }
}
