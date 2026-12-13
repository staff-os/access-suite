
package cn.access.gateway;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;
import reactor.netty.DisposableServer;
import reactor.netty.http.server.HttpServer;

@Component
@Order(-200)
public class Boundary implements WebFilter {
	private static final Logger LOG = LoggerFactory.getLogger(Boundary.class);
	private final String host = URI.create(EdgeConfig.ORIGIN).getAuthority();
	@Value("${access.rate-limit:180}")
	int limit;
	final ConcurrentHashMap<String, Window> rates = new ConcurrentHashMap<>();

	record Window(long second, AtomicInteger count) {
	}

	@Bean(destroyMethod = "disposeNow")
	DisposableServer callbackServer(Broker broker) {
		return HttpServer.create().port(8081).route(r -> r.post("/internal/logout", (req, res) -> req.receive().aggregate().asString().flatMap(body -> {
			if (!body.startsWith("logout_token=") || body.length() > 16384) return res.status(400).send().then();
			String token = URLDecoder.decode(body.substring(13), StandardCharsets.UTF_8);
			return broker.backchannel(token).then(res.status(200).send().then()).onErrorResume(e -> res.status(400).send().then());
		}))).bindNow();
	}

	static Mono<Void> reject(ServerWebExchange x, int status) {
		var r = x.getResponse();
		if (r.isCommitted()) return Mono.error(new IllegalStateException("响应已提交"));
		r.setRawStatusCode(status);
		r.getHeaders().set("Content-Type", "application/json;charset=UTF-8");
		String message = switch (status) {
			case 401 -> "请重新登录";
			case 403 -> "没有访问权限";
			case 404 -> "未登记或已停用";
			case 429 -> "请求过于频繁";
			case 503 -> "服务暂不可用";
			default -> "无法处理请求";
		};
		String body = "{\"status\":" + status + ",\"message\":\"" + message + "\",\"requestId\":\"" + x.getAttribute("trace") + "\"}";
		return r.writeWith(Mono.just(r.bufferFactory().wrap(body.getBytes(StandardCharsets.UTF_8))));
	}

	static boolean valid(String path) {
		String lower = path.toLowerCase(Locale.ROOT);
		return !path.contains("//") && !path.contains("..") && !path.contains("\\") && !path.contains(";")
			&& !lower.matches(".*%(?:2e|2f|25|5c|3b|00|0d|0a).*");
	}

	@Override
	public Mono<Void> filter(ServerWebExchange x, WebFilterChain chain) {
		var req = x.getRequest();
		String rid = UUID.randomUUID().toString(), path = req.getURI().getRawPath();
		x.getAttributes().put("trace", rid);
		var out = x.getResponse().getHeaders();
		out.set("X-Request-Id", rid);
		out.set("X-Content-Type-Options", "nosniff");
		out.set("Referrer-Policy", "same-origin");
		out.set("X-Frame-Options", "SAMEORIGIN");
		out.set("Cache-Control", "no-store");
		if (!host.equalsIgnoreCase(req.getHeaders().getFirst("Host")) || !valid(path)) return reject(x, 400);
		if (!(path.equals("/") || path.equals("/portal") || path.startsWith("/portal/") || path.startsWith("/p/") || path.startsWith("/api/")
			|| path.startsWith("/idp/") || path.startsWith("/auth/"))) return reject(x, 404);
		String ip = req.getRemoteAddress() == null ? "local" : req.getRemoteAddress().getAddress().getHostAddress();
		long sec = Broker.now();
		if (rates.size() > 2000) rates.entrySet().removeIf(e -> e.getValue().second() < sec - 5);
		Window w = rates.compute(ip, (k, v) -> v == null || v.second() != sec ? new Window(sec, new AtomicInteger()) : v);
		if (w.count().incrementAndGet() > limit) return reject(x, 429);
		return chain.filter(x).onErrorResume(e -> {
			int status = 503;
			if (e instanceof ResponseStatusException ex)
				status = ex.getStatusCode().value();
			else if (e instanceof WebClientResponseException ex && ex.getStatusCode().is4xxClientError()) status = ex.getStatusCode().value();
			LOG.warn("请求失败 requestId={} status={} error={}", rid, status, e.getClass().getSimpleName());
			return reject(x, status);
		});
	}
}
