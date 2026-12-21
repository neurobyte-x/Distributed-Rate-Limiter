package com.neurobyte.ratelimiter.util;

import static org.assertj.core.api.Assertions.assertThat;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import com.neurobyte.ratelimiter.config.RateLimiterSecurityProperties;

class ClientIpResolverTest {
    @Test
    void ignoresForwardedHeadersWhenNoProxyIsTrusted() {
        var resolver = new ClientIpResolver(new RateLimiterSecurityProperties("LOCAL_DEMO", List.of()));
        var request = request("198.51.100.10", "203.0.113.99");
        assertThat(resolver.resolve(request)).isEqualTo("198.51.100.10");
    }

    @Test
    void resolvesFirstUntrustedHopThroughTrustedProxyChain() {
        var resolver = new ClientIpResolver(new RateLimiterSecurityProperties("LOCAL_DEMO", List.of("10.0.0.0/8")));
        var request = request("10.0.0.8", "203.0.113.9, 10.0.0.7");
        assertThat(resolver.resolve(request)).isEqualTo("203.0.113.9");
    }

    @Test
    void malformedForwardingChainFallsBackToImmediatePeer() {
        var resolver = new ClientIpResolver(new RateLimiterSecurityProperties("LOCAL_DEMO", List.of("10.0.0.0/8")));
        var request = request("10.0.0.8", "attacker, 10.0.0.7");
        assertThat(resolver.resolve(request)).isEqualTo("10.0.0.8");
    }

    private MockHttpServletRequest request(String peer, String forwarded) {
        var request = new MockHttpServletRequest();
        request.setRemoteAddr(peer);
        request.addHeader("X-Forwarded-For", forwarded);
        return request;
    }
}
