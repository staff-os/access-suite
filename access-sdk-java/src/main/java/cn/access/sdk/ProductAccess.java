
package cn.access.sdk;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;

@Configuration(proxyBeanMethods = false)
public class ProductAccess {
	private final String audience;
	private final byte[] key;

	public ProductAccess(@Value("${RESOURCE_AUDIENCE}") String audience, @Value("${PROOF_KEY}") String key) {
		this.audience = audience;
		this.key = key.getBytes(StandardCharsets.UTF_8);
		if (this.key.length < 32) throw new IllegalArgumentException("产品校验密钥长度不足");
	}

	boolean accepts(Jwt j) {
		return j.getExpiresAt() != null && j.getSubject() != null && List.of(audience).equals(j.getAudience())
			&& "access-gateway".equals(j.getClaimAsString("azp"));
	}

	@Bean
	JwtDecoder resourceDecoder(@Value("${JWKS_URI}") String jwks, @Value("${ISSUER}") String issuer) {
		var jwt = NimbusJwtDecoder.withJwkSetUri(jwks).build();
		jwt.setJwtValidator(new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefaultWithIssuer(issuer),
			j -> accepts(j) ? OAuth2TokenValidatorResult.success() : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"))));
		return jwt;
	}

	@Bean
	SecurityFilterChain resourceChain(HttpSecurity security, JwtDecoder decoder) throws Exception {
		return security.headers(h -> h.frameOptions(f -> f.sameOrigin()).contentSecurityPolicy(c -> c.policyDirectives("frame-ancestors 'self'")))
			.csrf(c -> c.disable()).requestCache(c -> c.disable()).sessionManagement(c -> c.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.authorizeHttpRequests(a -> a.requestMatchers("/actuator/health").permitAll().anyRequest().authenticated())
			.oauth2ResourceServer(auth -> auth.jwt(j -> j.decoder(decoder))).build();
	}

	public Set<String> require(HttpServletRequest req, Jwt jwt, String action) {
		try {
			String instance = req.getHeader("X-Access-Instance"), path = req.getHeader("X-Access-Path"), when = req.getHeader("X-Access-Time"),
				sub = req.getHeader("X-Access-Subject"), grants = req.getHeader("X-Access-Actions");
			if (!audience.equals("resource-" + instance) || !req.getRequestURI().equals(path) || !jwt.getSubject().equals(sub)
				|| Math.abs(Instant.now().getEpochSecond() - Long.parseLong(when)) > 30) throw new AccessDeniedException("上下文无效");
			String canonical = String.join("\n", instance, req.getMethod(), path, req.getHeader("X-Request-Id"), when, sub, grants, jwt.getTokenValue());
			Mac m = Mac.getInstance("HmacSHA256");
			m.init(new SecretKeySpec(key, "HmacSHA256"));
			if (!MessageDigest.isEqual(m.doFinal(canonical.getBytes(StandardCharsets.UTF_8)), HexFormat.of().parseHex(req.getHeader("X-Access-Proof"))))
				throw new AccessDeniedException("签名不符");
			Set<String> actions = Set.copyOf(Arrays.asList(grants.split(",")));
			if (!actions.contains(action)) throw new AccessDeniedException("未授权");
			return actions;
		} catch (Exception e) {
			throw new AccessDeniedException("产品未授权");
		}
	}
}
