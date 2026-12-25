package io.github.hipstermin.idem.hub.login;

import io.github.hipstermin.idem.hub.consent.ConsentItem;
import java.util.List;

/**
 * 1.1 코어 로그인 프런트의 최소 HTML — 제공자 선택·동의·오류 세 화면. 2.0(PR-2.0-2e-3)부터 로그아웃 프런트의 화면도 여기 있다
 * (확인 · 끝남 · 거절 · 오류).
 *
 * <p>hub 의 CSP 는 {@code default-src 'none'} 이라 인라인 스타일·스크립트를 쓰지 않는다(링크·form 만). 값은 모두 이스케이프한다.
 * 운영기관이 자기 화면을 원하면 이 화면들 대신 자기 프런트에서 같은 URL 계약을 쓰면 된다(개발자 가이드 §6.1).
 */
final class LoginPages {

    private LoginPages() {}

    record ProviderLink(String code, String label, String href) {}

    static String chooser(String serviceName, List<ProviderLink> providers) {
        StringBuilder sb = new StringBuilder();
        sb.append(head("Idem 로그인"))
          .append("<h1>Idem 로그인</h1>")
          .append("<p>").append(esc(serviceName)).append(" 에 로그인합니다. 인증 방법을 고르세요.</p><ul>");
        for (ProviderLink p : providers) {
            sb.append("<li><a href=\"").append(esc(p.href())).append("\">").append(esc(p.label())).append("</a></li>");
        }
        sb.append("</ul></body></html>");
        return sb.toString();
    }

    /**
     * 1.1 동의 카탈로그 — 미동의 항목을 보여 주고 같은 경로({@code actionUrl})로 form POST 한다.
     * 체크박스 {@code agree=<versionId>}(여러 개), 숨은 {@code req}, 거부는 {@code decline=1}. 링크는 http(s) 만 그린다.
     */
    static String consent(String serviceName, String actionUrl, String requestId, List<ConsentItem> items, String error) {
        StringBuilder sb = new StringBuilder();
        sb.append(head("Idem 서비스 이용 동의"))
          .append("<h1>서비스 이용 동의</h1>")
          .append("<p>").append(esc(serviceName)).append(" 을(를) 이용하려면 아래 항목에 동의해야 합니다. 필수 항목에 동의하지 않으면 로그인이 완료되지 않습니다.</p>");
        if (error != null && !error.isBlank()) {
            sb.append("<p><strong>").append(esc(error)).append("</strong></p>");
        }
        sb.append("<form method=\"post\" action=\"").append(esc(actionUrl)).append("\">")
          .append("<input type=\"hidden\" name=\"req\" value=\"").append(esc(requestId)).append("\">")
          .append("<ul>");
        for (ConsentItem it : items) {
            sb.append("<li><label><input type=\"checkbox\" name=\"agree\" value=\"").append(esc(it.versionId())).append("\"> ")
              .append(esc(it.title() != null ? it.title() : it.consentType()))
              .append(it.required() ? " (필수)" : " (선택)");
            if (it.versionTag() != null && !it.versionTag().isBlank()) {
                sb.append(" <small>").append(esc(it.versionTag())).append("</small>");
            }
            sb.append("</label>");
            if (isHttpUrl(it.contentUrl())) {
                sb.append(" <a href=\"").append(esc(it.contentUrl())).append("\" target=\"_blank\" rel=\"noopener\">전문 보기</a>");
            }
            sb.append("</li>");
        }
        sb.append("</ul>")
          .append("<p><button type=\"submit\">동의하고 계속</button> ")
          .append("<button type=\"submit\" name=\"decline\" value=\"1\">동의하지 않음</button></p>")
          .append("</form></body></html>");
        return sb.toString();
    }

    static String error(String code, String message, String correlationId) {
        return head("Idem 로그인 오류")
                + "<h1>로그인을 진행할 수 없습니다</h1>"
                + "<p>" + esc(message) + "</p>"
                + "<p><small>오류 코드 " + esc(code) + (correlationId != null ? " · 추적 ID " + esc(correlationId) : "") + "</small></p>"
                + "</body></html>";
    }

    /**
     * 2.0 (PR-2.0-2d-2): form 제출(동의 화면) 뒤에 다른 출처로 넘어갈 때의 중간 화면 — <b>새 탐색</b>으로 넘긴다.
     *
     * <p>Chromium 은 form 제출 뒤의 리다이렉트 사슬 전체에 그 화면의 CSP {@code form-action} 을 적용한다(1.1.1 G2-4 에서 겪은 것).
     * 표준 OIDC 에서는 그 사슬이 hub → gate → 기관 RP(그리고 RP 가 더 보내는 곳)로 이어져, 허용할 출처를 다 알 수 없다.
     * 사슬을 여기서 끊으면 그 뒤는 form 제출이 아니다. 스크립트는 쓰지 않는다(이 화면의 CSP 는 스크립트를 허용하지 않는다).
     */
    static String proceed(String url) {
        return "<!doctype html><html lang=\"ko\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
                + "<meta http-equiv=\"refresh\" content=\"0;url=" + esc(url) + "\">"
                + "<title>Idem 로그인</title></head><body>"
                + "<p>서비스로 돌아갑니다. 화면이 넘어가지 않으면 <a href=\"" + esc(url) + "\">계속</a>을 누르세요.</p>"
                + "</body></html>";
    }

    // ── 2.0 (PR-2.0-2e-3): 로그아웃 프런트 ───────────────────────────────────────

    /**
     * "로그아웃하시겠습니까?" — 같은 경로({@code actionUrl})로 form POST 한다. 숨은 {@code req}, 거절은 {@code decline=1}.
     *
     * @param serviceName 로그아웃을 청한 서비스의 이름. 모르면 null — 서비스를 말하지 않는다
     */
    static String logoutConfirm(String serviceName, String actionUrl, String requestId) {
        StringBuilder sb = new StringBuilder();
        sb.append(head("Idem 로그아웃"))
          .append("<h1>로그아웃하시겠습니까?</h1>");
        if (serviceName != null && !serviceName.isBlank()) {
            sb.append("<p>").append(esc(serviceName)).append(" 에서 로그아웃을 요청했습니다.</p>");
        }
        sb.append("<p>로그아웃하면 Idem 으로 로그인한 다른 서비스에서도 로그아웃됩니다.</p>")
          .append("<form method=\"post\" action=\"").append(esc(actionUrl)).append("\">")
          .append("<input type=\"hidden\" name=\"req\" value=\"").append(esc(requestId)).append("\">")
          .append("<p><button type=\"submit\">로그아웃</button> ")
          .append("<button type=\"submit\" name=\"decline\" value=\"1\">취소</button></p>")
          .append("</form></body></html>");
        return sb.toString();
    }

    /** 브로커 로그인은 끝났는데 돌아갈 서비스가 없다(로그인 프런트를 거치지 않고 시작했다) — 2.0 fix-16. */
    static String signedIn() {
        return head("Idem 로그인")
                + "<h1>로그인되었습니다</h1>"
                + "<p>이용하려는 서비스로 돌아가 다시 시작하세요. 이 창은 닫아도 됩니다.</p>"
                + "</body></html>";
    }

    static String loggedOut() {
        return head("Idem 로그아웃")
                + "<h1>로그아웃되었습니다</h1>"
                + "<p>이 창을 닫아도 됩니다.</p>"
                + "</body></html>";
    }

    static String logoutDeclined() {
        return head("Idem 로그아웃")
                + "<h1>로그아웃하지 않았습니다</h1>"
                + "<p>로그인 상태가 그대로입니다. 이 창을 닫거나 서비스로 돌아가세요.</p>"
                + "</body></html>";
    }

    static String logoutError(String code, String message, String correlationId) {
        return head("Idem 로그아웃 오류")
                + "<h1>로그아웃을 진행할 수 없습니다</h1>"
                + "<p>" + esc(message) + "</p>"
                + "<p><small>오류 코드 " + esc(code) + (correlationId != null ? " · 추적 ID " + esc(correlationId) : "") + "</small></p>"
                + "</body></html>";
    }

    private static String head(String title) {
        return "<!doctype html><html lang=\"ko\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
                + "<title>" + esc(title) + "</title></head><body>";
    }

    static boolean isHttpUrl(String s) {
        if (s == null) return false;
        String lower = s.trim().toLowerCase(java.util.Locale.ROOT);
        return lower.startsWith("https://") || lower.startsWith("http://");
    }

    static String esc(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length() + 16);
        for (char c : s.toCharArray()) {
            switch (c) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '"' -> sb.append("&quot;");
                case '\'' -> sb.append("&#39;");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }
}
