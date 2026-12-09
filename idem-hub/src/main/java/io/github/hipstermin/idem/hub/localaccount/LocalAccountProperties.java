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

    @Getter @Setter
    public static class Login {
        /** 인증 수단 {@code LOCAL_PASSWORD} 와 그 화면을 켠다. 꺼 두면 계정 관리만 된다 */
        private boolean enabled = false;
        /** 로그인 한 건(아이디를 넣는 화면부터 서비스로 돌아가기까지)에 주는 시간(초) */
        private long txSeconds = 600;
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

    public Lockout lockout() {
        return new Lockout(lock.getMaxAttempts(), Duration.ofMinutes(lock.getDurationMinutes()));
    }

    public TotpCodes totp() {
        return new TotpCodes(mfa.getIssuer(), mfa.getWindow());
    }
}
