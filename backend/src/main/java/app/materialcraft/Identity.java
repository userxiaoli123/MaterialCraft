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
import org.springframework.dao.DuplicateKeyException;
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

  private String cookie(HttpServletRequest req) {
    if (!"GET".equals(req.getMethod()) && !origin.equals(req.getHeader("Origin")))
      throw new Problem(403, "ORIGIN_DENIED", "访问来源不匹配");
    return switch (Objects.toString(req.getHeader("X-Profile"), "")) {
      case "A" -> "mc_a";
      case "B" -> "mc_b";
      case "USER" -> MEMBER;
      default -> throw Problem.invalid();
    };
  }

  private Person find(HttpServletRequest req) {
    String name = cookie(req);
    Cookie cookie = WebUtils.getCookie(req, name);
    if (cookie == null) return null;
    byte[] digest = hash(cookie.getValue());
    return name.equals(MEMBER) ? db.session(digest, demos) : db.person(digest);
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

  @PostMapping("/identities")
  Person create(
      HttpServletRequest req, HttpServletResponse res, @RequestBody Map<String, Object> body) {
    String name = cookie(req);
    if (name.equals(MEMBER) || !body.isEmpty()) throw Problem.invalid();
    Person current = find(req);
    if (current != null) return current;
    String token = token();
    Duration ttl = Duration.ofDays(30);
    Person person = new Person(id(), Instant.now().plus(ttl), null, null, false);
    db.createPerson(person.id(), hash(token), person.expiresAt());
    issue(res, name, token, ttl);
    res.setStatus(201);
    return person;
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

  @GetMapping("/auth/options")
  Map<String, Boolean> options() {
    return Map.of("demos", demos);
  }

  @PostMapping("/auth/login")
  Person login(HttpServletRequest req, HttpServletResponse res, @RequestBody Credentials body) {
    return authenticate(req, res, body, false);
  }

  @PostMapping("/auth/register")
  Person register(HttpServletRequest req, HttpServletResponse res, @RequestBody Credentials body) {
    return authenticate(req, res, body, true);
  }

  private Person authenticate(
      HttpServletRequest req, HttpServletResponse res, Credentials body, boolean register) {
    if (!cookie(req).equals(MEMBER)
        || body.username() == null
        || body.password() == null
        || !body.username().matches("[A-Za-z0-9_]{4,32}")
        || body.password().length() > 128) throw Problem.invalid();
    String name = body.username().toLowerCase(Locale.ROOT);
    if (register && (body.password().strip().length() < 12 || name.startsWith("demo")))
      throw new Problem(400, "INVALID_ACCOUNT", "账号不能以 demo 开头，密码至少 12 位");
    Account existing = register ? null : db.account(name);
    byte[] salt = existing == null ? bytes(16) : existing.salt();
    byte[] digest = derive(body.password(), salt);
    if (!register
        && (existing == null
            || !MessageDigest.isEqual(existing.passwordHash(), digest)
            || (existing.demo() && !demos))) throw invalidLogin();
    Account account = register ? new Account(id(), name, name, salt, digest, false) : existing;
    String token = token();
    Duration ttl = Duration.ofHours(12);
    Person person;
    try {
      person =
          tx.execute(
              status -> {
                if (register) {
                  db.createPerson(account.userId(), bytes(32), Instant.now());
                  db.register(account);
                }
                Cookie previous = WebUtils.getCookie(req, MEMBER);
                if (previous != null) db.revoke(hash(previous.getValue()));
                db.openSession(hash(token), account.userId(), Instant.now().plus(ttl));
                Person current = db.session(hash(token), demos);
                if (current == null) throw invalidLogin();
                return current;
              });
    } catch (DuplicateKeyException e) {
      throw new Problem(409, "ACCOUNT_EXISTS", "该账号已被使用");
    }
    issue(res, MEMBER, token, ttl);
    return person;
  }

  private Problem invalidLogin() {
    return new Problem(401, "INVALID_LOGIN", "账号或密码错误");
  }

  @PostMapping("/auth/logout")
  Map<String, Boolean> logout(HttpServletRequest req, HttpServletResponse res) {
    if (!cookie(req).equals(MEMBER)) throw Problem.invalid();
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
    Person p = find(req);
    if (p == null) throw new Problem(401, "UNAUTHORIZED", "身份已失效，请重新登录或选择访客档案");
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
