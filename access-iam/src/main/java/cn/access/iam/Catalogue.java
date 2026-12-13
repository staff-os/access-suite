
package cn.access.iam;

import static cn.access.iam.Site.check;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.http.server.PathContainer;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping("/api/iam/v1")
@Order(10)
public class Catalogue implements ApplicationRunner {
	private final Site site;
	private final ObjectMapper json;
	private final Map<UUID, List<Rule>> rules = new ConcurrentHashMap<>();

	public Catalogue(Site site, ObjectMapper json) {
		this.site = site;
		this.json = json;
	}

	record Bundle(String document, String signature, String instance, String name, String upstream, long revision) {
	}

	record Metadata(String key, String name, String version) {
	}

	record Action(String key, String name) {
	}

	record Menu(String key, String name, String path, String requires) {
	}

	record Route(String method, String path, String requires) {
	}

	record Portal(String mode, String entry) {
	}

	record Definition(String apiVersion, String kind, Metadata metadata, Portal portal, List<Action> actions, List<Menu> menus, List<Route> routes) {
	}

	record Rule(String method, PathPattern path, String action) {
	}

	record Verified(Definition data, String digest) {
	}

	private static final PathPatternParser PARSER = new PathPatternParser();

	static boolean safePath(String p) {
		return p != null && p.startsWith("/") && !p.contains("..") && !p.contains("//") && !p.contains("\\") && !p.contains(";") && !p.contains("#")
			&& !p.contains("?") && !p.contains("%") && p.chars().noneMatch(Character::isISOControl);
	}

	static String action(List<Rule> rules, String method, String path) {
		if (!safePath(path)) return null;
		PathContainer container = PathContainer.parsePath(path);
		List<Rule> hits = rules.stream().filter(r -> r.method().equals(method) && r.path().matches(container))
			.sorted((x, y) -> PathPattern.SPECIFICITY_COMPARATOR.compare(x.path(), y.path())).toList();
		if (hits.isEmpty()) return null;
		if (hits.size() > 1 && PathPattern.SPECIFICITY_COMPARATOR.compare(hits.get(0).path(), hits.get(1).path()) == 0) return null;
		return hits.get(0).action();
	}

	String resolve(UUID release, String method, String path) {
		return action(
			rules.computeIfAbsent(release,
				id -> site.database().sql("SELECT * FROM product_route WHERE release_id=?").param(id)
					.query((rs, n) -> new Rule(rs.getString("method"), PARSER.parse(rs.getString("path")), rs.getString("required_action"))).list()),
			method, path);
	}

	private Verified validate(Bundle b) throws Exception {
		byte[] bytes = Base64.getDecoder().decode(b.document());
		check(bytes.length <= 262144, "产品定义超过限制");
		Mac hmac = Mac.getInstance("HmacSHA256");
		hmac.init(new SecretKeySpec(System.getenv("PRODUCT_SYNC_KEY").getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
		check(MessageDigest.isEqual(hmac.doFinal(bytes), HexFormat.of().parseHex(b.signature())), "签名不匹配");
		LoaderOptions opts = new LoaderOptions();
		opts.setAllowDuplicateKeys(false);
		opts.setMaxAliasesForCollections(0);
		Object raw = new Yaml(new SafeConstructor(opts)).load(new String(bytes, StandardCharsets.UTF_8));
		Definition d = json.convertValue(raw, Definition.class);
		check("access/v1".equals(d.apiVersion()) && "Product".equals(d.kind()), "不支持的产品格式");
		String key = d.metadata().key();
		check(key.matches("[a-z][a-z0-9-]{1,47}") && b.instance().matches("[a-z][a-z0-9-]{1,47}"), "产品或实例标识无效");
		check(b.name() != null && !b.name().isBlank() && d.metadata().version().matches("[a-zA-Z0-9_.-]{1,32}"), "名称或版本无效");
		check("iframe".equals(d.portal().mode()) && safePath(d.portal().entry()), "入口必须是相对站内路径");
		Map<?, ?> allowed = json.readValue(System.getenv("UPSTREAMS"), Map.class);
		check(b.upstream() != null && b.upstream().equals(allowed.get(b.instance())), "请先登记站点上游");
		var codes = d.actions().stream().map(Action::key).toList();
		check(codes.stream().distinct().count() == codes.size() && codes.contains(key + ".enter")
			&& codes.stream().allMatch(c -> c.startsWith(key + ".") && c.matches("[a-z0-9.-]{3,100}")), "操作码缺失、重复或越界");
		check(d.menus().stream().map(Menu::key).distinct().count() == d.menus().size(), "菜单重复");
		for (Menu m : d.menus())
			check(codes.contains(m.requires()) && safePath(m.path()), "菜单引用无效");
		List<String> normalized = new ArrayList<>();
		for (Route r : d.routes()) {
			check(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD").contains(r.method()) && safePath(r.path()) && !r.path().equals("/**")
				&& codes.contains(r.requires()), "路由或必要权限无效");
			PARSER.parse(r.path());
			String shape = r.method() + r.path().replaceAll("\\{[^}]+\\}", "{}");
			check(!normalized.contains(shape), "路由冲突");
			normalized.add(shape);
		}
		return new Verified(d, HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));
	}

	@PostMapping("/releases/preview")
	public Object preview(@RequestBody Bundle b) throws Exception {
		Verified v = validate(b);
		check(site.rows("""
			SELECT r.id FROM product_release r JOIN product p ON p.id=r.product_id
			WHERE p.product_key=? AND r.version=? AND r.digest<>?
			""", v.data().metadata().key(), v.data().metadata().version(), v.digest()).isEmpty(), "同版本已登记其他内容，请提高版本号");
		var current = site.database().sql("SELECT code FROM product_action a JOIN product_instance i ON i.release_id=a.release_id WHERE i.instance_key=?")
			.param(b.instance()).query(String.class).list();
		var next = v.data().actions().stream().map(Action::key).toList();
		return Map.of("metadata", v.data().metadata(), "digest", v.digest(), "actions", next, "revision", site.revision(), "added",
			next.stream().filter(a -> !current.contains(a)).toList(), "removed", current.stream().filter(a -> !next.contains(a)).toList(), "menus",
			v.data().menus(), "routes", v.data().routes());
	}

	@Transactional
	@PostMapping("/releases/apply")
	public Map<String, Object> apply(@RequestAttribute("principal") UUID actor, @RequestBody Bundle b) throws Exception {
		Verified v = validate(b);
		Definition d = v.data();
		long current = site.database().sql("SELECT revision FROM policy_revision FOR UPDATE").query(Long.class).single();
		check(current == b.revision(), "授权和目录已变更，请重新预览");
		UUID product = site.database().sql("""
			INSERT INTO product(product_key,name) VALUES (?,?) ON CONFLICT(product_key)
			DO UPDATE SET name=EXCLUDED.name RETURNING id
			""").params(d.metadata().key(), d.metadata().name()).query(UUID.class).single();
		var rel = site.database().sql("""
			INSERT INTO product_release(product_id,version,digest,definition) VALUES(?,?,?,?::jsonb)
			ON CONFLICT(product_id,version) DO NOTHING RETURNING id
			""").params(product, d.metadata().version(), v.digest(), json.writeValueAsString(d)).query(UUID.class).optional();
		UUID release;
		if (rel.isPresent()) {
			release = rel.get();
			for (Action a : d.actions())
				site.update("INSERT INTO product_action VALUES(?,?,?)", release, a.key(), a.name());
			int n = 0;
			for (Menu m : d.menus())
				site.update("INSERT INTO product_menu(release_id,code,name,path,required_action,position) VALUES(?,?,?,?,?,?)", release, m.key(), m.name(),
					m.path(), m.requires(), n++);
			for (Route r : d.routes())
				site.update("INSERT INTO product_route(release_id,method,path,required_action) VALUES(?,?,?,?)", release, r.method(), r.path(), r.requires());
		} else {
			release = site.database().sql("SELECT id FROM product_release WHERE product_id=? AND version=? AND digest=?")
				.params(product, d.metadata().version(), v.digest()).query(UUID.class).single();
		}
		var old = site.rows("""
			SELECT i.*,r.product_id FROM product_instance i JOIN product_release r ON r.id=i.release_id WHERE i.instance_key=?
			""", b.instance());
		UUID previous = null;
		if (!old.isEmpty()) {
			var row = old.getFirst();
			check(product.equals(row.get("product_id")) && !Boolean.TRUE.equals(row.get("retired")), "实例标识不可重新分配");
			previous = (UUID) row.get("release_id");
			if (release.equals(previous) && b.name().equals(row.get("name")) && b.upstream().equals(row.get("upstream")))
				return Map.of("revision", current, "id", row.get("id"), "unchanged", true);
		}
		UUID instance = site.database().sql("""
			INSERT INTO product_instance(instance_key,name,release_id,upstream,enabled) VALUES (?,?,?,?,false)
			ON CONFLICT(instance_key) DO UPDATE SET release_id=EXCLUDED.release_id,name=EXCLUDED.name,upstream=EXCLUDED.upstream RETURNING id
			""").params(b.instance(), b.name(), release, b.upstream()).query(UUID.class).single();
		if (previous != null) {
			site.update("""
				DELETE FROM iam_role_action a USING iam_role r WHERE r.id=a.role_id AND r.product_id=?
				AND NOT EXISTS (SELECT 1 FROM product_instance i JOIN product_action pa ON pa.release_id=i.release_id
				   WHERE pa.code=a.action AND NOT i.retired)
				""", product);
		}
		site.changed(actor, "product.deploy", b.instance() + " / " + d.metadata().version());
		site.update("INSERT INTO product_deployment(instance_id,release_id,previous_release_id,revision,actor) VALUES (?,?,?,?,?)", instance, release, previous,
			current + 1, actor);
		return Map.of("revision", current + 1, "id", instance);
	}

	@GetMapping("/instances")
	public Object instances() {
		return site.rows("""
			SELECT i.*,p.product_key,r.version,(r.definition->'portal')::text AS portal_json,
			  (SELECT string_agg(a.code,',' ORDER BY a.code) FROM product_action a WHERE a.release_id=r.id) AS actions,
			  p.id AS product_id FROM product_instance i JOIN product_release r ON r.id=i.release_id
			  JOIN product p ON p.id=r.product_id ORDER BY i.instance_key
			""");
	}

	@Override
	@Transactional
	public void run(ApplicationArguments args) throws Exception {
		Path defaults = Path.of("/etc/access/bundles.json");
		if (!Files.exists(defaults)) return;
		for (Bundle b : json.readValue(Files.readString(defaults), Bundle[].class)) {
			if (!site.rows("SELECT id FROM product_instance WHERE instance_key=?", b.instance()).isEmpty()) continue;
			// 只有本地受控清单中的初始实例随安装启用。管理端后续导入需要单独启用。
			var result = apply(Site.id(System.getenv("ADMIN_ID")),
				new Bundle(b.document(), b.signature(), b.instance(), b.name(), b.upstream(), site.revision()));
			site.update("UPDATE product_instance SET enabled=true WHERE id=?", result.get("id"));
		}
	}
}
