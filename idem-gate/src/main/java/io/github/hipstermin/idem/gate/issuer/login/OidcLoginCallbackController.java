package io.github.hipstermin.idem.gate.issuer.login;

import io.github.hipstermin.idem.common.crypto.CryptoProvider;
import io.github.hipstermin.idem.common.crypto.CryptoProviders;
import io.github.hipstermin.idem.gate.issuer.IssuerProperties;
import io.github.hipstermin.idem.gate.issuer.hub.HubGateway;
import io.github.hipstermin.idem.gate.issuer.hub.HubUnavailableException;
import io.github.hipstermin.idem.gate.issuer.hub.LoginOutcome;
import io.github.hipstermin.idem.gate.issuer.hub.UnknownLoginCodeException;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * hub 로그인 프런트가 브라우저를 돌려보내는 곳({@code docs/oidc-issuer-design.md} §3.1 의 5).
 *
 * <p>주소에 실려 오는 것은 왕복의 id 와 1회용 코드뿐이다. <b>로그인 결과도 오류도 주소로 받지 않는다</b> — 코드를 내부 API 로 바꾼 것만 믿는다
 * (주소는 브라우저를 쥔 사람이 고칠 수 있다). 이 브라우저가 시작한 왕복인지는 쿠키로 본다: 남이 시작한 로그인을 끼워 넣지 못한다.
 */
@RestController
@ConditionalOnProperty(name = "idem.gate.issuer.enabled", havingValue = "true")
public class OidcLoginCallbackController {

    public static final String PATH = "/oidc/login/callback";

    private static final Logger log = LoggerFactory.getLogger(OidcLoginCallbackController.class);

    private final HubGateway hub;
    private final LoginTxStore txs;
    private final LoginTxCookies cookies;
    private final IssuerProperties props;
    private final CryptoProvider crypto = CryptoProviders.current();

    public OidcLoginCallbackController(HubGateway hub, LoginTxStore txs, LoginTxCookies cookies, IssuerProperties props) {
        this.hub = hub;
        this.txs = txs;
        this.cookies = cookies;
        this.props = props;
    }

    @GetMapping(PATH)
    public ResponseEntity<Void> callback(@RequestParam("tx") String txId, @RequestParam(value = "code", required = false) String code,
                                         HttpServletRequest request) {
        try {
            return received(txId, code, request);
        } catch (LoginStoreUnavailableException e) {
            // 왕복을 읽거나 결과를 적을 수 없다 — 어느 RP 의 것인지도 모르므로 돌려보낼 곳이 없다. 같은 주소를 다시 열면 이어진다(코드를 아직 쓰지 않았다면)
            log.warn("로그인 왕복의 저장소에 닿지 않아 콜백을 처리하지 못했다: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).header(HttpHeaders.RETRY_AFTER, "5").build();
        }
    }

    private ResponseEntity<Void> received(String txId, String code, HttpServletRequest request) {
        LoginTx tx = txs.find(txId).orElse(null);
        String binding = cookies.read(request).get(txId);
        if (tx == null || binding == null || !crypto.constantTimeEquals(HubLoginEntryPoint.hash(crypto, binding), tx.bindingHash())) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).build();
        }
        if (tx.outcome() == null) {                          // 같은 콜백이 다시 와도 hub 에 다시 묻지 않는다
            if (code == null || code.isBlank()) {
                // code 가 없는 콜백 — hub 는 언제나 code 를 붙여 보낸다(거절도 code 로). 주소를 고친 요청이다: 모르는 code 와 같이 400 이고
                // 왕복은 건드리지 않는다. 종전에는 그 로그인을 server_error 로 끝냈다(4차 점검)
                return ResponseEntity.status(HttpStatus.BAD_REQUEST).build();
            }
            LoginOutcome outcome;
            try {
                outcome = outcome(tx, code);
            } catch (UnknownLoginCodeException e) {
                // 없는 코드 · 쓴 코드 · 다른 왕복의 코드 — 400 이다. 왕복은 건드리지 않는다: 진짜 코드를 든 콜백이 아직 올 수 있다
                log.warn("hub 가 모르는 코드로 콜백이 왔다 (client={})", tx.clientId());
                return ResponseEntity.status(HttpStatus.BAD_REQUEST).build();
            }
            txs.attach(txId, outcome);
        }
        return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(props.issuer() + "/oauth2/authorize?" + tx.query())).build();
    }

    private LoginOutcome outcome(LoginTx tx, String code) {
        try {
            return hub.consumeLogin(tx.id(), code);
        } catch (HubUnavailableException e) {
            log.warn("hub 에 닿지 않아 로그인 결과를 받지 못했다 (client={}): {}", tx.clientId(), e.getMessage());
            return LoginOutcome.error("temporarily_unavailable", null);
        }
    }
}
