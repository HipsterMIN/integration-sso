package io.github.hipstermin.idem.hub.oidc.session;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import io.github.hipstermin.idem.hub.fe.session.FeSessionEnded;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

@ExtendWith(MockitoExtension.class)
@DisplayName("세션 종료 → gate 에 알릴 큐 (2.0 PR-2.0-2e-1) — 표준 OIDC 로그인이 나간 세션만, 누가 끝냈을 때만")
class OidcSessionEndNotifierTest {

    @Mock OidcSessionEndQueue queue;
    @Mock OidcSessionEndRelay relay;
    @Mock ObjectProvider<OidcSessionEndRelay> relays;
    OidcSessionEndNotifier sut;

    @BeforeEach
    void setUp() {
        sut = new OidcSessionEndNotifier(queue, relays);
    }

    @Test
    @DisplayName("표준 OIDC 로그인이 나간 세션이 끝나면 큐에 넣고 릴레이를 깨운다 — 까닭이 함께 간다")
    void oidcSessionIsQueuedAndRelayWoken() {
        given(queue.enqueue(eq("sid-1"), eq("u1"), eq("WITHDRAWN"), any())).willReturn("row-1");
        org.mockito.Mockito.doAnswer(inv -> {
            inv.<java.util.function.Consumer<OidcSessionEndRelay>>getArgument(0).accept(relay);
            return null;
        }).when(relays).ifAvailable(any());

        sut.on(new FeSessionEnded("sid-1", "u1", "WITHDRAWN", true));

        verify(queue).enqueue(eq("sid-1"), eq("u1"), eq("WITHDRAWN"), any());
        verify(relay).wake();
    }

    @Test
    @DisplayName("Handoff 로만 쓴 세션 · sid 가 없는 세션 · 수명이 다해 치운 세션은 알리지 않는다")
    void othersAreNotQueued() {
        sut.on(new FeSessionEnded("sid-1", "u1", FeSessionEnded.LOGOUT, false));
        sut.on(new FeSessionEnded(null, "u1", FeSessionEnded.LOGOUT, true));
        sut.on(new FeSessionEnded("sid-1", "u1", FeSessionEnded.EXPIRED, true));

        verifyNoInteractions(queue, relays);
    }

    @Test
    @DisplayName("큐에 넣지 못했으면 깨우지 않는다 — 세션 종료는 그대로 간다(예외를 내지 않는다)")
    void enqueueFailureIsQuiet() {
        given(queue.enqueue(anyString(), anyString(), anyString(), any())).willReturn(null);

        sut.on(new FeSessionEnded("sid-1", "u1", FeSessionEnded.LOGOUT, true));

        verify(relays, never()).ifAvailable(any());
    }
}
