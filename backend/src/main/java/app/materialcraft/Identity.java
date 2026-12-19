package app.materialcraft;

import static app.materialcraft.Models.*;

import jakarta.servlet.http.*;
import java.security.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.Semaphore;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseCookie;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.util.WebUtils;

@RestController
@RequestMapping("/api/v1")
class Identity {
  private static final String MEMBER = "mc_user";
  private final Store db;
  private final TransactionTemplate tx;
  private final SecureRandom random = new SecureRandom();
  private final Semaphore hashing = new Semaphore(3);

  @Value("${TRUSTED_ORIGIN:http://localhost:3000}")
  String origin;

  @Value("${COOKIE_SECURE:true}")
  boolean secure;

  @Value("${DEMO_ACCOUNTS:false}")
  boolean demos;

  Identity(Store db, TransactionTemplate tx) {
    this.db = db;
    this.tx = tx;
  }

  // Only the local HTTP deployment accepts the other loopback spelling, on the same port.
  private boolean trusted(String source) {
    if (origin.equals(source)) return true;
    if (secure || !origin.matches("http://(localhost|127[.]0[.]0[.]1):[0-9]+")) return false;
    String port = origin.substring(origin.lastIndexOf(':'));
    return ("http://localhost" + port).equals(source) || ("http://127.0.0.1" + port).equals(source);
  }

  private void checkWrite(HttpServletRequest req) {
    if (!trusted(req.getHeader("Origin")))
      throw new Problem(403, "ORIGIN_DENIED", "访问地址不匹配，请从配置的站点地址打开");
  }

  private Person find(HttpServletRequest req) {
    if (!"GET".equals(req.getMethod())) checkWrite(req);
    Cookie cookie = WebUtils.getCookie(req, MEMBER);
    return !demos || cookie == null ? null : db.session(hash(cookie.getValue()));
  }

  private byte[] bytes(int length) {
    byte[] value = new byte[length];
    random.nextBytes(value);
    return value;
  }

  private String token() {
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes(32));
  }

  private void issue(HttpServletResponse res, String name, String value, Duration ttl) {
    res.setHeader(
        "Set-Cookie",
        ResponseCookie.from(name, value)
            .path("/api/v1")
            .maxAge(ttl)
            .secure(secure)
            .httpOnly(true)
            .sameSite("Strict")
            .build()
            .toString());
  }

  record Credentials(String username, String password) {}

  private byte[] derive(String password, byte[] salt) {
    if (!hashing.tryAcquire()) throw new Problem(429, "BUSY", "登录繁忙，请稍后再试");
    PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, 600000, 256);
    try {
      return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    } finally {
      spec.clearPassword();
      hashing.release();
    }
  }

  record Options(boolean demos, Person person) {}

  @GetMapping("/auth/options")
  Options options(HttpServletRequest req) {
    return new Options(demos, find(req));
  }

  @PostMapping("/auth/login")
  Person login(HttpServletRequest req, HttpServletResponse res, @RequestBody Credentials body) {
    checkWrite(req);
    if (!"USER".equals(req.getHeader("X-Profile"))
        || body.username() == null
        || body.password() == null
        || body.username().length() > 32
        || body.password().length() > 128) throw Problem.invalid();
    if (!demos) throw invalidLogin();
    Account account = db.account(body.username().toLowerCase(Locale.ROOT));
    if (account == null
        || !MessageDigest.isEqual(account.passwordHash(), derive(body.password(), account.salt())))
      throw invalidLogin();
    String token = token();
    Duration ttl = Duration.ofHours(12);
    Person person =
        tx.execute(
            status -> {
              Cookie previous = WebUtils.getCookie(req, MEMBER);
              if (previous != null) db.revoke(hash(previous.getValue()));
              db.openSession(hash(token), account.userId(), Instant.now().plus(ttl));
              Person current = db.session(hash(token));
              if (current == null) throw invalidLogin();
              return current;
            });
    issue(res, MEMBER, token, ttl);
    return person;
  }

  private Problem invalidLogin() {
    return new Problem(401, "INVALID_LOGIN", "账号或密码错误");
  }

  @PostMapping("/auth/logout")
  Map<String, Boolean> logout(HttpServletRequest req, HttpServletResponse res) {
    owner(req);
    db.revoke(hash(WebUtils.getCookie(req, MEMBER).getValue()));
    issue(res, MEMBER, "", Duration.ZERO);
    return Map.of("ok", true);
  }

  @Scheduled(fixedDelay = 3600000)
  void purgeSessions() {
    db.purgeSessions();
  }

  @GetMapping("/me")
  Person me(HttpServletRequest req) {
    Person p = "USER".equals(req.getHeader("X-Profile")) ? find(req) : null;
    if (p == null) throw new Problem(401, "UNAUTHORIZED", "请选择测试账号登录");
    return p;
  }

  @GetMapping("/profile")
  Stats profile(HttpServletRequest req) {
    return db.stats(owner(req));
  }

  String owner(HttpServletRequest req) {
    Person p = me(req);
    String expected = req.getHeader("X-Expected-User");
    if (expected == null) throw Problem.invalid();
    if (!p.id().equals(expected)) throw new Problem(409, "PROFILE_CHANGED", "身份已变化，请重新确认");
    return p.id();
  }
}
