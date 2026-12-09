package io.github.hipstermin.idem.hub.login;

import static io.github.hipstermin.idem.hub.login.LoginPages.esc;

/**
 * 아이디 · 비밀번호 로그인의 화면(2.0 PR-2.0-2f-2) — 스크립트 없는 HTML 이다(로그인 프런트의 CSP 가 스크립트를 허용하지 않는다).
 * form 은 hub 자신에게만 보낸다. 화면에 넣는 값은 모두 {@link LoginPages#esc} 를 지난다.
 */
final class LocalLoginPages {

    private LocalLoginPages() {}

    /** @param action form 을 보낼 주소(hub 자신) */
    static String password(String action, String tx, String message) {
        return head("Idem 로그인") + "<h1>Idem 로그인</h1>" + notice(message)
                + "<form method=\"post\" action=\"" + esc(action) + "\">" + hidden(tx)
                + "<p><label>아이디 <input type=\"text\" name=\"username\" autocomplete=\"username\" autocapitalize=\"none\" spellcheck=\"false\""
                + " maxlength=\"64\" required autofocus></label></p>"
                + "<p><label>비밀번호 <input type=\"password\" name=\"password\" autocomplete=\"current-password\" maxlength=\"256\" required></label></p>"
                + "<p><button type=\"submit\">로그인</button></p></form></body></html>";
    }

    static String changePassword(String action, String tx, String message) {
        return head("Idem 비밀번호 변경") + "<h1>비밀번호를 바꿔야 합니다</h1>"
                + "<p>임시 비밀번호로 로그인했습니다. 계속하려면 새 비밀번호를 정하세요.</p>" + notice(message)
                + "<form method=\"post\" action=\"" + esc(action) + "\">" + hidden(tx)
                + "<p><label>새 비밀번호 <input type=\"password\" name=\"newPassword\" autocomplete=\"new-password\" maxlength=\"256\" required autofocus></label></p>"
                + "<p><label>새 비밀번호 확인 <input type=\"password\" name=\"confirmPassword\" autocomplete=\"new-password\" maxlength=\"256\" required></label></p>"
                + "<p><button type=\"submit\">바꾸고 계속</button></p></form></body></html>";
    }

    /**
     * @param secret     등록 화면이면 인증 앱에 넣을 키(base32), 검증 화면이면 null
     * @param otpauthUri 등록 화면이면 인증 앱을 여는 주소
     */
    static String totp(String action, String tx, String secret, String otpauthUri, String message) {
        StringBuilder sb = new StringBuilder();
        if (secret != null) {
            sb.append(head("Idem 2단계 인증 등록")).append("<h1>2단계 인증 등록</h1>")
              .append("<p>인증 앱에 아래 키를 등록하고, 앱에 보이는 6자리 코드를 입력하세요.</p>")
              .append("<p>키: <code>").append(esc(secret)).append("</code></p>");
            if (otpauthUri != null) {
                sb.append("<p><a href=\"").append(esc(otpauthUri)).append("\">인증 앱으로 열기</a></p>");
            }
        } else {
            sb.append(head("Idem 2단계 인증")).append("<h1>2단계 인증</h1>").append("<p>인증 앱에 보이는 6자리 코드를 입력하세요.</p>");
        }
        sb.append(notice(message))
          .append("<form method=\"post\" action=\"").append(esc(action)).append("\">").append(hidden(tx))
          .append("<p><label>코드 <input type=\"text\" name=\"code\" inputmode=\"numeric\" pattern=\"[0-9]{6}\" maxlength=\"6\"")
          .append(" autocomplete=\"one-time-code\" required autofocus></label></p>")
          .append("<p><button type=\"submit\">확인</button></p></form></body></html>");
        return sb.toString();
    }

    static String gone(String message) {
        return head("Idem 로그인") + "<h1>로그인을 이어 갈 수 없습니다</h1><p>" + esc(message) + "</p></body></html>";
    }

    private static String notice(String message) {
        return message == null || message.isBlank() ? "" : "<p role=\"alert\"><strong>" + esc(message) + "</strong></p>";
    }

    private static String hidden(String tx) {
        return "<input type=\"hidden\" name=\"tx\" value=\"" + esc(tx) + "\">";
    }

    private static String head(String title) {
        return "<!doctype html><html lang=\"ko\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
                + "<title>" + esc(title) + "</title></head><body>";
    }
}
