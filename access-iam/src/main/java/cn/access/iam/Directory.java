
package cn.access.iam;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Service
@EnableScheduling
public class Directory {
	private final Site site;
	private final TransactionTemplate transaction;
	private final RestClient idp;
	private final Logger log = LoggerFactory.getLogger(Directory.class);
	private static final String USERS = "/admin/realms/access/users";

	public Directory(Site site, TransactionTemplate transaction) {
		this.site = site;
		this.transaction = transaction;
		SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
		f.setConnectTimeout(Duration.ofSeconds(4));
		f.setReadTimeout(Duration.ofSeconds(15));
		idp = RestClient.builder().baseUrl("http://acs-idp:8080/idp").requestFactory(f).build();
	}

	private String auth() {
		var body = new LinkedMultiValueMap<String, String>();
		body.add("grant_type", "client_credentials");
		body.add("client_id", "access-iam");
		body.add("client_secret", System.getenv("IAM_IDP_SECRET"));
		var result = idp.post().uri("/realms/access/protocol/openid-connect/token").contentType(MediaType.APPLICATION_FORM_URLENCODED).body(body).retrieve()
			.body(Map.class);
		return "Bearer " + result.get("access_token");
	}

	private Map<String, Object> profile(Map<String, Object> row, boolean enabled) {
		return Map.of("username", row.get("username"), "firstName", row.get("display_name"), "lastName", "成员", "email", row.get("email"), "emailVerified", true,
			"enabled", enabled, "attributes", Map.of("access_uid", List.of(row.get("id").toString())));
	}

	private Map<String, Object> secret(String value) {
		Site.check(value != null && value.length() >= 12 && value.length() <= 128, "密码长度为 12 至 128 位");
		return Map.of("type", "password", "temporary", true, "value", value);
	}

	public UUID create(UUID actor, String name, String label, String email, String password) {
		Site.check(name != null && name.matches("[a-z][a-z0-9_.-]{2,59}") && !label.isBlank(), "账号格式错误");
		Site.check(email != null && email.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+"), "邮箱格式错误");
		var credential = secret(password);
		UUID uid = site.database().sql("""
			INSERT INTO iam_user(site_id,issuer,username,display_name,email,state)
			SELECT id,?,?,?,?,'PENDING' FROM iam_site RETURNING id
			""").params(site.issuer(), name, label, email).query(UUID.class).single();
		var row = site.rows("SELECT * FROM iam_user WHERE id=?", uid).getFirst();
		var payload = new java.util.HashMap<>(profile(row, true));
		payload.put("credentials", List.of(credential));
		try {
			URI location = idp.post().uri(USERS).header("Authorization", auth()).body(payload).retrieve().toBodilessEntity().getHeaders().getLocation();
			String path = location.getPath();
			String sub = path.substring(path.lastIndexOf('/') + 1);
			transaction.executeWithoutResult(tx -> {
				site.update("UPDATE iam_user SET state='ACTIVE',subject=? WHERE id=?", sub, uid);
				site.changed(actor, "user.create", uid);
			});
		} catch (RuntimeException e) {
			site.update("UPDATE iam_user SET state='FAILED' WHERE id=?", uid);
			site.audit(null, actor, null, "user.create", "DENY", "身份创建失败 " + uid);
			throw new IllegalArgumentException("身份创建失败，请检查重复账号和邮箱", e);
		}
		return uid;
	}

	public void password(UUID uid, String password) {
		String sub = site.database().sql("SELECT subject FROM iam_user WHERE id=?").param(uid).query(String.class).single();
		idp.put().uri(USERS + "/{uid}/reset-password", sub).header("Authorization", auth()).body(secret(password)).retrieve().toBodilessEntity();
	}

	public void retry(UUID uid, String password) {
		var row = site.rows("SELECT * FROM iam_user WHERE id=? AND state IN ('PENDING','FAILED')", uid).getFirst();
		var cred = secret(password);
		String bearer = auth();
		var existing = idp.get().uri(USERS + "?exact=true&username={name}", row.get("username")).header("Authorization", bearer).retrieve().body(List.class);
		String sub;
		if (existing.isEmpty()) {
			var payload = new java.util.HashMap<>(profile(row, true));
			payload.put("credentials", List.of(cred));
			var path = idp.post().uri(USERS).header("Authorization", bearer).body(payload).retrieve().toBodilessEntity().getHeaders().getLocation().getPath();
			sub = path.substring(path.lastIndexOf('/') + 1);
		} else {
			var user = (Map<?, ?>) existing.getFirst();
			Site.check(user.get("attributes") instanceof Map<?, ?> a && List.of(uid.toString()).equals(a.get("access_uid")), "账号已存在，不能自动关联");
			sub = (String) user.get("id");
			idp.put().uri(USERS + "/{uid}/reset-password", sub).header("Authorization", bearer).body(cred).retrieve().toBodilessEntity();
		}
		site.update("UPDATE iam_user SET state='ACTIVE',subject=? WHERE id=?", sub, uid);
	}

	public void queue(UUID uid, String kind) {
		site.update("INSERT INTO event_outbox(kind,subject_id,payload) VALUES (?,?,'{}')", kind, uid);
	}

	@Scheduled(fixedDelay = 3000)
	public void sync() {
		for (var item : site
			.rows("SELECT id,subject_id,kind,payload->>'session' AS target FROM event_outbox WHERE sent_at IS NULL ORDER BY created_at LIMIT 30")) {
			try {
				String kind = item.get("kind").toString();
				if (!"POLICY".equals(kind)) {
					var row = site.rows("SELECT * FROM iam_user WHERE id=?", item.get("subject_id")).getFirst();
					String sub = (String) row.get("subject");
					if ("PROFILE".equals(kind)) idp.put().uri(USERS + "/{uid}", sub).header("Authorization", auth())
						.body(profile(row, "ACTIVE".equals(row.get("state")))).retrieve().toBodilessEntity();
					if ("END_SESSION".equals(kind)) {
						try {
							idp.delete().uri("/admin/realms/access/sessions/{sid}", item.get("target")).header("Authorization", auth()).retrieve()
								.toBodilessEntity();
						} catch (org.springframework.web.client.HttpClientErrorException.NotFound expired) {
							// 已失效的会话可安全视为注销完成。
						}
					}
				}
				site.update("UPDATE event_outbox SET sent_at=now() WHERE id=?", item.get("id"));
			} catch (Exception e) {
				site.update("UPDATE event_outbox SET attempts=attempts+1 WHERE id=?", item.get("id"));
				log.warn("事件同步失败 {} {}", item.get("id"), e.getClass().getSimpleName());
			}
		}
	}
}
