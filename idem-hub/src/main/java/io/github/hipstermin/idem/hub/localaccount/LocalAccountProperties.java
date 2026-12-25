package io.github.hipstermin.idem.hub.localaccount;

import io.github.hipstermin.idem.hub.credential.Lockout;
import io.github.hipstermin.idem.hub.credential.PasswordRules;
import io.github.hipstermin.idem.hub.credential.TotpCodes;
import java.time.Duration;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** 이용자용 아이디 · 비밀번호 계정의 설정 {@code idem.hub.local-account.*}(2.0 PR-2.0-2f). 규칙의 기본값은 관리자 계정과 같다. */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "idem.hub.local-account")
public class LocalAccountProperties {

    private Login login = new Login();
    private Password password = new Password();
    private Lock lock = new Lock();
    private Mfa mfa = new Mfa();
    /**
     * 관리자가 낸 임시 자격으로 처음 들어올 수 있는 기간(시간) — 임시 비밀번호가 통하는 기간이고, 2단계(TOTP)를 스스로 등록할 수 있는 기간이다
     * (2.0 fix-13). 계정을 만들 때 · 임시 비밀번호를 낼 때 · 2단계를 초기화할 때 열린다. 지나면 관리자가 다시 연다
     */
    private long onboardingHours = 168;

    @Getter @Setter
    public static class Login {
        /** 인증 수단 {@code LOCAL_PASSWORD} 와 그 화면을 켠다. 꺼 두면 계정 관리만 된다 */
        private boolean enabled = false;
        /** 로그인 한 건(아이디를 넣는 화면부터 서비스로 돌아가기까지)에 주는 시간(초) */
        private long txSeconds = 600;
        /** 로그인 한 건으로 낼 수 있는 비밀번호 제출의 수 — 넘으면 그 로그인을 끝낸다(처음부터 다시). 2.0 fix-13 */
        private int maxSubmissions = 10;
        /**
         * 동시에 도는 비밀번호 해시(PBKDF2)의 수 — 로그인하지 않은 요청이 CPU 를 다 쓰지 못하게 한다(2.0 fix-13). 0 이면 코어 수의 절반(적어도 2)
         */
        private int maxConcurrentHashes = 0;
        /** 한 주소에서 온 실패를 감사에 적는 분당 상한 — 넘는 것은 답만 하고 적지 않는다(2.0 fix-13) */
        private int failureAuditPerMinute = 60;
    }

    @Getter @Setter
    public static class Password {
        private int minLength = 10;
        /** 대문자·소문자·숫자·특수문자 중 몇 종류 이상 */
        private int minClasses = 3;
        /** 재사용 금지 최근 개수 */
        private int history = 3;
    }

    @Getter @Setter
    public static class Lock {
        private int maxAttempts = 5;
        private long durationMinutes = 15;
    }

    @Getter @Setter
    public static class Mfa {
        /**
         * true 면 모든 계정이 첫 로그인에서 TOTP 를 등록하고 매번 코드를 낸다. false 면 서비스가 L2 이상을 청할 때와 이미 등록한 계정만 낸다
         */
        private boolean required = false;
        private String issuer = "Idem";
        /** 허용 시간 창(±스텝) */
        private int window = 1;
    }

    public PasswordRules passwordRules() {
        return new PasswordRules(password.getMinLength(), password.getMinClasses(), password.getHistory());
    }

    /** 임시 자격의 기간 — 적어도 한 시간. */
    public Duration onboarding() {
        return Duration.ofHours(Math.max(1, onboardingHours));
    }

    public int concurrentHashes() {
        int configured = login.getMaxConcurrentHashes();
        return configured > 0 ? configured : Math.max(2, Runtime.getRuntime().availableProcessors() / 2);
    }

    public Lockout lockout() {
        return new Lockout(lock.getMaxAttempts(), Duration.ofMinutes(lock.getDurationMinutes()));
    }

    public TotpCodes totp() {
        return new TotpCodes(mfa.getIssuer(), mfa.getWindow());
    }
}
