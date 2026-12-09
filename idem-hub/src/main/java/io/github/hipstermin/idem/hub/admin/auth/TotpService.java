package io.github.hipstermin.idem.hub.admin.auth;

import io.github.hipstermin.idem.hub.credential.TotpCodes;
import java.time.Duration;
import java.time.Instant;
import java.util.OptionalLong;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * TOTP (RFC 6238, HMAC-SHA1 · 6자리 · 30초) — 관리자 2단계 인증. 계산은 이용자 계정과 같이 쓰는 {@link TotpCodes} 에 있다
 * (2.0 PR-2.0-2f-1). 발급자 이름과 창은 {@code idem.hub.admin.mfa.*} 다. 비밀의 저장은 {@link AdminSecretCipher} 가 봉인한다.
 */
@Component
@RequiredArgsConstructor
public class TotpService {

    static final int DIGITS = TotpCodes.DIGITS;
    static final long STEP_SECONDS = TotpCodes.STEP_SECONDS;

    private final AdminProperties props;

    /** 새 비밀 (base32, 인증 앱에 그대로 입력 가능) */
    public String generateSecret() {
        return codes().generateSecret();
    }

    public String otpauthUri(String username, String secretBase32) {
        return codes().otpauthUri(username, secretBase32);
    }

    public boolean verify(String secretBase32, String code, Instant now) {
        return codes().verify(secretBase32, code, now);
    }

    /**
     * 코드가 맞는 시간 스텝(counter). 창(±window) 안에서 처음 맞는 스텝을 돌려주고, 안 맞으면 empty.
     *
     * <p>호출 쪽은 이 스텝을 {@link AdminSessionStore#consumeTotpStep} 로 1회 소비해야 한다 — RFC 6238 §5.2: 같은 OTP 의 두 번째 검증은
     * 받아들이면 안 된다(1.0.1, 3차 점검 M3 TOTP 재사용).
     */
    public OptionalLong matchedStep(String secretBase32, String code, Instant now) {
        return codes().matchedStep(secretBase32, code, now);
    }

    /** 창 안의 스텝이 소비 표시로 남아 있어야 하는 최대 시간 — (window+1) 스텝 뒤엔 어차피 검증이 안 된다 */
    Duration stepConsumptionTtl() {
        return codes().stepConsumptionTtl();
    }

    public String currentCode(String secretBase32, Instant now) {
        return codes().currentCode(secretBase32, now);
    }

    static String generate(byte[] key, long counter) {
        return TotpCodes.generate(key, counter);
    }

    private TotpCodes codes() {
        return new TotpCodes(props.getMfa().getIssuer(), props.getMfa().getWindow());
    }
}
