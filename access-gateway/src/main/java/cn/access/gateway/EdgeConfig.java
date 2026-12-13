
package cn.access.gateway;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.session.data.redis.config.annotation.web.server.EnableRedisWebSession;
import org.springframework.web.server.session.CookieWebSessionIdResolver;
import org.springframework.web.server.session.WebSessionIdResolver;
import tools.jackson.databind.ObjectMapper;

@Configuration
@EnableScheduling
@EnableRedisWebSession(maxInactiveIntervalInSeconds = 1800, redisNamespace = "access:browser")
public class EdgeConfig {
	static final String ORIGIN = System.getenv("ORIGIN");
	static final String REALM = "/idp/realms/access";
	static final String PROTOCOL = REALM + "/protocol/openid-connect";
	static final String ISSUER = ORIGIN + REALM;
	static final String IDP = "http://acs-idp:8080";
	static final String IAM = "http://acs-iam:8080";
	static final String KEY = System.getenv("INTERNAL_KEY");
	static final String COOKIE = "__Host-Access";
	final Map<String, String> targets = new LinkedHashMap<>();

	public EdgeConfig(ObjectMapper json) {
		json.readTree(System.getenv("UPSTREAMS")).properties().forEach(kv -> {
			var uri = URI.create(kv.getValue().asString());
			if (!kv.getKey().matches("[a-z][a-z0-9-]{1,47}") || uri.getHost() == null || uri.getUserInfo() != null || !uri.getPath().isEmpty()
				|| !java.util.Set.of("lb", "http", "https").contains(uri.getScheme())) throw new IllegalArgumentException("无效上游");
			targets.put(kv.getKey(), uri.toString());
		});
	}

	@Bean
	WebSessionIdResolver sessionIds() {
		var r = new CookieWebSessionIdResolver();
		r.setCookieName(COOKIE);
		r.addCookieInitializer(c -> c.path("/").sameSite("Lax").secure(true).httpOnly(true));
		return r;
	}

	@Bean
	RouteLocator routes(RouteLocatorBuilder builder) {
		var b = builder.routes();
		b.route("identity",
			r -> r
				.path(PROTOCOL + "/auth", PROTOCOL + "/logout", PROTOCOL + "/logout/**", REALM + "/login-actions/**",
					REALM + "/.well-known/openid-configuration", PROTOCOL + "/certs", REALM + "/protocol/openid-connect/3p-cookies/**", "/idp/resources/**")
				.uri(IDP));
		b.route("portal", r -> r.path("/portal/**").uri("http://acs-portal"));
		b.route("iam", r -> r.path("/api/iam/v1/**", "/api/portal/v1/**").uri(IAM));
		targets.forEach(
			(key, url) -> b.route("product-" + key, r -> r.path("/p/" + key + "/**").filters(f -> key.equals("example") ? f.stripPrefix(2) : f).uri(url)));
		return b.build();
	}
}
