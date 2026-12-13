
package cn.access.gateway;

import java.io.Serializable;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebSession;
import org.springframework.web.util.UriComponentsBuilder;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;

@RestController
public class Broker {
	private final WebClient idp = WebClient.builder().baseUrl(EdgeConfig.IDP).defaultHeader("X-Forwarded-Proto", "https").build();
	final WebClient iam = WebClient.builder().baseUrl(EdgeConfig.IAM).defaultHeader("X-Access-Internal", EdgeConfig.KEY).build();
	private final String client = "access-gateway";
	private final String callback = EdgeConfig.ORIGIN + "/auth/callback";
	private static final SecureRandom RANDOM = new SecureRandom();
	private static final Logger LOG = LoggerFactory.getLogger(Broker.class);
	private final NimbusReactiveJwtDecoder jwt = NimbusReactiveJwtDecoder.withJwkSetUri(EdgeConfig.IDP + EdgeConfig.PROTOCOL + "/certs").build();
	private final ReactiveStringRedisTemplate redis;
	private final Map<String, Mono<String>> pending = new ConcurrentHashMap<>();
	private final Map<String, Mono<Tokens>> refreshing = new ConcurrentHashMap<>();

	record Tokens(String access,String refresh,String id,long expires) implements Serializable {}

	public Broker(ReactiveStringRedisTemplate redis) {
		this.redis = redis;
		jwt.setJwtValidator(JwtValidators.createDefaultWithIssuer(EdgeConfig.ISSUER));
	}

	static String encode(byte[] bytes) {
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	static String random() {
		byte[] b = new byte[32];
		RANDOM.nextBytes(b);
		return encode(b);
	}

	static long now() {
		return Instant.now().getEpochSecond();
	}

	static ResponseStatusException denied() {
		return new ResponseStatusException(HttpStatus.UNAUTHORIZED);
	}

	static boolean authenticated(WebSession s) {
		Long end = s.getAttribute("end");
		return s.getAttribute("sub") != null && end != null && end > now();
	}

	static Mono<Void> redirect(ServerWebExchange x, String location) {
		x.getResponse().setStatusCode(HttpStatus.SEE_OTHER);
		x.getResponse().getHeaders().setLocation(URI.create(location));
		return x.getResponse().setComplete();
	}

	@GetMapping({ "/", "/portal" })
	public Mono<Void> home(ServerWebExchange x) {
		return redirect(x, "/portal/");
	}

	@GetMapping("/auth/login")
	public Mono<Void> login(ServerWebExchange x, WebSession s, @RequestParam(defaultValue = "") String next,
		@RequestParam(defaultValue = "false") boolean reauth) throws Exception {
		String verifier = random(), state = random(), nonce = random();
		String dest = next.matches("/portal/[#a-zA-Z0-9_./?=&-]{0,500}") && !next.contains("..") ? next : "/portal/";
		var attrs = s.getAttributes();
		attrs.put("verifier", verifier);
		attrs.put("nonce", nonce);
		attrs.put("state", state);
		attrs.put("next", dest);
		attrs.put("until", now() + 300);
		String digest = encode(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
		var url = UriComponentsBuilder.fromUriString(EdgeConfig.ORIGIN + EdgeConfig.PROTOCOL + "/auth").queryParam("client_id", client)
			.queryParam("response_type", "code").queryParam("scope", "openid profile email").queryParam("redirect_uri", callback).queryParam("state", state)
			.queryParam("nonce", nonce).queryParam("code_challenge", digest).queryParam("code_challenge_method", "S256");
		if (reauth) url.queryParam("prompt", "login");
		return redirect(x, url.build().encode().toUriString());
	}

	private Mono<JsonNode> grant(String type, String... params) {
		var body = new LinkedMultiValueMap<String, String>();
		body.set("client_id", client);
		body.set("client_secret", System.getenv("OIDC_SECRET"));
		body.set("grant_type", type);
		for (int i = 0; i < params.length; i += 2)
			body.set(params[i], params[i + 1]);
		return idp.post().uri(EdgeConfig.PROTOCOL + "/token").body(BodyInserters.fromFormData(body)).retrieve().bodyToMono(JsonNode.class)
			.timeout(Duration.ofSeconds(8)).doOnError(WebClientResponseException.class, e -> LOG.warn("身份服务拒绝请求 {} {}", type, e.getStatusCode().value()));
	}

	private Tokens tokens(JsonNode n) {
		return new Tokens(n.get("access_token").asString(), n.get("refresh_token").asString(), n.path("id_token").asString(""),
			now() + n.get("expires_in").asLong() - 25);
	}

	private Mono<Void> notifyIam(String operation, String sid, String subject) {
		return notifyIam(operation, sid, subject, "");
	}

	private Mono<Void> notifyIam(String operation, String sid, String subject, String idpSid) {
		return iam.post().uri("/internal/v1/" + operation)
			.bodyValue(Map.of("sid", sid, "sub", subject, "requestId", UUID.randomUUID().toString(), "idpSid", idpSid)).retrieve().toBodilessEntity()
			.timeout(Duration.ofSeconds(8)).then();
	}

	@GetMapping("/auth/callback")
	public Mono<Void> callback(ServerWebExchange x, WebSession s, @RequestParam String code, @RequestParam String state) {
		var a = s.getAttributes();
		if (!state.equals(a.remove("state")) || (Long) a.remove("until") < now()) return Mono.error(denied());
		String nonce = (String) a.remove("nonce"), verifier = (String) a.remove("verifier"), next = (String) a.remove("next");
		return grant("authorization_code", "code", code, "redirect_uri", callback, "code_verifier", verifier).map(this::tokens)
			.flatMap(t -> jwt.decode(t.id()).flatMap(j -> {
				if (!j.getAudience().contains(client) || j.getSubject() == null || !nonce.equals(j.getClaimAsString("nonce")) || j.getExpiresAt() == null)
					return Mono.error(denied());
				String sid = UUID.randomUUID().toString(), sub = j.getSubject(), kc = j.getClaimAsString("sid");
				Mono<Void> old = authenticated(s) ? notifyIam("close", s.getAttribute("sid"), s.getAttribute("sub")) : Mono.empty();
				if (kc == null || kc.isBlank()) return Mono.error(denied());
				return old.then(notifyIam("open", sid, sub, kc)).then(s.changeSessionId()).then(Mono.defer(() -> {
					a.clear();
					a.put("sid", sid);
					a.put("sub", sub);
					a.put("tokens", t);
					a.put("csrf", random());
					a.put("end", now() + 28800L);
					Mono<?> index = kc == null ? Mono.empty() : redis.opsForValue().set("access:kc:" + kc, sid + ":" + sub, Duration.ofHours(8));
					return index.then(Mono.defer(() -> redirect(x, next)));
				}));
			}));
	}

	@GetMapping("/auth/session")
	public Mono<Map<String, String>> session(WebSession s) {
		if (!authenticated(s)) return Mono.error(denied());
		return iam.post().uri("/internal/v1/decisions").bodyValue(Map.of("sid", s.getAttribute("sid"), "sub", s.getAttribute("sub"))).retrieve()
			.toBodilessEntity().timeout(Duration.ofSeconds(6)).thenReturn(Map.of("csrf", s.getAttribute("csrf")));
	}

	@PostMapping("/auth/logout")
	public Mono<Void> logout(ServerWebExchange x, WebSession s) {
		if (!authenticated(s)) return s.invalidate();
		if (!EdgeConfig.ORIGIN.equals(x.getRequest().getHeaders().getOrigin())
			|| !s.getAttribute("csrf").equals(x.getRequest().getHeaders().getFirst("X-Access-Csrf")))
			return Mono.error(new ResponseStatusException(HttpStatus.FORBIDDEN));
		Tokens t = s.getAttribute("tokens");
		var form = new LinkedMultiValueMap<String, String>();
		form.set("client_id", client);
		form.set("client_secret", System.getenv("OIDC_SECRET"));
		form.set("refresh_token", t.refresh());
		return notifyIam("close", s.getAttribute("sid"), s.getAttribute("sub")).then(
			idp.post().uri(EdgeConfig.PROTOCOL + "/logout").body(BodyInserters.fromFormData(form)).retrieve().toBodilessEntity().timeout(Duration.ofSeconds(6)))
			.then(Mono.defer(s::invalidate)).onErrorResume(e -> s.invalidate().then(Mono.error(e)));
	}

	Mono<Void> backchannel(String value) {
		return jwt.decode(value).flatMap(j -> {
			String kc = j.getClaimAsString("sid");
			if (kc == null || !j.getAudience().contains(client) || j.hasClaim("nonce") || j.getId() == null || j.getIssuedAt() == null
				|| Math.abs(j.getIssuedAt().getEpochSecond() - now()) > 180 || !j.hasClaim("events")
				|| !j.getClaimAsMap("events").containsKey("http://schemas.openid.net/event/backchannel-logout")) return Mono.error(denied());
			String key = "access:kc:" + kc;
			return redis.opsForValue().get(key).flatMap(row -> {
				String[] who = row.split(":", 2);
				return notifyIam("close", who[0], who[1]).then(redis.delete(key)).then();
			});
		});
	}

	Mono<Tokens> fresh(WebSession s) {
		Tokens t = s.getAttribute("tokens");
		if (t == null) return Mono.error(denied());
		if (t.expires() > now()) return Mono.just(t);
		String sid = s.getAttribute("sid");
		return refreshing
			.computeIfAbsent(sid,
				k -> grant("refresh_token", "refresh_token", t.refresh()).map(this::tokens)
					.onErrorMap(WebClientResponseException.BadRequest.class, e -> denied()).doFinally(signal -> refreshing.remove(k)).cache())
			.doOnNext(next -> s.getAttributes().put("tokens", next));
	}

	Mono<String> exchange(WebSession s, String instance) {
		String key = "access:resource:" + s.getAttribute("sid") + ":" + instance;
		return redis.opsForValue().get(key)
			.switchIfEmpty(Mono.defer(() -> pending.computeIfAbsent(key,
				k -> fresh(s).flatMap(t -> grant("urn:ietf:params:oauth:grant-type:token-exchange", "subject_token", t.access(), "subject_token_type",
					"urn:ietf:params:oauth:token-type:access_token", "requested_token_type", "urn:ietf:params:oauth:token-type:access_token", "audience",
					"resource-" + instance, "scope", "use-" + instance)).flatMap(n -> {
						String value = n.get("access_token").asString();
						return jwt.decode(value)
							.filter(j -> j.getSubject().equals(s.getAttribute("sub")) && j.getAudience().equals(java.util.List.of("resource-" + instance))
								&& j.getExpiresAt() != null)
							.switchIfEmpty(Mono.error(denied())).flatMap(j -> redis.opsForValue()
								.set(k, value, Duration.ofSeconds(Math.max(1, j.getExpiresAt().getEpochSecond() - now() - 25))).thenReturn(value));
					}).doFinally(signal -> pending.remove(k)).cache())));
	}
}
