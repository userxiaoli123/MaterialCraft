package app.materialcraft;

import static app.materialcraft.Models.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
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
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(properties = {"craft.scan=false", "DEMO_ENABLED=true", "COOKIE_SECURE=false", "ACTIVE_LIMIT_PER_USER=4"})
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
            "RUNNING/GENERATE",
            "RUNNING/FINALIZE",
            "SUCCEEDED/FINALIZE"),
        events(t.id));
    worker.process(t);
    Task done = tasks.owned(owner, t.id);
    assertNotNull(ImageIO.read(media.result(done).toFile()));
    assertEquals(4, done.version);
    assertEquals(0, db.transition(done, Status.RUNNING, Stage.CHECK, null, null, null));
    assertEquals(5, events(t.id).size());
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
      assertEquals(4, commits.get());
      assertEquals(Status.SUCCEEDED, db.get(t.id).status);
      assertEquals(5, events(t.id).size());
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
    mvc.perform(
            post("/api/v1/identities")
                .header("X-Profile", "A")
                .contentType("application/json")
                .content("{}"))
        .andExpect(status().isForbidden());
    var response =
        mvc.perform(
                post("/api/v1/identities")
                    .header("X-Profile", "A")
                    .header("Origin", "http://localhost:3000")
                    .contentType("application/json")
                    .content("{}"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.token").doesNotExist())
            .andReturn()
            .getResponse();
    var cookie = response.getCookie("mc_a");
    assertTrue(cookie.isHttpOnly());
    mvc.perform(get("/api/v1/tasks").cookie(cookie).header("X-Profile", "B"))
        .andExpect(status().isUnauthorized());
    mvc.perform(
            get("/api/v1/tasks")
                .cookie(cookie)
                .header("X-Profile", "A")
                .header("X-Expected-User", owner))
        .andExpect(status().isConflict());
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
}
