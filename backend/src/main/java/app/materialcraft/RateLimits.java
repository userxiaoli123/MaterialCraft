package app.materialcraft;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
class RateLimits implements WebMvcConfigurer, HandlerInterceptor {
  private static final Logger log = LoggerFactory.getLogger(RateLimits.class);

  // First hit starts a fixed window. Rejections never extend the deadline.
  private static final DefaultRedisScript<Long> TAKE =
      new DefaultRedisScript<>(
          """
          local count = redis.call('INCR', KEYS[1])
          local ttl = redis.call('PTTL', KEYS[1])
          if ttl < 0 then
            ttl = tonumber(ARGV[1])
            redis.call('PEXPIRE', KEYS[1], ttl)
          end
          if count > tonumber(ARGV[2]) then return math.max(1, math.ceil(ttl / 1000)) end
          return 0
          """,
          Long.class);

  private final StringRedisTemplate redis;
  private final ObjectMapper json;
  private final String proxy;
  private final int window, fallback;
  private final Map<String, Integer> quotas;

  RateLimits(
      StringRedisTemplate redis,
      ObjectMapper json,
      @Value("${RATE_TRUSTED_PROXY:}") String proxy,
      @Value("${RATE_WINDOW_SECONDS:60}") int window,
      @Value("${RATE_DEFAULT:120}") int fallback,
      @Value("${RATE_IDENTITIES:10}") int identities,
      @Value("${RATE_UPLOAD:30}") int upload,
      @Value("${RATE_SUBMIT:20}") int submit,
      @Value("${RATE_POLL:1200}") int poll) {
    this.redis = redis;
    this.json = json;
    this.proxy = proxy;
    this.window = window;
    this.fallback = fallback;
    quotas =
        Map.of(
            "POST /api/v1/auth/login",
            identities,
            "POST /api/v1/auth/register",
            identities,
            "POST /api/v1/tasks/archive",
            identities,
            "POST /api/v1/identities",
            identities,
            "POST /api/v1/assets",
            upload,
            "POST /api/v1/tasks",
            submit,
            "GET /api/v1/tasks/{id}",
            poll);
    if (window < 1 || fallback < 1 || quotas.values().stream().anyMatch(n -> n < 1))
      throw new IllegalArgumentException("Rate limits and window must be positive");
  }

  @Override
  public void addInterceptors(InterceptorRegistry registry) {
    registry.addInterceptor(this).addPathPatterns("/api/v1/**");
  }

  boolean available() {
    try (var connection = redis.getConnectionFactory().getConnection()) {
      return "PONG".equalsIgnoreCase(connection.ping());
    } catch (RuntimeException ex) {
      log.warn("Rate limit health check failed: {}", ex.getClass().getSimpleName());
      return false;
    }
  }

  private String client(HttpServletRequest request) {
    String peer = request.getRemoteAddr();
    String ip = request.getHeader("X-MC-Client-IP");
    if (proxy.isBlank() || ip == null || !ip.matches("[0-9a-fA-F:.]{2,45}")) return peer;
    try {
      for (InetAddress address : InetAddress.getAllByName(proxy)) {
        if (address.getHostAddress().equals(peer))
          return InetAddress.getByName(ip).getHostAddress();
      }
    } catch (UnknownHostException ignored) {
      // Count by immediate peer whenever the trusted proxy cannot be verified.
    }
    return peer;
  }

  @Override
  public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler)
      throws IOException {
    String method = req.getMethod().equals("HEAD") ? "GET" : req.getMethod();
    String route = method + " " + req.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
    int limit = quotas.getOrDefault(route, fallback);
    String key = "mc:rate:v1:" + client(req) + ":" + route;
    res.setHeader("X-RateLimit-Limit", Integer.toString(limit));
    Long retry;
    try {
      retry =
          redis.execute(TAKE, List.of(key), Long.toString(window * 1000L), Integer.toString(limit));
    } catch (DataAccessException ex) {
      log.warn("Rate limit unavailable for {}: {}", route, ex.getClass().getSimpleName());
      retry = null;
    }
    if (retry != null && retry == 0) return true;
    boolean unavailable = retry == null;
    res.setStatus(unavailable ? 503 : 429);
    res.setHeader("Retry-After", unavailable ? "3" : retry.toString());
    res.setContentType("application/json;charset=UTF-8");
    json.writeValue(
        res.getOutputStream(),
        unavailable
            ? new Errors.Body("SERVICE_UNAVAILABLE", "限流服务暂不可用，请稍后重试", null)
            : new Errors.Body("RATE_LIMITED", "请求过于频繁，请在 " + retry + " 秒后重试", null));
    return false;
  }
}
