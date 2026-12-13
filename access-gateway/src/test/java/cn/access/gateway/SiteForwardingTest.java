
package cn.access.gateway;

import java.net.URI;
import java.net.InetSocketAddress;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import static org.junit.jupiter.api.Assertions.*;

class SiteForwardingTest {
	@Test
	void usesPinnedSiteOnly() {
		var req = MockServerHttpRequest.get("https://user.invalid/test").remoteAddress(new InetSocketAddress("192.0.2.5", 1100)).build();
		var filter = new SiteForwarding(URI.create("https://site.invalid:18443"));
		var input = new HttpHeaders();
		input.add("Forwarded", "proto=http");
		input.add("X-Forwarded-Proto", "http");
		input.add("X-Forwarded-Host", "user.invalid");
		input.add("X-Forwarded-Prefix", "/old");
		var out = filter.filter(input, MockServerWebExchange.from(req));
		assertNull(out.getFirst("Forwarded"));
		assertNull(out.getFirst("X-Forwarded-Prefix"));
		assertEquals("https", out.getFirst("X-Forwarded-Proto"));
		assertEquals("site.invalid", out.getFirst("X-Forwarded-Host"));
		assertEquals("18443", out.getFirst("X-Forwarded-Port"));
		assertEquals("192.0.2.5", out.getFirst("X-Forwarded-For"));
	}

	@Test
	void requiresTls() {
		assertThrows(IllegalArgumentException.class, () -> new SiteForwarding(URI.create("http://site.invalid")));
	}
}
