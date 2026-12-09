package io.github.hipstermin.idem.hub.localaccount;

import io.github.hipstermin.idem.hub.credential.PasswordRules;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** 이용자용 아이디 · 비밀번호 계정의 설정 {@code idem.hub.local-account.*}(2.0 PR-2.0-2f-1). 기본값은 관리자 계정과 같다. */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "idem.hub.local-account")
public class LocalAccountProperties {

    private Password password = new Password();

    @Getter @Setter
    public static class Password {
        private int minLength = 10;
        /** 대문자·소문자·숫자·특수문자 중 몇 종류 이상 */
        private int minClasses = 3;
        /** 재사용 금지 최근 개수 */
        private int history = 3;
    }

    public PasswordRules passwordRules() {
        return new PasswordRules(password.getMinLength(), password.getMinClasses(), password.getHistory());
    }
}
