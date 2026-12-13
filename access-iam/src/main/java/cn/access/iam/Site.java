
package cn.access.iam;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Component
@org.springframework.core.annotation.Order(1)
public class Site implements WebMvcConfigurer, HandlerInterceptor, ApplicationRunner {
	final JdbcClient db;
	final String issuer = System.getenv("ORIGIN") + "/idp/realms/access";
	final byte[] shared = System.getenv("INTERNAL_KEY").getBytes(StandardCharsets.UTF_8);

	public Site(DataSource ds) {
		db = JdbcClient.create(ds);
	}

	public JdbcClient database() {
		return db;
	}

	public String issuer() {
		return issuer;
	}

	@Override
	public void addInterceptors(InterceptorRegistry registry) {
		registry.addInterceptor(this).excludePathPatterns("/actuator/health", "/error");
	}

	@Override
	@Transactional
	public void run(ApplicationArguments args) {
		UUID root = UUID.fromString(System.getenv("ADMIN_ID"));
		int added = update("""
			INSERT INTO iam_user(id,site_id,issuer,subject,username,display_name,state)
			SELECT ?,id,?,?,'suiteadmin','平台管理员','ACTIVE' FROM iam_site
			ON CONFLICT(id) DO NOTHING
			""", root, issuer, root.toString());
		if (added == 1) {
			update("INSERT INTO iam_role_binding(role_id,subject_type,subject_id) SELECT id,'USER',? FROM iam_role WHERE code='administrator'", root);
		}
	}

	public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler) {
		String key = req.getHeader("X-Access-Internal");
		if (key == null || !MessageDigest.isEqual(shared, key.getBytes(StandardCharsets.UTF_8))) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
		res.setHeader("Cache-Control", "no-store");
		if (req.getRequestURI().startsWith("/internal/")) return true;
		UUID uid = session(req.getHeader("X-Session-Id"), req.getHeader("X-Subject"));
		req.setAttribute("principal", uid);
		if (!req.getRequestURI().startsWith("/api/portal/v1/") && !admin(uid)) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, "需要平台管理员权限");
		}
		return true;
	}

	public UUID session(String sid, String sub) {
		return db.sql("""
			SELECT u.id FROM iam_session s JOIN iam_user u ON u.id=s.user_id
			WHERE s.sid=? AND u.subject=? AND u.issuer=? AND s.revoked_at IS NULL
			 AND u.state='ACTIVE' AND s.started_at>now()-interval '8 hours' AND s.last_seen>now()-interval '30 minutes'
			""").params(sid, sub, issuer).query(UUID.class).optional().orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "登录已失效"));
	}

	public boolean admin(UUID uid) {
		return db.sql("SELECT EXISTS (SELECT 1 FROM user_permissions WHERE user_id=? AND instance_id IS NULL AND action='platform.admin')").param(uid)
			.query(Boolean.class).single();
	}

	public List<Map<String, Object>> rows(String sql, Object... params) {
		return db.sql(sql).params(params).query().listOfRows();
	}

	public int update(String sql, Object... params) {
		return db.sql(sql).params(params).update();
	}

	public long revision() {
		return db.sql("SELECT revision FROM policy_revision").query(Long.class).single();
	}

	public long bump() {
		long v = db.sql("UPDATE policy_revision SET revision=revision+1 RETURNING revision").query(Long.class).single();
		update("INSERT INTO event_outbox (kind,subject_id,payload) SELECT 'POLICY',id,jsonb_build_object('revision',?::bigint) FROM iam_site", v);
		return v;
	}

	public void audit(String rid, Object actor, String instance, String action, String result, String reason) {
		update("INSERT INTO audit_event(request_id,actor,instance_key,action,result,reason,revision) SELECT ?,?,?,?,?,?,revision FROM policy_revision",
			rid == null ? UUID.randomUUID().toString() : rid, String.valueOf(actor), instance, action, result, reason);
	}

	public void changed(Object actor, String action, Object target) {
		bump();
		audit(null, actor, null, action, "ALLOW", String.valueOf(target));
	}

	static void check(boolean ok, String message) {
		if (!ok) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
	}

	static UUID id(String value) {
		return UUID.fromString(value);
	}
}
