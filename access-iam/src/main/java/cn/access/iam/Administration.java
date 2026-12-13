
package cn.access.iam;

import static cn.access.iam.Site.check;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/iam/v1")
public class Administration {
	private final Site site;
	private final Directory directory;
	@Value("${access.audit-page-size:100}")
	private int auditPageSize;

	public Administration(Site site, Directory directory) {
		this.site = site;
		this.directory = directory;
	}

	record User(String username, String displayName, String email, String password, List<UUID> orgs, List<UUID> groups) {
	}

	record Profile(String displayName, String email, boolean enabled, List<UUID> orgs, List<UUID> groups) {
	}

	record Password(String password) {
	}

	record Named(String name, UUID parentId) {
	}

	record Grant(UUID roleId, UUID instanceId, String subjectType, UUID subjectId, OffsetDateTime validUntil) {
	}

	record Role(String name, String code, UUID productId, Set<String> actions) {
	}

	record Enabled(boolean enabled) {
	}

	@GetMapping("/users")
	public Object users() {
		return site.rows("""
			SELECT id,username,display_name,email,state,created_at,
			(SELECT string_agg(org_id::text,',') FROM iam_user_org WHERE user_id=u.id) AS orgs,
			(SELECT string_agg(group_id::text,',') FROM iam_group_member WHERE user_id=u.id) AS groups
			FROM iam_user u ORDER BY created_at
			""");
	}

	private void membership(UUID uid, List<UUID> orgs, List<UUID> groups) {
		site.update("DELETE FROM iam_user_org WHERE user_id=?", uid);
		site.update("DELETE FROM iam_group_member WHERE user_id=?", uid);
		if (orgs != null) for (UUID org : orgs)
			site.update("INSERT INTO iam_user_org VALUES(?,?) ON CONFLICT DO NOTHING", uid, org);
		if (groups != null) for (UUID group : groups)
			site.update("INSERT INTO iam_group_member VALUES(?,?) ON CONFLICT DO NOTHING", group, uid);
	}

	@PostMapping("/users")
	public Object create(@RequestAttribute("principal") UUID actor, @RequestBody User u) {
		UUID id = directory.create(actor, u.username(), u.displayName(), u.email(), u.password());
		membership(id, u.orgs(), u.groups());
		return Map.of("id", id);
	}

	@PutMapping("/users/{id}")
	@Transactional
	public void change(@RequestAttribute("principal") UUID actor, @PathVariable UUID id, @RequestBody Profile u) {
		check(!actor.equals(id) || u.enabled(), "不能停用当前账号");
		check(!id.toString().equals(System.getenv("ADMIN_ID")) || u.enabled(), "不能停用初始管理员");
		check(!u.displayName().isBlank() && u.email().matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+"), "姓名或邮箱无效");
		check(site.update("UPDATE iam_user SET display_name=?,email=?,state=?,updated_at=now() WHERE id=? AND subject IS NOT NULL", u.displayName(), u.email(),
			u.enabled() ? "ACTIVE" : "DISABLED", id) > 0, "账号尚未同步");
		membership(id, u.orgs(), u.groups());
		directory.queue(id, "PROFILE");
		if (!u.enabled()) kick(actor, id);
		site.changed(actor, "user.update", id);
	}

	@PostMapping("/users/{id}/retry")
	public void retry(@RequestAttribute("principal") UUID actor, @PathVariable UUID id, @RequestBody Password p) {
		directory.retry(id, p.password());
		site.changed(actor, "user.retry", id);
	}

	@PostMapping("/users/{id}/password")
	@Transactional
	public void reset(@RequestAttribute("principal") UUID actor, @PathVariable UUID id, @RequestBody Password p) {
		check(!site.admin(id) || actor.equals(id), "不能重置其他管理员密码");
		directory.password(id, p.password());
		kick(actor, id);
		site.audit(null, actor, null, "user.reset", "ALLOW", id.toString());
	}

	@GetMapping("/orgs")
	public Object orgs() {
		return site.rows("SELECT * FROM iam_org ORDER BY name");
	}

	@GetMapping("/groups")
	public Object groups() {
		return site.rows("SELECT * FROM iam_group ORDER BY name");
	}

	@PostMapping("/{kind:orgs|groups}")
	@Transactional
	public Object add(@RequestAttribute("principal") UUID actor, @PathVariable String kind, @RequestBody Named n) {
		check(!n.name().isBlank(), "名称不能为空");
		UUID id = kind.equals("orgs")
			? site.database().sql("INSERT INTO iam_org(name,parent_id) VALUES(?,?) RETURNING id").params(n.name(), n.parentId()).query(UUID.class).single()
			: site.database().sql("INSERT INTO iam_group(name) VALUES(?) RETURNING id").param(n.name()).query(UUID.class).single();
		site.changed(actor, kind + ".add", id);
		return Map.of("id", id);
	}

	@PutMapping("/{kind:orgs|groups}/{id}")
	@Transactional
	public void rename(@RequestAttribute("principal") UUID actor, @PathVariable String kind, @PathVariable UUID id, @RequestBody Named n) {
		check(!n.name().isBlank(), "名称不能为空");
		if (kind.equals("orgs")) {
			site.database().sql("SELECT id FROM iam_org FOR UPDATE").query(UUID.class).list();
			check(site.rows("""
				WITH RECURSIVE tree AS (SELECT id FROM iam_org WHERE id=?
				UNION SELECT o.id FROM iam_org o JOIN tree t ON o.parent_id=t.id) SELECT id FROM tree WHERE id=?
				""", id, n.parentId()).isEmpty(), "组织不能循环包含");
			site.update("UPDATE iam_org SET name=?,parent_id=? WHERE id=?", n.name(), n.parentId(), id);
		} else
			site.update("UPDATE iam_group SET name=? WHERE id=?", n.name(), id);
		site.changed(actor, kind + ".update", id);
	}

	@DeleteMapping("/{kind:orgs|groups}/{id}")
	@Transactional
	public void remove(@RequestAttribute("principal") UUID actor, @PathVariable String kind, @PathVariable UUID id) {
		check(site.rows("SELECT id FROM iam_role_binding WHERE subject_id=?", id).isEmpty(), "请先解除相关授权");
		site.update(kind.equals("orgs") ? "DELETE FROM iam_org WHERE id=?" : "DELETE FROM iam_group WHERE id=?", id);
		site.changed(actor, kind + ".remove", id);
	}

	@GetMapping("/roles")
	public Object roles() {
		return site.rows("""
			SELECT r.*,p.name AS product_name,(SELECT string_agg(action,',' ORDER BY action) FROM iam_role_action WHERE role_id=r.id) AS actions
			FROM iam_role r LEFT JOIN product p ON p.id=r.product_id ORDER BY r.name
			""");
	}

	@PostMapping("/roles")
	@Transactional
	public Object role(@RequestAttribute("principal") UUID actor, @RequestBody Role r) {
		check(r.code().matches("[a-z][a-z0-9.-]{2,60}") && !r.name().isBlank() && r.productId() != null, "角色格式无效");
		var allowed = site.database().sql("""
			SELECT DISTINCT pa.code FROM product_action pa JOIN product_release pr ON pa.release_id=pr.id
			JOIN product_instance pi ON pi.release_id=pr.id WHERE pr.product_id=? AND NOT pi.retired
			""").param(r.productId()).query(String.class).list();
		check(!r.actions().isEmpty() && allowed.containsAll(r.actions()), "操作不属于该产品");
		UUID id = site.database().sql("""
			INSERT INTO iam_role(code,name,product_id) VALUES(?,?,?) ON CONFLICT(code) DO UPDATE SET name=EXCLUDED.name
			WHERE NOT iam_role.builtin AND iam_role.product_id=EXCLUDED.product_id RETURNING id
			""").params(r.code(), r.name(), r.productId()).query(UUID.class).single();
		site.update("DELETE FROM iam_role_action WHERE role_id=?", id);
		for (String a : r.actions())
			site.update("INSERT INTO iam_role_action VALUES(?,?)", id, a);
		site.changed(actor, "role.save", id + " " + r.actions());
		return Map.of("id", id);
	}

	@GetMapping("/bindings")
	public Object bindings() {
		return site.rows("""
			SELECT b.*,r.name AS role_name,r.builtin,i.name AS instance_name,
			COALESCE(u.display_name,g.name,o.name) AS subject_name
			FROM iam_role_binding b JOIN iam_role r ON r.id=b.role_id LEFT JOIN product_instance i ON i.id=b.instance_id
			LEFT JOIN iam_user u ON u.id=b.subject_id LEFT JOIN iam_group g ON g.id=b.subject_id LEFT JOIN iam_org o ON o.id=b.subject_id
			ORDER BY r.name
			""");
	}

	@PostMapping("/bindings")
	@Transactional
	public Object bind(@RequestAttribute("principal") UUID actor, @RequestBody Grant g) {
		String query = switch (g.subjectType()) {
			case "USER" -> "SELECT id FROM iam_user WHERE id=? AND state='ACTIVE' FOR SHARE";
			case "GROUP" -> "SELECT id FROM iam_group WHERE id=? FOR SHARE";
			case "ORG" -> "SELECT id FROM iam_org WHERE id=? FOR SHARE";
			default -> throw new IllegalArgumentException();
		};
		check(!site.rows(query, g.subjectId()).isEmpty(), "主体不存在或已停用");
		check(!site.rows("""
			SELECT r.id FROM iam_role r JOIN product_release rel ON rel.product_id=r.product_id
			JOIN product_instance i ON i.release_id=rel.id WHERE i.id=? AND r.id=? AND NOT r.builtin AND NOT i.retired
			""", g.instanceId(), g.roleId()).isEmpty(), "角色与产品不匹配");
		UUID id = site.database().sql("""
			INSERT INTO iam_role_binding(role_id,instance_id,subject_type,subject_id,valid_until) VALUES(?,?,?,?,?)
			ON CONFLICT(role_id,instance_id,subject_type,subject_id) DO UPDATE SET valid_until=EXCLUDED.valid_until RETURNING id
			""").params(g.roleId(), g.instanceId(), g.subjectType(), g.subjectId(), g.validUntil()).query(UUID.class).single();
		site.changed(actor, "binding.grant", g);
		return Map.of("id", id);
	}

	@DeleteMapping("/bindings/{id}")
	@Transactional
	public void revoke(@RequestAttribute("principal") UUID actor, @PathVariable UUID id) {
		var gone = site.rows("DELETE FROM iam_role_binding WHERE id=? AND instance_id IS NOT NULL RETURNING *", id);
		check(!gone.isEmpty(), "该授权不可撤销");
		site.changed(actor, "binding.revoke", gone);
	}

	@PatchMapping("/instances/{id}")
	@Transactional
	public void toggle(@RequestAttribute("principal") UUID actor, @PathVariable UUID id, @RequestBody Enabled enabled) {
		check(site.update("UPDATE product_instance SET enabled=? WHERE id=? AND NOT retired", enabled.enabled(), id) > 0, "实例不存在");
		site.changed(actor, enabled.enabled() ? "instance.enable" : "instance.disable", id);
	}

	@GetMapping("/routes")
	public Object routes() {
		return site.rows("""
			SELECT i.instance_key,i.enabled,i.upstream,r.method,r.path,r.required_action FROM product_instance i
			JOIN product_route r ON r.release_id=i.release_id WHERE NOT i.retired ORDER BY i.instance_key,r.path,r.method
			""");
	}

	@GetMapping("/sessions")
	public Object sessions() {
		return site.rows("""
			SELECT u.id,u.username,u.display_name,s.started_at,s.last_seen FROM iam_session s JOIN iam_user u ON u.id=s.user_id
			WHERE s.revoked_at IS NULL AND s.started_at>now()-interval '8 hours' AND s.last_seen>now()-interval '30 minutes' ORDER BY s.last_seen DESC
			""");
	}

	@DeleteMapping("/sessions/{id}")
	@Transactional
	public void kick(@RequestAttribute("principal") UUID actor, @PathVariable UUID id) {
		site.database().sql("SELECT id FROM iam_user WHERE id=? FOR UPDATE").param(id).query(UUID.class).single();
		// 在同一事务里冻结需强退的旧会话集合，异步注销绝不根据用户名重新枚举会话。
		site.update("""
			WITH revoked AS (
			    UPDATE iam_session SET revoked_at=now(),forced=true
			    WHERE user_id=? AND revoked_at IS NULL RETURNING idp_sid,user_id
			)
			INSERT INTO event_outbox(kind,subject_id,payload)
			SELECT DISTINCT 'END_SESSION',user_id,jsonb_build_object('session',idp_sid)
			FROM revoked WHERE idp_sid IS NOT NULL
			""", id);
		site.audit(null, actor, null, "auth.kick", "ALLOW", id.toString());
	}

	@GetMapping("/audits")
	public Object audits() {
		return site.rows("SELECT e.*,u.display_name FROM audit_event e LEFT JOIN iam_user u ON u.id::text=e.actor ORDER BY e.created_at DESC LIMIT ?",
			Math.clamp(auditPageSize, 10, 500));
	}
}
