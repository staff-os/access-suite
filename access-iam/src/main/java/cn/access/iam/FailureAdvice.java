
package cn.access.iam;

import java.util.Map;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

@RestControllerAdvice
public class FailureAdvice {
	@ExceptionHandler(ResponseStatusException.class)
	public ResponseEntity<?> failure(ResponseStatusException e) {
		return ResponseEntity.status(e.getStatusCode()).body(Map.of("message", e.getReason() == null ? "访问受限" : e.getReason()));
	}

	@ExceptionHandler({ DataIntegrityViolationException.class, EmptyResultDataAccessException.class })
	public ResponseEntity<?> conflict(Exception e) {
		return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", "记录不存在、重复或有关联数据"));
	}

	@ExceptionHandler(IllegalArgumentException.class)
	public ResponseEntity<?> badRequest(Exception e) {
		return ResponseEntity.badRequest().body(Map.of("message", "请求格式错误"));
	}
}
