package app.materialcraft;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.servlet.HandlerMapping;

@SpringBootTest(
    properties = {
      "craft.scan=false",
      "DEMO_ENABLED=false",
      "DEMO_ACCOUNTS=false",
      "COOKIE_SECURE=false",
      "RATE_TRUSTED_PROXY=127.0.0.1",
      "RATE_WINDOW_SECONDS=60",
      "RATE_DEFAULT=2",
      "RATE_IDENTITIES=2",
      "RATE_UPLOAD=1",
      "RATE_SUBMIT=2",
      "RATE_POLL=2"
    })
@AutoConfigureMockMvc
class RateLimitTest {
  @Autowired MockMvc mvc;
  @Autowired StringRedisTemplate redis;

  @BeforeEach
  void clearRateKeys() {
    Set<String> keys = redis.keys("mc:rate:v1:*");
    if (keys != null && !keys.isEmpty()) redis.delete(keys);
  }

  @Test
  void disabledDemoLoginsCannotIssueSessionsAndAreRateLimited() throws Exception {
    mvc.perform(get("/api/v1/auth/options")).andExpect(jsonPath("$.demos").value(false));
    for (int i = 0; i < 3; i++) {
      mvc.perform(
              post("/api/v1/auth/login")
                  .header("X-Profile", "USER")
                  .header("Origin", "http://localhost:3000")
                  .contentType("application/json")
                  .content("{\"username\":\"demo01\",\"password\":\"CraftDemo01\"}"))
          .andExpect(status().is(i < 2 ? 401 : 429))
          .andExpect(header().doesNotExist("Set-Cookie"));
    }
  }

  @Test
  void quotasAreIndependentByClientAndRoute() throws Exception {
    String first = "198.51.100.10";
    String second = "198.51.100.11";
    for (int i = 0; i < 2; i++) {
      mvc.perform(get("/api/v1/templates").header("X-MC-Client-IP", first))
          .andExpect(status().isOk())
          .andExpect(header().string("X-RateLimit-Limit", "2"));
    }
    mvc.perform(get("/api/v1/templates").header("X-MC-Client-IP", first))
        .andExpect(status().isTooManyRequests())
        .andExpect(header().string("X-RateLimit-Limit", "2"))
        .andExpect(header().exists("Retry-After"))
        .andExpect(jsonPath("$.code").value("RATE_LIMITED"));

    mvc.perform(get("/api/v1/categories").header("X-MC-Client-IP", first))
        .andExpect(status().isOk());
    mvc.perform(get("/api/v1/templates").header("X-MC-Client-IP", second))
        .andExpect(status().isOk());
  }

  @Test
  void routeTemplateSharesQuotaAcrossTaskIds() throws Exception {
    String ip = "198.51.100.20";
    var created =
        mvc.perform(
                post("/api/v1/identities")
                    .header("Origin", "http://localhost:3000")
                    .header("X-Profile", "A")
                    .header("X-MC-Client-IP", ip)
                    .contentType("application/json")
                    .content("{}"))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse();
    Cookie cookie = created.getCookie("mc_a");
    assertNotNull(cookie);
    String userId = JsonPath.read(created.getContentAsString(), "$.id");

    mvc.perform(
            get("/api/v1/tasks/task-one")
                .cookie(cookie)
                .header("X-Profile", "A")
                .header("X-Expected-User", userId)
                .header("X-MC-Client-IP", ip))
        .andExpect(status().isNotFound())
        .andExpect(header().string("X-RateLimit-Limit", "2"));
    mvc.perform(
            get("/api/v1/tasks/task-two")
                .cookie(cookie)
                .header("X-Profile", "A")
                .header("X-Expected-User", userId)
                .header("X-MC-Client-IP", ip))
        .andExpect(status().isNotFound());
    mvc.perform(
            get("/api/v1/tasks/task-three")
                .cookie(cookie)
                .header("X-Profile", "A")
                .header("X-Expected-User", userId)
                .header("X-MC-Client-IP", ip))
        .andExpect(status().isTooManyRequests());
  }

  @Test
  void headSharesGetQuota() throws Exception {
    String ip = "198.51.100.25";
    mvc.perform(get("/api/v1/templates").header("X-MC-Client-IP", ip)).andExpect(status().isOk());
    mvc.perform(head("/api/v1/templates").header("X-MC-Client-IP", ip)).andExpect(status().isOk());
    mvc.perform(get("/api/v1/templates").header("X-MC-Client-IP", ip))
        .andExpect(status().isTooManyRequests());
  }

  @Test
  void rejectionDoesNotExtendWindow() throws Exception {
    String ip = "198.51.100.30";
    for (int i = 0; i < 2; i++) {
      mvc.perform(get("/api/v1/templates").header("X-MC-Client-IP", ip)).andExpect(status().isOk());
    }
    String key = "mc:rate:v1:" + ip + ":GET /api/v1/templates";
    Long before = redis.getExpire(key, TimeUnit.MILLISECONDS);
    assertNotNull(before);
    assertTrue(before > 1000);
    Thread.sleep(50);
    mvc.perform(get("/api/v1/templates").header("X-MC-Client-IP", ip))
        .andExpect(status().isTooManyRequests());
    Long after = redis.getExpire(key, TimeUnit.MILLISECONDS);
    assertNotNull(after);
    assertTrue(after < before, "a rejected request must not reset the fixed window");
  }

  @Test
  void spoofedForwardingHeadersCannotBypassClientLimit() throws Exception {
    for (int i = 0; i < 2; i++) {
      mvc.perform(
              get("/api/v1/templates")
                  .header("X-MC-Client-IP", "198.51.100.7" + i)
                  .header("X-Forwarded-For", "198.51.100.8" + i)
                  .with(
                      request -> {
                        request.setRemoteAddr("203.0.113.50");
                        return request;
                      }))
          .andExpect(status().isOk());
    }
    mvc.perform(
            get("/api/v1/templates")
                .header("X-MC-Client-IP", "198.51.100.79")
                .header("X-Forwarded-For", "198.51.100.89")
                .with(
                    request -> {
                      request.setRemoteAddr("203.0.113.50");
                      return request;
                    }))
        .andExpect(status().isTooManyRequests());

    for (int i = 0; i < 2; i++) {
      mvc.perform(
              get("/api/v1/categories")
                  .header("X-Forwarded-For", "198.51.100.9" + i)
                  .with(
                      request -> {
                        request.setRemoteAddr("127.0.0.1");
                        return request;
                      }))
          .andExpect(status().isOk());
    }
    mvc.perform(
            get("/api/v1/categories")
                .header("X-Forwarded-For", "198.51.100.99")
                .with(
                    request -> {
                      request.setRemoteAddr("127.0.0.1");
                      return request;
                    }))
        .andExpect(status().isTooManyRequests());
  }

  @Test
  void redisFailureFailsClosedWithServiceUnavailable() throws Exception {
    StringRedisTemplate unavailable =
        new StringRedisTemplate() {
          @Override
          public <T> T execute(RedisScript<T> script, List<String> keys, Object... args) {
            throw new RedisConnectionFailureException("redis unavailable");
          }
        };
    RateLimits limiter =
        new RateLimits(unavailable, new ObjectMapper(), "127.0.0.1", 60, 2, 2, 1, 2, 2);
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/templates");
    request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/v1/templates");
    request.setRemoteAddr("127.0.0.1");
    MockHttpServletResponse response = new MockHttpServletResponse();

    assertFalse(limiter.preHandle(request, response, new Object()));
    assertEquals(503, response.getStatus());
    assertEquals("3", response.getHeader("Retry-After"));
    assertEquals("2", response.getHeader("X-RateLimit-Limit"));
    assertTrue(response.getContentAsString().contains("SERVICE_UNAVAILABLE"));
  }
}
