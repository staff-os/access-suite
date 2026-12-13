
package cn.access.gateway;

import java.net.URI;
import java.util.ArrayList;
import java.util.Locale;
import org.springframework.cloud.gateway.filter.headers.HttpHeadersFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;

/**
 * 在网关移除不受信代理头之后，使用本站固定的外部地址重建转发上下文。
 * 不从浏览器提交的 Host、Forwarded 或 X-Forwarded-* 推导身份服务的安全协议。
 */
@Component
public class SiteForwarding implements HttpHeadersFilter, Ordered {
	private final URI origin;

	public SiteForwarding() {
		this(URI.create(EdgeConfig.ORIGIN));
	}

	SiteForwarding(URI origin) {
		if (!"https".equals(origin.getScheme()) || origin.getHost() == null) throw new IllegalArgumentException("站点必须使用 HTTPS");
		this.origin = origin;
	}

	@Override
	public int getOrder() {
		return 100;
	}

	@Override
	public HttpHeaders filter(HttpHeaders input, ServerWebExchange exchange) {
		var headers = new HttpHeaders();
		headers.putAll(input);
		for (String name : new ArrayList<>(headers.headerNames())) {
			if (name.equalsIgnoreCase("Forwarded") || name.toLowerCase(Locale.ROOT).startsWith("x-forwarded-")) headers.remove(name);
		}
		headers.set("X-Forwarded-Proto", "https");
		headers.set("X-Forwarded-Host", origin.getHost());
		headers.set("X-Forwarded-Port", Integer.toString(origin.getPort() == -1 ? 443 : origin.getPort()));
		var remote = exchange.getRequest().getRemoteAddress();
		if (remote != null && remote.getAddress() != null) headers.set("X-Forwarded-For", remote.getAddress().getHostAddress());
		return headers;
	}
}
