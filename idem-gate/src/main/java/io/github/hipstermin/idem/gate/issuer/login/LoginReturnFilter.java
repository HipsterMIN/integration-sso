package io.github.hipstermin.idem.gate.issuer.login;

import io.github.hipstermin.idem.common.crypto.CryptoProvider;
import io.github.hipstermin.idem.gate.issuer.hub.LoginOutcome;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * hub 로그인 프런트를 다녀온 인가 요청에 <b>그 한 번만</b> 주체를 붙인다({@code docs/oidc-issuer-design.md} §3.1 의 6).
 * gate 는 브라우저 세션을 갖지 않는다 — 다음 인가 요청은 다시 hub 를 다녀온다(hub 의 세션이 살아 있으면 화면 없이 돌아온다).
 *
 * <p>로그인 결과를 쓰는 조건 넷: 이 브라우저가 시작한 왕복이다(쿠키) · hub 의 결과가 붙어 있다 · 지금 요청이 떠날 때의 그 요청이다 ·
 * 아직 쓰이지 않았다(꺼내면서 지운다). 결과가 오류면 요청 속성에 둔다 — {@link AuthorizationRequestRules} 가 RP 에 돌려보낸다.
 *
 * <p>프레임워크의 사전 검증보다 앞에 있어야 한다: 프레임워크는 사전 검증에서 그때의 주체를 요청에 묶고, 코드를 내줄 때 그 주체를 쓴다.
 */
public class LoginReturnFilter extends OncePerRequestFilter {

    private final RequestMatcher authorizationEndpoint;
    private final LoginTxStore txs;
    private final LoginTxCookies cookies;
    private final CryptoProvider crypto;
    private final SecurityContextHolderStrategy contexts = SecurityContextHolder.getContextHolderStrategy();

    public LoginReturnFilter(RequestMatcher authorizationEndpoint, LoginTxStore txs, LoginTxCookies cookies, CryptoProvider crypto) {
        this.authorizationEndpoint = authorizationEndpoint;
        this.txs = txs;
        this.cookies = cookies;
        this.crypto = crypto;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (authorizationEndpoint.matches(request)) {
            completedLogin(request, response).ifPresent(outcome -> {
                if (outcome.succeeded()) {
                    SecurityContext context = contexts.createEmptyContext();
                    context.setAuthentication(new IdemUserAuthentication(outcome.login()));
                    contexts.setContext(context);
                } else {
                    request.setAttribute(AuthorizationRequestRules.LOGIN_ERROR, outcome);
                }
            });
        }
        chain.doFilter(request, response);
    }

    private Optional<LoginOutcome> completedLogin(HttpServletRequest request, HttpServletResponse response) {
        Map<String, String> pending = cookies.read(request);
        if (pending.isEmpty()) return Optional.empty();
        String query = AuthorizationQuery.canonical(request.getParameterMap());
        for (Map.Entry<String, String> cookie : pending.entrySet()) {
            LoginTx tx = txs.find(cookie.getKey()).orElse(null);
            if (tx == null || tx.outcome() == null || !tx.query().equals(query)
                    || !crypto.constantTimeEquals(HubLoginEntryPoint.hash(crypto, cookie.getValue()), tx.bindingHash())) {
                continue;
            }
            Optional<LoginTx> taken = txs.take(tx.id());                     // 한 번만 — 같은 요청이 둘이 와도 한쪽만 받는다
            if (taken.isEmpty() || taken.get().outcome() == null) continue;
            response.addHeader(HttpHeaders.SET_COOKIE, cookies.expire(tx.id()));
            return Optional.of(taken.get().outcome());
        }
        return Optional.empty();
    }
}
