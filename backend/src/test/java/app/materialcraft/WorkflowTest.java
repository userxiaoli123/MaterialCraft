package app.materialcraft;

import static app.materialcraft.Models.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.io.*;
import java.nio.file.Files;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.ZipInputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(
    properties = {
      "craft.scan=false",
      "RATE_IDENTITIES=100",
      "DEMO_ACCOUNTS=true",
      "DEMO_ENABLED=true",
      "COOKIE_SECURE=false",
      "ACTIVE_LIMIT_PER_USER=4"
    })
@AutoConfigureMockMvc
class WorkflowTest {
  @Autowired Store db;
  @Autowired Tasks tasks;
  @Autowired Media media;
  @Autowired Worker worker;
  @Autowired JdbcTemplate sql;
  @Autowired MockMvc mvc;
  @Autowired TransactionTemplate tx;
  String owner;
  Order order;

  @BeforeEach
  void setup() throws Exception {
    assertEquals("materialcraft_test", sql.queryForObject("SELECT DATABASE()", String.class));
    owner = id();
    db.createPerson(owner, hash(id()), Instant.now().plusSeconds(60));
    var pet = media.template("demo-pet");
    var asset =
        media.upload(
            owner,
            pet,
            new MockMultipartFile("file", "pet.jpg", "image/jpeg", media.sample(pet.id())));
    order = new Order(pet.id(), List.of(asset.id()));
  }

  Task enqueue(String failure) {
    return db.get(tasks.submit(owner, id(), order, failure, "0").task().id());
  }

  List<String> events(String id) {
    return sql.queryForList(
        "SELECT CONCAT(status,'/',COALESCE(stage,'-')) FROM task_event WHERE task_id=? ORDER BY"
            + " version",
        String.class,
        id);
  }

  @Test
  void successWithoutQueriesAndTerminalGuard() throws Exception {
    Task t = enqueue(null);
    assertEquals(Status.QUEUED, t.status);
    worker.process(t);
    assertEquals(
        List.of(
            "QUEUED/-",
            "RUNNING/CHECK",
            "RUNNING/PREPARE",
            "RUNNING/LAYOUT",
            "RUNNING/GENERATE",
            "RUNNING/ENCODE",
            "RUNNING/VERIFY",
            "RUNNING/FINALIZE",
            "SUCCEEDED/FINALIZE"),
        events(t.id));
    worker.process(t);
    Task done = tasks.owned(owner, t.id);
    assertNotNull(ImageIO.read(media.result(done).toFile()));
    assertEquals(8, done.version);
    assertEquals(0, db.transition(done, Status.RUNNING, Stage.CHECK, null, null, null));
    assertEquals(9, events(t.id).size());
  }

  @ParameterizedTest
  @EnumSource(Stage.class)
  void failureStopsAtSpecifiedStage(Stage stage) {
    Task t = enqueue(stage.name());
    worker.process(t);
    Task failed = db.get(t.id);
    assertEquals(Status.FAILED, failed.status);
    assertEquals(stage, failed.stage);
    assertEquals("SIMULATED_FAILURE", failed.failureCode);
    assertNull(failed.resultKey);
    var expected = new ArrayList<>(List.of("QUEUED/-"));
    for (Stage s : Stage.values()) {
      expected.add("RUNNING/" + s);
      if (s == stage) break;
    }
    expected.add("FAILED/" + stage);
    assertEquals(expected, events(t.id));
    assertEquals(409, assertThrows(Problem.class, () -> media.result(failed)).status);
  }

  @Test
  void concurrentReplayAndConflictingKey() throws Exception {
    String key = id();
    CyclicBarrier start = new CyclicBarrier(2);
    Callable<Tasks.Accepted> submit =
        () -> {
          start.await();
          return tasks.submit(owner, key, order, null, "0");
        };
    try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      var a = pool.submit(submit);
      var b = pool.submit(submit);
      var first = a.get(15, TimeUnit.SECONDS);
      var second = b.get(15, TimeUnit.SECONDS);
      assertEquals(first.task().id(), second.task().id());
      assertNotEquals(first.created(), second.created());
      assertEquals(1, db.count(owner));
      worker.process(db.get(first.task().id()));
      assertEquals(Status.SUCCEEDED, tasks.submit(owner, key, order, null, "0").task().status());
      assertEquals(
          409,
          assertThrows(Problem.class, () -> tasks.submit(owner, key, order, "CHECK", "0")).status);
    }
  }

  @Test
  void ownershipAndPagination() {
    Task task = enqueue(null);
    String other = id();
    assertEquals(404, assertThrows(Problem.class, () -> tasks.owned(other, task.id)).status);
    assertEquals(
        422, assertThrows(Problem.class, () -> tasks.submit(other, id(), order, null, "0")).status);
    enqueue(null);
    var page = tasks.history(owner, 1, null);
    assertEquals(2, page.activeItems().size());
    int ahead = tasks.owned(owner, task.id).ahead;
    assertTrue(ahead >= 0);
    var next = tasks.history(owner, 1, page.nextCursor());
    assertNotEquals(page.items().getFirst().id(), next.items().getFirst().id());
    assertNull(next.nextCursor());
    assertEquals(1, events(task.id).size());
  }

  @Test
  void eventAndStateRollbackTogether() {
    Task task = enqueue(null);
    tx.executeWithoutResult(
        s -> {
          db.transition(task, Status.RUNNING, Stage.CHECK, null, null, null);
          db.event(task.id);
          s.setRollbackOnly();
        });
    assertEquals(Status.QUEUED, db.get(task.id).status);
    assertEquals(1, events(task.id).size());
  }

  @Test
  void lostCommitAcknowledgementNeverRepeatsStage() {
    Task t = enqueue(null);
    var real = tx.getTransactionManager();
    var commits = new java.util.concurrent.atomic.AtomicInteger();
    var manager =
        new org.springframework.transaction.PlatformTransactionManager() {
          public org.springframework.transaction.TransactionStatus getTransaction(
              org.springframework.transaction.TransactionDefinition d) {
            return real.getTransaction(d);
          }

          public void rollback(org.springframework.transaction.TransactionStatus s) {
            real.rollback(s);
          }

          public void commit(org.springframework.transaction.TransactionStatus s) {
            real.commit(s);
            if (commits.incrementAndGet() == 2)
              throw new IllegalStateException("simulated connection loss after commit");
          }
        };
    var recovering = new Worker(db, media, manager);
    try {
      recovering.process(t);
      assertEquals(8, commits.get());
      assertEquals(Status.SUCCEEDED, db.get(t.id).status);
      assertEquals(9, events(t.id).size());
      assertEquals(1, db.consistent(t.id));
    } finally {
      recovering.stop();
    }
  }

  @Test
  void cannotSkipOrRepeatAStage() {
    Task task = enqueue(null);
    assertThrows(
        IllegalArgumentException.class,
        () -> worker.move(task, Status.RUNNING, Stage.FINALIZE, null, null));
    Task checking = worker.move(task, Status.RUNNING, Stage.CHECK, null, null);
    assertThrows(
        IllegalArgumentException.class,
        () -> worker.move(checking, Status.RUNNING, Stage.CHECK, null, null));
    assertNull(worker.move(task, Status.RUNNING, Stage.CHECK, null, null));
    assertEquals(2, events(task.id).size());
  }

  @Test
  void fullQueueAllowsExistingKeyAndReleasesCapacity() {
    Task first = enqueue(null);
    for (int i = 1; i < 4; i++) enqueue(null);
    assertEquals(4, db.count(owner));
    assertEquals(429, assertThrows(Problem.class, () -> enqueue(null)).status);
    assertFalse(tasks.submit(owner, first.idempotencyKey, order, null, "0").created());
    worker.process(first);
    assertEquals(Status.QUEUED, enqueue(null).status);
  }

  @Test
  void startupInterruptsOnlyUnfinishedRecords() throws Exception {
    Task complete = enqueue("CHECK"), running = enqueue(null), queued = enqueue(null);
    worker.process(complete);
    worker.move(running, Status.RUNNING, Stage.CHECK, null, null);
    worker.run(null);
    assertEquals("SIMULATED_FAILURE", db.get(complete.id).failureCode);
    assertEquals("INTERRUPTED", db.get(running.id).failureCode);
    assertEquals(Stage.CHECK, db.get(running.id).stage);
    assertNull(db.get(queued.id).stage);
    assertEquals("INTERRUPTED", db.get(queued.id).failureCode);
    worker.run(null);
    assertEquals(2, events(queued.id).size());
    assertEquals(3, events(running.id).size());
  }

  @Test
  void cookiesOriginAndPrivateRoutes() throws Exception {
    for (String origin :
        List.of(
            "http://localhost:3000",
            "http://127.0.0.1:3000",
            "http://127.0.0.1:3001",
            "https://example.org",
            "null")) {
      boolean allowed = origin.endsWith(":3000");
      mvc.perform(
              post("/api/v1/auth/login")
                  .header("X-Profile", "USER")
                  .header("Origin", origin)
                  .contentType("application/json")
                  .content(
                      JSON.writeValueAsBytes(new Identity.Credentials("demo01", "CraftDemo01"))))
          .andExpect(status().is(allowed ? 200 : 403))
          .andExpect(jsonPath("$.token").doesNotExist());
    }
    mvc.perform(get("/api/v1/auth/options"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.person").doesNotExist());
    mvc.perform(get("/api/v1/tasks").header("X-Profile", "USER"))
        .andExpect(status().isUnauthorized());
    mvc.perform(get("/api/v1/templates/demo-frame"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.acceptedMimeTypes[0]").value("image/png"));
  }

  @Test
  void rejectInvalidFilesAndParameters() throws Exception {
    var fake = new MockMultipartFile("file", "fake.jpg", "image/jpeg", new byte[] {1, 2, 3});
    assertEquals(
        400,
        assertThrows(Problem.class, () -> media.upload(owner, media.template("demo-pet"), fake))
            .status);
    assertEquals(
        400,
        assertThrows(Problem.class, () -> tasks.submit(owner, id(), order, null, "30001")).status);
    assertEquals(0, db.count(owner));
    for (var t : db.templates(null)) {
      try (var f = media.bundled(t.coverKey()).getInputStream()) {
        assertNotNull(ImageIO.read(f));
      }
      assertNotNull(ImageIO.read(new java.io.ByteArrayInputStream(media.sample(t.id()))));
    }
  }

  private MockHttpServletRequestBuilder credentials(String route, String name, String password)
      throws Exception {
    return post("/api/v1/auth/" + route)
        .header("Origin", "http://localhost:3000")
        .header("X-Profile", "USER")
        .contentType("application/json")
        .content(JSON.writeValueAsBytes(new Identity.Credentials(name, password)));
  }

  @Test
  void memberSessionsAreRotatedRevocableAndSeparateFromGuestCookies() throws Exception {
    mvc.perform(credentials("login", "demo01", "wrong"))
        .andExpect(status().isUnauthorized())
        .andExpect(header().doesNotExist("Set-Cookie"));
    var first =
        mvc.perform(credentials("login", "demo01", "CraftDemo01"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.demo").value(true))
            .andExpect(jsonPath("$.passwordHash").doesNotExist())
            .andReturn()
            .getResponse();
    var a = first.getCookie("mc_user");
    assertNotNull(a);
    assertTrue(a.isHttpOnly());
    String firstId = JSON.readTree(first.getContentAsByteArray()).get("id").asText();
    mvc.perform(get("/api/v1/me").cookie(a).header("X-Profile", "A"))
        .andExpect(status().isUnauthorized());
    var second =
        mvc.perform(credentials("login", "demo02", "CraftDemo02").cookie(a))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse();
    var b = second.getCookie("mc_user");
    String secondId = JSON.readTree(second.getContentAsByteArray()).get("id").asText();
    assertNotEquals(firstId, secondId);
    mvc.perform(get("/api/v1/me").cookie(a).header("X-Profile", "USER"))
        .andExpect(status().isUnauthorized());
    mvc.perform(
            get("/api/v1/profile")
                .cookie(b)
                .header("X-Profile", "USER")
                .header("X-Expected-User", firstId))
        .andExpect(status().isConflict());
    mvc.perform(
            post("/api/v1/auth/logout")
                .cookie(b)
                .header("X-Profile", "USER")
                .header("X-Expected-User", secondId))
        .andExpect(status().isForbidden());
    mvc.perform(
            post("/api/v1/auth/logout")
                .cookie(b)
                .header("X-Profile", "USER")
                .header("Origin", "http://localhost:3000")
                .header("X-Expected-User", secondId))
        .andExpect(status().isOk());
    mvc.perform(get("/api/v1/me").cookie(b).header("X-Profile", "USER"))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void onlyTwoSharedAccountsCanOpenOrRestoreSessions() throws Exception {
    mvc.perform(credentials("register", "another", id())).andExpect(status().isNotFound());
    mvc.perform(post("/api/v1/identities").contentType("application/json").content("{}"))
        .andExpect(status().isNotFound());
    String name = "old_" + id().substring(0, 8);
    sql.update(
        "INSERT INTO member_account(user_id,username,display_name,salt,password_hash,demo) SELECT"
            + " ?,?,?,salt,password_hash,TRUE FROM member_account WHERE username='demo01'",
        owner,
        name,
        name);
    mvc.perform(credentials("login", name, "CraftDemo01")).andExpect(status().isUnauthorized());
    db.openSession(hash(sessionToken), owner, Instant.now().plusSeconds(60));
    mvc.perform(asMember(get("/api/v1/me"))).andExpect(status().isUnauthorized());
    owner = db.account("demo01").userId();
    sessionToken = id();
    db.openSession(hash(sessionToken), owner, Instant.now().minusSeconds(30));
    mvc.perform(asMember(get("/api/v1/me"))).andExpect(status().isUnauthorized());
    db.revoke(hash(sessionToken));
  }

  private String sessionToken = id();

  private void signInAs(String name) {
    owner = db.account(name).userId();
    sessionToken = id();
    db.openSession(hash(sessionToken), owner, Instant.now().plusSeconds(60));
  }

  private MockHttpServletRequestBuilder asMember(MockHttpServletRequestBuilder request) {
    return request
        .header("Origin", "http://localhost:3000")
        .header("X-Profile", "USER")
        .cookie(new jakarta.servlet.http.Cookie("mc_user", sessionToken))
        .header("X-Expected-User", owner);
  }

  private MockHttpServletRequestBuilder archive(List<String> ids) throws Exception {
    return asMember(post("/api/v1/tasks/archive"))
        .contentType("application/json")
        .content(JSON.writeValueAsBytes(new Api.Selection(ids)));
  }

  @Test
  void privateTimelineAndArchiveRequireTheEntireSelectionToBeReadyAndOwned() throws Exception {
    signInAs("demo01");
    var stats = db.stats(owner);
    var pet = media.template("demo-pet");
    var file =
        media.upload(
            owner,
            pet,
            new MockMultipartFile("file", "pet.jpg", "image/jpeg", media.sample(pet.id())));
    order = new Order(pet.id(), List.of(file.id()));
    Task a = enqueue(null), b = enqueue(null);
    worker.process(a);
    mvc.perform(archive(List.of(a.id, b.id))).andExpect(status().isConflict());
    mvc.perform(archive(List.of(a.id, a.id))).andExpect(status().isBadRequest());
    mvc.perform(archive(List.of())).andExpect(status().isBadRequest());
    mvc.perform(archive(java.util.stream.Stream.generate(Models::id).limit(21).toList()))
        .andExpect(status().isBadRequest());
    worker.process(b);
    mvc.perform(asMember(get("/api/v1/profile")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.total").value(stats.total() + 2))
        .andExpect(jsonPath("$.succeeded").value(stats.succeeded() + 2));
    mvc.perform(asMember(get("/api/v1/tasks/" + a.id + "/events")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[7].stage").value("FINALIZE"))
        .andExpect(jsonPath("$[8].status").value("SUCCEEDED"));
    var single =
        mvc.perform(asMember(get("/api/v1/tasks/" + a.id + "/result?download=true")))
            .andExpect(status().isOk())
            .andExpect(header().exists("Content-Disposition"))
            .andReturn()
            .getResponse()
            .getContentAsByteArray();
    var zipped =
        mvc.perform(archive(List.of(b.id, a.id)))
            .andExpect(status().isOk())
            .andExpect(content().contentType("application/zip"))
            .andReturn()
            .getResponse();
    try (var zip = new ZipInputStream(new ByteArrayInputStream(zipped.getContentAsByteArray()))) {
      assertEquals("material-" + b.id + ".jpg", zip.getNextEntry().getName());
      assertArrayEquals(Files.readAllBytes(media.result(db.get(b.id))), zip.readAllBytes());
      assertEquals("material-" + a.id + ".jpg", zip.getNextEntry().getName());
      assertArrayEquals(single, zip.readAllBytes());
      assertNull(zip.getNextEntry());
    }
    signInAs("demo02");
    mvc.perform(asMember(get("/api/v1/tasks/" + a.id + "/events")))
        .andExpect(status().isNotFound());
    mvc.perform(asMember(get("/api/v1/tasks/" + a.id + "/result?download=true")))
        .andExpect(status().isNotFound());
    mvc.perform(archive(List.of(a.id, b.id)))
        .andExpect(status().isNotFound())
        .andExpect(header().doesNotExist("Content-Disposition"));
  }

  @Test
  void everyTemplateRendersTheOrderedUploadedPixels() throws Exception {
    for (Template template : db.templates(null)) {
      List<String> assets = new ArrayList<>();
      int[] colors = {0xff0000, 0x00ff00, 0x0000ff};
      for (int i = 0; i < template.requiredImageCount(); i++) {
        var image =
            new java.awt.image.BufferedImage(16, 16, java.awt.image.BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) image.setRGB(x, y, colors[i]);
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(image, "png", bytes);
        assets.add(
            media
                .upload(
                    owner,
                    template,
                    new MockMultipartFile("file", "input.png", "image/png", bytes.toByteArray()))
                .id());
      }
      var task = tasks.submit(owner, id(), new Order(template.id(), assets), null, "0").task();
      worker.process(db.get(task.id()));
      var image = ImageIO.read(media.result(db.get(task.id())).toFile());
      assertEquals(1200, image.getWidth());
      assertEquals(1500, image.getHeight());
      assertTrue(new java.awt.Color(image.getRGB(600, 400)).getRed() > 240);
      if (assets.size() > 1)
        assertTrue(new java.awt.Color(image.getRGB(320, 1120)).getGreen() > 240);
      if (assets.size() > 2)
        assertTrue(new java.awt.Color(image.getRGB(920, 1120)).getBlue() > 240);
    }
  }
}
