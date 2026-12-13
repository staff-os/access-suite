
package cn.access.example;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import jakarta.servlet.http.HttpServletRequest;
import cn.access.sdk.ProductAccess;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Import(ProductAccess.class)
public class Report {
	private final ProductAccess access;
	private final Path data = Path.of("/opt/data/report.txt");
	@Value("${access.report-title:运营报告}")
	String title;

	public Report(ProductAccess access) {
		this.access = access;
	}

	private String load() throws Exception {
		return Files.exists(data) ? Files.readString(data) : "本周已完成产品接入验证，可在这里填写运营摘要。";
	}

	@GetMapping(value = "/", produces = "text/html;charset=UTF-8")
	public String view(HttpServletRequest req, @AuthenticationPrincipal Jwt jwt) throws Exception {
		access.require(req, jwt, "example.report.read");
		return new ClassPathResource("report.html").getContentAsString(StandardCharsets.UTF_8);
	}

	@GetMapping("/api/report")
	public Object read(HttpServletRequest req, @AuthenticationPrincipal Jwt jwt) throws Exception {
		var grants = access.require(req, jwt, "example.report.read");
		return Map.of("title", title, "summary", load(), "grants", grants);
	}

	record Edit(String summary) {
	}

	@PutMapping("/api/report")
	public synchronized void update(HttpServletRequest req, @AuthenticationPrincipal Jwt jwt, @RequestBody Edit body) throws Exception {
		access.require(req, jwt, "example.report.edit");
		if (body.summary() == null || body.summary().length() > 4000) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
		Path tmp = Files.createTempFile(data.getParent(), "report", ".tmp");
		Files.writeString(tmp, body.summary());
		Files.move(tmp, data, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
	}

	@GetMapping(value = "/api/export", produces = "text/plain;charset=UTF-8")
	public ResponseEntity<String> export(HttpServletRequest req, @AuthenticationPrincipal Jwt jwt) throws Exception {
		access.require(req, jwt, "example.report.export");
		return ResponseEntity.ok().header("Content-Disposition", "attachment; filename=report.txt").body(title + "\n\n" + load() + "\n");
	}
}
