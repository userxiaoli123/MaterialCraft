package app.materialcraft;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.*;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

class Problem extends RuntimeException {
  final int status;
  final String code, field;

  Problem(int status, String code, String message) {
    this(status, code, message, null);
  }

  Problem(int status, String code, String message, String field) {
    super(message);
    this.status = status;
    this.code = code;
    this.field = field;
  }

  static Problem invalid() {
    return new Problem(400, "INVALID_REQUEST", "请求参数不正确，请检查后重试");
  }
}

@RestControllerAdvice
class Errors {
  private static final Logger log = LoggerFactory.getLogger(Errors.class);

  record Body(String code, String message, String field) {}

  @ExceptionHandler
  ResponseEntity<Body> handle(Problem p) {
    var builder = ResponseEntity.status(p.status);
    if (p.status == 429 || p.status == 503) builder.header("Retry-After", "3");
    return builder.body(new Body(p.code, p.getMessage(), p.field));
  }

  @ExceptionHandler(MaxUploadSizeExceededException.class)
  ResponseEntity<Body> large() {
    return handle(new Problem(413, "FILE_TOO_LARGE", "单张图片不能超过 5 MiB"));
  }

  @ExceptionHandler({
    MultipartException.class,
    HttpMessageNotReadableException.class,
    ServletRequestBindingException.class,
    MethodArgumentTypeMismatchException.class
  })
  ResponseEntity<Body> invalid() {
    return handle(Problem.invalid());
  }

  @ExceptionHandler(NoResourceFoundException.class)
  ResponseEntity<Body> missing() {
    return handle(new Problem(404, "NOT_FOUND", "资源不存在"));
  }

  @ExceptionHandler(Exception.class)
  ResponseEntity<Body> failed(Exception e) {
    log.error("Request failed: {}", e.getClass().getName());
    return handle(new Problem(500, "SERVER_ERROR", "服务暂时不可用，请稍后重试"));
  }
}

@org.springframework.stereotype.Component
class TraceFilter extends OncePerRequestFilter {
  protected void doFilterInternal(
      HttpServletRequest req, HttpServletResponse res, FilterChain chain)
      throws ServletException, IOException {
    String id = Models.id();
    try (var ignored = MDC.putCloseable("requestId", id)) {
      res.setHeader("X-Request-Id", id);
      res.setHeader("X-Content-Type-Options", "nosniff");
      res.setHeader("Cache-Control", "no-store");
      chain.doFilter(req, res);
    }
  }
}
