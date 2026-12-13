
package cn.access.sdk;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.jwt.Jwt;

class ProductAccessTest {
	final ProductAccess access = new ProductAccess("resource-example", "12345678901234567890123456789012");

	Jwt jwt(List<String> audience, String client) {
		return Jwt.withTokenValue("local").subject("dev").header("alg", "RS256").issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(120))
			.audience(audience).claim("azp", client).build();
	}

	@Test
	void onlyOwnAudience() {
		assertTrue(access.accepts(jwt(List.of("resource-example"), "access-gateway")));
		assertFalse(access.accepts(jwt(List.of("resource-example", "resource-studio-a"), "access-gateway")));
		assertFalse(access.accepts(jwt(List.of("resource-example"), "other")));
	}

	@Test
	void missingProofRejected() {
		var req = new MockHttpServletRequest("GET", "/api/report");
		var j = jwt(List.of("resource-example"), "access-gateway");
		assertThrows(AccessDeniedException.class, () -> access.require(req, j, "example.report.read"));
	}
}
