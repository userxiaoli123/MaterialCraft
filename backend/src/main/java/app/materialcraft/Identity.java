package app.materialcraft;

import static app.materialcraft.Models.*;

import jakarta.servlet.http.*;
import java.security.SecureRandom;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.util.WebUtils;

@RestController
@RequestMapping("/api/v1")
class Identity {
  private final Store db;
  private final SecureRandom random = new SecureRandom();

  @Value("${TRUSTED_ORIGIN:http://localhost:3000}")
  String origin;

  @Value("${COOKIE_SECURE:true}")
  boolean secure;

  Identity(Store db) {
    this.db = db;
  }

  private String cookie(HttpServletRequest req) {
    if (!"GET".equals(req.getMethod()) && !origin.equals(req.getHeader("Origin")))
      throw new Problem(403, "ORIGIN_DENIED", "访问来源不匹配");
    String profile = req.getHeader("X-Profile");
    if (!"A".equals(profile) && !"B".equals(profile)) throw Problem.invalid();
    return "mc_" + profile.toLowerCase(Locale.ROOT);
  }

  private Person find(HttpServletRequest req) {
    Cookie cookie = WebUtils.getCookie(req, cookie(req));
    return cookie == null ? null : db.person(hash(cookie.getValue()));
  }

  @PostMapping("/identities")
  Person create(
      HttpServletRequest req, HttpServletResponse res, @RequestBody Map<String, Object> body) {
    if (!body.isEmpty()) throw Problem.invalid();
    Person current = find(req);
    if (current != null) return current;
    byte[] bytes = new byte[32];
    random.nextBytes(bytes);
    String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    Duration ttl = Duration.ofDays(30);
    Person person = new Person(id(), Instant.now().plus(ttl));
    db.createPerson(person.id(), hash(token), person.expiresAt());
    res.setHeader(
        "Set-Cookie",
        ResponseCookie.from(cookie(req), token)
            .path("/api/v1")
            .maxAge(ttl)
            .secure(secure)
            .httpOnly(true)
            .sameSite("Strict")
            .build()
            .toString());
    res.setStatus(201);
    return person;
  }

  @GetMapping("/me")
  Person me(HttpServletRequest req) {
    Person p = find(req);
    if (p == null) throw new Problem(401, "UNAUTHORIZED", "当前身份已失效，请重新选择");
    return p;
  }

  String owner(HttpServletRequest req) {
    Person p = me(req);
    String expected = req.getHeader("X-Expected-User");
    if (expected == null) throw Problem.invalid();
    if (!p.id().equals(expected)) throw new Problem(409, "PROFILE_CHANGED", "档案已变化，请重新选择");
    return p.id();
  }
}
