package io.github.hipstermin.idem.hub.admin.auth;

import io.github.hipstermin.idem.hub.credential.PasswordRules;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 관리자 비밀번호 정책 — 길이·문자 종류·사용자명 포함 금지·최근 N개 재사용 금지. 규칙과 해시는 이용자 계정과 같이 쓰는
 * {@link PasswordRules} 에 있다(2.0 PR-2.0-2f-1). 수는 {@code idem.hub.admin.password.*} 다.
 */
@Component
@RequiredArgsConstructor
public class PasswordPolicy {

    private final AdminProperties props;

    /** @return 위반 목록 (비면 통과) */
    public List<String> violations(String password, String username, List<String> recentHashes) {
        return rules().violations(password, username, recentHashes);
    }

    public String hash(String password) { return rules().hash(password); }

    public boolean matches(String password, String hash) { return rules().matches(password, hash); }

    private PasswordRules rules() {
        AdminProperties.Password p = props.getPassword();
        return new PasswordRules(p.getMinLength(), p.getMinClasses(), p.getHistory());
    }
}
