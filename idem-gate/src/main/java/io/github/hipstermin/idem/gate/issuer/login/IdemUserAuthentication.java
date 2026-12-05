package io.github.hipstermin.idem.gate.issuer.login;

import java.util.List;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.FactorGrantedAuthority;

/**
 * hub 에서 로그인을 마친 이용자 — 발급 엔진이 보는 주체다. 이름은 이 서비스에 내주는 {@code sub}.
 *
 * <p>권한은 인증 수단 하나({@link FactorGrantedAuthority})다. Spring Security 7.2 는 ID 토큰의 {@code auth_time} 을
 * 주체의 {@code FactorGrantedAuthority} 발급 시각에서 얻는다 — 없으면 토큰 엔드포인트가 500 이다(설계 문서 §8).
 */
public class IdemUserAuthentication extends AbstractAuthenticationToken {

    private static final long serialVersionUID = 1L;

    private final UserLogin login;

    public IdemUserAuthentication(UserLogin login) {
        super(List.of(FactorGrantedAuthority.withFactor(login.providerCode()).issuedAt(login.authTime()).build()));
        this.login = login;
        setAuthenticated(true);
    }

    public UserLogin login() {
        return login;
    }

    @Override
    public Object getCredentials() {
        return "";
    }

    @Override
    public Object getPrincipal() {
        return login.subject();
    }

    @Override
    public String getName() {
        return login.subject();
    }
}
