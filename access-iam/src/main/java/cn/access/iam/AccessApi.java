
package cn.access.iam;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

@RestController
public class AccessApi {
	final Site site;
	final Catalogue catalogue;
	final ObjectMapper json;

	public AccessApi(Site site, Catalogue catalogue, ObjectMapper json) {
		this.site = site;
		this.catalogue = catalogue;
		this.json = json;
	}

	record Identity(String sid, String sub, String requestId, String idpSid) {
	}

	record Check(String sid, String sub, String instance, String method, String path, String requestId, String release, Boolean recheck) {
	}

	@PostMapping("/internal/v1/open")
	@Transactional
	public Object open(@RequestBody Identity req) {
		UUID uid = site.database().sql("SELECT id FROM iam_user WHERE subject=? AND issuer=? AND state='ACTIVE' FOR UPDATE").params(req.sub(), site.issuer())
			.query(UUID.class).optional().orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "账号未开通"));
		if (req.idpSid() != null && !req.idpSid().isBlank()
			&& !site.rows("SELECT 1 FROM iam_session WHERE idp_sid=? AND forced LIMIT 1", req.idpSid()).isEmpty())
			throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "请重新认证");
		site.update("INSERT INTO iam_session(sid,user_id,idp_sid) VALUES (?,?,NULLIF(?,''))", req.sid(), uid, req.idpSid());
		site.audit(req.requestId(), uid, null, "auth.login", "ALLOW", "登录成功");
		return Map.of("id", uid);
	}

	@PostMapping("/internal/v1/close")
	public void close(@RequestBody Identity req) {
		site.update("UPDATE iam_session SET revoked_at=now() WHERE sid=? AND revoked_at IS NULL", req.sid());
		site.audit(req.requestId(), req.sub(), null, "auth.logout", "ALLOW", "会话结束");
	}

	@GetMapping("/internal/v1/routes")
	public Object routes() {
		return site.rows("SELECT instance_key,upstream,release_id::text AS release FROM product_instance WHERE enabled AND NOT retired ORDER BY instance_key");
	}

	@PostMapping("/internal/v1/decisions")
	public Map<String, Object> decide(@RequestBody Check req) {
		UUID uid = site.session(req.sid(), req.sub());
		if (!Boolean.TRUE.equals(req.recheck()))
			site.update("UPDATE iam_session SET last_seen=now() WHERE sid=? AND last_seen<now()-interval '30 seconds'", req.sid());
		if (req.instance() == null || req.instance().isEmpty()) return Map.of("id", uid, "allow", true);
		var active = site.rows("""
			SELECT i.id,i.release_id,p.product_key FROM product_instance i JOIN product_release r ON r.id=i.release_id
			JOIN product p ON p.id=r.product_id WHERE i.instance_key=? AND i.enabled AND NOT i.retired
			""", req.instance());
		if (active.isEmpty()) return Map.of("allow", false, "status", 404);
		var instance = active.getFirst();
		UUID release = (UUID) instance.get("release_id");
		if (!release.toString().equals(req.release())) return Map.of("allow", false, "status", 503);
		String action = catalogue.resolve(release, req.method(), req.path());
		String enter = instance.get("product_key") + ".enter";
		List<String> permissions = actions(uid, (UUID) instance.get("id"));
		boolean pass = action != null && permissions.contains(enter) && permissions.contains(action);
		if (!pass || !action.equals(enter)) {
			site.audit(req.requestId(), uid, req.instance(), action == null ? "unregistered" : action, pass ? "ALLOW" : "DENY",
				action == null ? "未登记路由" : pass ? "操作已授权" : "无操作权限");
		}
		if (!pass) return Map.of("allow", false, "status", action == null ? 404 : 403);
		return Map.of("allow", true, "id", uid, "actions", permissions, "action", action);
	}

	List<String> actions(UUID uid, UUID instance) {
		return site.database().sql("SELECT DISTINCT action FROM user_permissions WHERE user_id=? AND instance_id=? ORDER BY action").params(uid, instance)
			.query(String.class).list();
	}

	@GetMapping("/api/portal/v1/me")
	public Object me(@RequestAttribute("principal") UUID uid, HttpServletRequest req) {
		// 同一快照读取目录、偏好和授权时限，避免轮询逐项往返数据库。
		String snapshot = site.database().sql("""
			SELECT jsonb_build_object(
			    'user',jsonb_build_object('id',u.id,'username',u.username,'display_name',u.display_name,'email',u.email),
			    'admin',coalesce(p.manager,false),'permissionsUntil',p.until_at,
			    'revision',r.revision,'site',s.name,'preferences',coalesce(f.settings,'{}'::jsonb)
			)::text
			FROM iam_user u JOIN iam_site s ON s.id=u.site_id CROSS JOIN policy_revision r
			LEFT JOIN portal_preference f ON f.user_id=u.id
			CROSS JOIN LATERAL (
			    SELECT bool_or(instance_id IS NULL AND action='platform.admin') AS manager,
			        min(valid_until) AS until_at FROM user_permissions WHERE user_id=u.id
			) p WHERE u.id=?
			""").param(uid).query(String.class).single();
		return json.readTree(snapshot);
	}

	@PutMapping("/api/portal/v1/preferences")
	public void preferences(@RequestAttribute("principal") UUID uid, @RequestBody Map<String, Object> prefs) {
		String value = json.writeValueAsString(prefs);
		Site.check(value.length() <= 16000, "偏好内容过大");
		site.update("INSERT INTO portal_preference VALUES (?,?::jsonb) ON CONFLICT(user_id) DO UPDATE SET settings=EXCLUDED.settings", uid, value);
	}

	@GetMapping("/api/portal/v1/products")
	public Object products(@RequestAttribute("principal") UUID uid) {
		return site.rows("""
			SELECT DISTINCT i.id,i.name,i.instance_key,p.product_key,p.name AS product_name,r.version,r.definition->'portal'->>'entry' AS entry
			FROM product_instance i JOIN product_release r ON r.id=i.release_id JOIN product p ON p.id=r.product_id
			JOIN user_permissions up ON up.instance_id=i.id AND up.user_id=? AND up.action=p.product_key||'.enter'
			ORDER BY i.name
			""", uid);
	}

	@GetMapping("/api/portal/v1/menus")
	public Object menus(@RequestAttribute("principal") UUID uid) {
		return site.rows("""
			SELECT DISTINCT i.instance_key,m.code,m.name,m.path,m.position
			FROM product_instance i JOIN product_release r ON r.id=i.release_id JOIN product p ON p.id=r.product_id
			JOIN product_menu m ON m.release_id=i.release_id
			JOIN user_permissions up ON up.instance_id=i.id AND up.user_id=? AND up.action=m.required_action
			WHERE EXISTS(SELECT 1 FROM user_permissions e WHERE e.user_id=up.user_id AND e.instance_id=i.id AND e.action=p.product_key||'.enter')
			ORDER BY i.instance_key,m.position
			""", uid);
	}

	@GetMapping("/api/portal/v1/instances/{id}/actions")
	public Object permissions(@RequestAttribute("principal") UUID uid, @PathVariable UUID id) {
		return actions(uid, id);
	}
}
