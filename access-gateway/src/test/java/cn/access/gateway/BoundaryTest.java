
package cn.access.gateway;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import org.junit.jupiter.api.Test;

class BoundaryTest {
	@Test
	void rejectAmbiguousPaths() {
		for (String path : java.util.List.of("/p//key", "/p/..", "/a%2Fb", "/a%255c", "/p/%2e%2e", "/a;v=1", "/a%00"))
			assertFalse(Boundary.valid(path));
		assertTrue(Boundary.valid("/p/studio-a/_next/static/js/chunk.js"));
	}

	@Test
	void isolateProof() {
		String key = "unit-test-only";
		String a = Policy.hmac(key, "proof:studio-a");
		String b = Policy.hmac(key, "proof:studio-b");
		assertNotEquals(Policy.hmac(a, "GET"), Policy.hmac(b, "GET"));
		assertNotEquals(Policy.hmac(a, "GET"), Policy.hmac(a, "PUT"));
	}
}
