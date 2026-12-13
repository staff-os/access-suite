
package cn.access.iam;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.web.util.pattern.PathPatternParser;

class CatalogueTest {
	Catalogue.Rule rule(String path, String action) {
		return new Catalogue.Rule("GET", new PathPatternParser().parse(path), action);
	}

	@Test
	void explicitRouteWins() {
		var all = List.of(rule("/agents/{id}", "read"), rule("/agents/keys", "grant"));
		assertEquals("grant", Catalogue.action(all, "GET", "/agents/keys"));
		assertEquals("read", Catalogue.action(all, "GET", "/agents/abc"));
		assertNull(Catalogue.action(all, "PUT", "/agents/keys"));
		assertNull(Catalogue.action(all, "GET", "/agents/abc/debug"));
	}

	@Test
	void ambiguousRouteRefused() {
		var all = List.of(rule("/agents/{id}", "read"), rule("/agents/{other}", "grant"));
		assertNull(Catalogue.action(all, "GET", "/agents/abc"));
	}

	@Test
	void validation() {
		for (String p : List.of("https://external", "../a", "/p//a", "/a%2f", "/foo;bar", "/test?key"))
			assertFalse(Catalogue.safePath(p));
	}
}
