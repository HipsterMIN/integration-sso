package io.github.hipstermin.idem.gate.issuer.authorization;

import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;

/** 인가 상태에 붙는 토큰의 종류 — 표의 열 묶음 하나씩이다. */
enum TokenKind {

    CODE("code"),
    ACCESS("access_token"),
    REFRESH("refresh_token"),
    ID_TOKEN("id_token");

    private final String type;

    TokenKind(String type) {
        this.type = type;
    }

    /** 프레임워크가 찾을 때 대는 토큰 종류. 우리가 두지 않는 종류({@code state}·{@code device_code}·{@code user_code})면 null. */
    static TokenKind of(OAuth2TokenType tokenType) {
        for (TokenKind kind : values()) {
            if (kind.type.equals(tokenType.getValue())) return kind;
        }
        return null;
    }
}
