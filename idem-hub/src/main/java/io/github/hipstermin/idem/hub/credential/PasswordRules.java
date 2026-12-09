package io.github.hipstermin.idem.hub.credential;

import io.github.hipstermin.idem.common.util.ApiKeyHashUtil;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 비밀번호의 규칙과 해시(2.0 PR-2.0-2f-1) — 관리자 계정과 이용자 계정이 같이 쓴다. 수는 쓰는 쪽이 준다.
 *
 * <p>규칙: 길이 · 문자 종류 · 사용자명 포함 금지 · 최근 N개 재사용 금지. 해시는 PBKDF2-HMAC-SHA256 310,000회({@link ApiKeyHashUtil}).
 *
 * @param minLength  가장 짧은 길이
 * @param minClasses 대문자 · 소문자 · 숫자 · 특수문자 중 몇 종류 이상
 * @param history    재사용을 막는 최근 비밀번호의 수
 */
public record PasswordRules(int minLength, int minClasses, int history) {

    /** @return 위반 목록(비면 통과). 부르는 쪽이 더 보탤 수 있는 목록이다 */
    public List<String> violations(String password, String username, List<String> recentHashes) {
        List<String> v = new ArrayList<>();
        if (password == null || password.length() < minLength) {
            v.add("길이 " + minLength + "자 이상");
        }
        if (password != null) {
            int classes = 0;
            if (password.chars().anyMatch(Character::isUpperCase)) classes++;
            if (password.chars().anyMatch(Character::isLowerCase)) classes++;
            if (password.chars().anyMatch(Character::isDigit)) classes++;
            if (password.chars().anyMatch(c -> !Character.isLetterOrDigit(c) && !Character.isWhitespace(c))) classes++;
            if (classes < minClasses) {
                v.add("대문자·소문자·숫자·특수문자 중 " + minClasses + "종류 이상");
            }
            if (username != null && username.length() >= 3 && password.toLowerCase(Locale.ROOT).contains(username.toLowerCase(Locale.ROOT))) {
                v.add("사용자명을 포함할 수 없음");
            }
            if (recentHashes != null) {
                for (String h : recentHashes) {
                    if (ApiKeyHashUtil.verify(password, h)) { v.add("최근 " + history + "개 비밀번호 재사용 불가"); break; }
                }
            }
        }
        return v;
    }

    public String hash(String password) { return ApiKeyHashUtil.hash(password); }

    public boolean matches(String password, String hash) { return ApiKeyHashUtil.verify(password, hash); }
}
