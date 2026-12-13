
package cn.access.gateway;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebSession;
import org.springframework.http.server.reactive.ServerHttpRequestDecorator;
import reactor.netty.http.server.HttpServerRequest;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;

@Component
public class Policy implements GlobalFilter, Ordered {
	private final Broker broker;
	private final EdgeConfig config;
	private volatile Map<String, String> versions = Map.of();
	private volatile long updated;

	public Policy(Broker broker, EdgeConfig config) {
		this.broker = broker;
		this.config = config;
	}

	@Override
	public int getOrder() {
		return -40;
	}

	@Scheduled(fixedDelay = 2000)
	public void refresh() {
		var items = broker.iam.get().uri("/internal/v1/routes").retrieve().bodyToMono(JsonNode.class).timeout(Duration.ofSeconds(4)).onErrorComplete().block();
		if (items == null) return;
		Map<String, String> next = new HashMap<>();
		for (var item : items) {
			String key = item.get("instance_key").asString();
			if (item.get("upstream").asString().equals(config.targets.get(key))) next.put(key, item.get("release").asString());
		}
		versions = Map.copyOf(next);
		updated = Broker.now();
	}

	static String hmac(String key, String payload) {
		try {
			Mac m = Mac.getInstance("HmacSHA256");
			m.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
			return HexFormat.of().formatHex(m.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
		} catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

	private void sanitize(HttpHeaders h, ServerWebExchange x, boolean identity) {
		new ArrayList<>(h.headerNames()).forEach(k -> {
			String name = k.toLowerCase(Locale.ROOT);
			if (name.startsWith("x-access-") || name.startsWith("x-forwarded") || name.startsWith("x-auth-") || name.startsWith("x-user")
				|| List.of("authorization", "forwarded", "proxy-authorization", "x-session-id", "x-subject", "x-real-ip", "x-original-url", "x-rewrite-url",
					"x-http-method-override").contains(name))
				h.remove(k);
		});
		h.remove("Cookie");
		if (identity) {
			List<String> cookies = new ArrayList<>();
			x.getRequest().getCookies().forEach((k, v) -> {
				if (k.startsWith("AUTH_") || k.startsWith("KC_") || k.startsWith("KEYCLOAK_")) for (var value : v)
					cookies.add(k + "=" + value.getValue());
			});
			if (!cookies.isEmpty()) h.set("Cookie", String.join("; ", cookies));
		}
		h.set("X-Request-Id", x.getAttribute("trace"));
	}

	private Mono<Void> forward(ServerWebExchange x, GatewayFilterChain chain, boolean identity, java.util.function.Consumer<HttpHeaders> inject) {
		var req = x.getRequest().mutate().headers(h -> {
			sanitize(h, x, identity);
			inject.accept(h);
		}).build();
		if (!identity) x.getResponse().beforeCommit(() -> {
			var out = x.getResponse().getHeaders();
			out.remove("Set-Cookie");
			out.remove("Access-Control-Allow-Origin");
			out.remove("Access-Control-Allow-Credentials");
			return Mono.empty();
		});
		return chain.filter(x.mutate().request(req).build());
	}

	Mono<JsonNode> decide(Map<String, ?> check) {
		return broker.iam.post().uri("/internal/v1/decisions").bodyValue(check).retrieve().bodyToMono(JsonNode.class).timeout(Duration.ofSeconds(6));
	}

	@Override
	public Mono<Void> filter(ServerWebExchange x, GatewayFilterChain chain) {
		Route route = x.getRequiredAttribute(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR);
		String id = route.getId();
		if (id.equals("identity") || id.equals("portal")) return forward(x, chain, id.equals("identity"), h -> {
		});
		return x.getSession().flatMap(s -> {
			if (!Broker.authenticated(s)) return Boundary.reject(x, 401);
			var req = x.getRequest();
			boolean ws = "websocket".equalsIgnoreCase(req.getHeaders().getUpgrade());
			boolean write = !List.of(HttpMethod.GET, HttpMethod.HEAD).contains(req.getMethod());
			if ((write || ws) && !EdgeConfig.ORIGIN.equals(req.getHeaders().getOrigin())) return Boundary.reject(x, 403);
			if (write && !s.getAttribute("csrf").equals(req.getHeaders().getFirst("X-Access-Csrf"))) return Boundary.reject(x, 403);
			if (id.equals("iam")) return broker.fresh(s).then(Mono.defer(() -> forward(x, chain, false, h -> {
				h.set("X-Access-Internal", EdgeConfig.KEY);
				h.set("X-Session-Id", s.getAttribute("sid"));
				h.set("X-Subject", s.getAttribute("sub"));
			})));
			String instance = id.substring("product-".length());
			String prefix = "/p/" + instance, raw = req.getURI().getRawPath();
			if (!raw.startsWith(prefix + "/")) return Boundary.reject(x, 404);
			String path = raw.substring(prefix.length()).replaceAll("(?i)%5b", "[").replaceAll("(?i)%5d", "]");
			String version = versions.get(instance);
			if (Broker.now() - updated > 8) return Boundary.reject(x, 503);
			if (version == null) return Boundary.reject(x, 404);
			Map<String, String> check = Map.of("sid", s.getAttribute("sid"), "sub", s.getAttribute("sub"), "instance", instance, "path", path, "release",
				version, "method", req.getMethod().name(), "requestId", x.getAttribute("trace"));
			return decide(check).flatMap(d -> {
				if (!d.get("allow").asBoolean()) return Boundary.reject(x, d.get("status").asInt());
				return broker.exchange(s, instance).flatMap(token -> {
					Mono<Void> proxy = forward(x, chain, false, h -> sign(h, check, d, token));
					if (!ws && !path.contains("chat-messages") && !path.endsWith("/run")
						&& !String.valueOf(req.getHeaders().getFirst("Accept")).contains("text/event-stream")) return proxy;
					// 协议升级后仅取消转发订阅不能可靠关闭客户端连接。复查失败时显式释放连接。
					Map<String, Object> again = new HashMap<>(check);
					again.put("recheck", true);
					HttpServerRequest nativeRequest = ServerHttpRequestDecorator.getNativeRequest(req);
					Mono<Boolean> revoked = Flux.interval(Duration.ofSeconds(10))
						.concatMap(n -> decide(again).map(item -> item.path("allow").asBoolean(false)).defaultIfEmpty(false).onErrorReturn(false))
						.filter(ok -> !ok).next();
					if (ws) {
						// WebSocket 握手可以先结束，监控与升级后的底层连接同寿命。
						nativeRequest.withConnection(connection -> {
							var channel = connection.channel();
							var monitor = revoked.subscribe(denied -> channel.close(), failure -> channel.close());
							channel.closeFuture().addListener(done -> monitor.dispose());
							x.getResponse().beforeCommit(() -> {
								var status = x.getResponse().getStatusCode();
								if (status != null && status.isError()) monitor.dispose();
								return Mono.empty();
							});
						});
						return proxy;
					}
					return Mono.firstWithSignal(proxy, revoked.then());
				});
			});
		});
	}

	void sign(HttpHeaders h, Map<String, String> req, JsonNode d, String token) {
		String key = req.get("instance"), when = Long.toString(Broker.now()), id = req.get("requestId");
		List<String> actions = new ArrayList<>();
		for (JsonNode a : d.get("actions"))
			actions.add(a.asString());
		String granted = String.join(",", actions), sub = req.get("sub");
		String msg = String.join("\n", key, req.get("method"), req.get("path"), id, when, sub, granted, token);
		h.setBearerAuth(token);
		h.set("X-Access-Instance", key);
		h.set("X-Access-Time", when);
		h.set("X-Access-Actions", granted);
		h.set("X-Access-Subject", sub);
		h.set("X-Access-Path", req.get("path"));
		h.set("X-Access-Proof", hmac(hmac(EdgeConfig.KEY, "proof:" + key), msg));
	}
}
