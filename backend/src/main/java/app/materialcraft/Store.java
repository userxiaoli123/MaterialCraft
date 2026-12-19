package app.materialcraft;

import static app.materialcraft.Models.*;

import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.*;

@Mapper
interface Store {
  @Insert(
      "INSERT INTO app_user(id,token_hash,created_at,expires_at)"
          + " VALUES(#{id},#{hash},UTC_TIMESTAMP(3),#{expiry})")
  void createPerson(String id, byte[] hash, Instant expiry);

  @Select(
      "SELECT id,expires_at,NULL AS username,NULL AS display_name,FALSE AS demo FROM app_user WHERE"
          + " token_hash=#{hash} AND expires_at>UTC_TIMESTAMP(3) AND revoked_at IS NULL")
  Person person(byte[] hash);

  @Select(
      "SELECT user_id,username,display_name,salt,password_hash,demo FROM member_account WHERE"
          + " username=#{name}")
  Account account(String name);

  @Insert(
      """
      INSERT INTO member_account(user_id,username,display_name,salt,password_hash)
      VALUES(#{userId},#{username},#{displayName},#{salt},#{passwordHash})
      """)
  void register(Account account);

  @Insert("INSERT INTO login_session VALUES(#{hash},#{owner},#{expiry})")
  void openSession(byte[] hash, String owner, Instant expiry);

  @Delete("DELETE FROM login_session WHERE token_hash=#{hash}")
  void revoke(byte[] hash);

  @Delete("DELETE FROM login_session WHERE expires_at<=UTC_TIMESTAMP(3) LIMIT 1000")
  void purgeSessions();

  @Select(
      """
      SELECT u.id,s.expires_at,a.username,a.display_name,a.demo
      FROM login_session s JOIN member_account a ON s.user_id=a.user_id
      JOIN app_user u ON u.id=s.user_id
      WHERE s.token_hash=#{hash} AND s.expires_at>UTC_TIMESTAMP(3)
        AND u.revoked_at IS NULL AND (#{demos} OR NOT a.demo)
      """)
  Person session(byte[] hash, boolean demos);

  @Select(
      """
      SELECT u.created_at AS joined_at, COUNT(t.id) AS total,
        COUNT(IF(t.status='SUCCEEDED',1,NULL)) AS succeeded,
        COUNT(IF(t.status='FAILED',1,NULL)) AS failed,
        COUNT(IF(t.status IN ('QUEUED','RUNNING'),1,NULL)) AS active
      FROM app_user u LEFT JOIN creation_task t ON t.user_id=u.id
      WHERE u.id=#{owner} GROUP BY u.id,u.created_at
      """)
  Stats stats(String owner);

  @Select("SELECT id,name FROM template_category ORDER BY sort_order,id")
  List<Category> categories();

  String TEMPLATES =
      "SELECT"
          + " id,category_id,title,description,cover_key,sample_key,required_image_count,accepted_mime_types,max_file_size_bytes"
          + " FROM material_template ";

  @Select(
      TEMPLATES + "WHERE (#{category} IS NULL OR category_id=#{category}) ORDER BY sort_order,id")
  List<Template> templates(String category);

  @Select(TEMPLATES + "WHERE id=#{id}")
  Template template(String id);

  @Insert(
      "INSERT INTO asset"
          + " VALUES(#{id},#{userId},#{templateId},#{storageKey},#{mimeType},#{sizeBytes},UTC_TIMESTAMP(3))")
  void saveAsset(Asset asset);

  @Select(
      "SELECT id,user_id,template_id,storage_key,mime_type,size_bytes FROM asset WHERE"
          + " user_id=#{owner} AND id=#{id}")
  Asset asset(String owner, String id);

  @Select("SELECT asset_id FROM task_asset WHERE task_id=#{id} ORDER BY slot_no")
  List<String> inputs(String id);

  @Select("SELECT COUNT(*) FROM asset WHERE storage_key=#{key}")
  int hasAsset(String key);

  @Select("SELECT id FROM admission_guard WHERE id=1 FOR UPDATE")
  int guard();

  String ACTIVE = "status IN ('QUEUED','RUNNING')";

  @Select(
      "SELECT COUNT(*) FROM creation_task WHERE "
          + ACTIVE
          + " AND (#{owner} IS NULL OR user_id=#{owner})")
  int count(String owner);

  @Select("SELECT * FROM creation_task WHERE user_id=#{owner} AND idempotency_key=#{key}")
  Task byKey(String owner, String key);

  @Insert(
      """
      INSERT INTO creation_task(id,user_id,template_id,template_title,idempotency_key,request_hash,
        status,step_ms,fail_at,created_at,updated_at)
      VALUES (#{id},#{userId},#{templateId},#{templateTitle},#{idempotencyKey},#{requestHash},
        'QUEUED',#{stepMs},#{failAt},UTC_TIMESTAMP(3),UTC_TIMESTAMP(3))
      """)
  void enqueue(Task task);

  @Insert("INSERT INTO task_asset VALUES(#{task},#{slot},#{asset})")
  void attach(String task, int slot, String asset);

  @Insert(
      """
      INSERT INTO task_event(task_id,version,status,stage,failure_code,occurred_at)
      SELECT id,version,status,stage,failure_code,updated_at FROM creation_task WHERE id=#{id}
      """)
  int event(String id);

  @Select(
      """
      SELECT e.version,e.status,e.stage,e.occurred_at FROM task_event e
      JOIN creation_task t ON t.id=e.task_id
      WHERE e.task_id=#{id} AND t.user_id=#{owner} ORDER BY e.version
      """)
  List<Event> events(String owner, String id);

  @Select(
      """
      <script>SELECT * FROM creation_task WHERE user_id=#{owner} AND id IN
      <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
      </script>
      """)
  List<Task> selected(String owner, List<String> ids);

  // Position is a read-time projection. Never publish other owners or their task IDs.
  @Select(
      """
      SELECT t.*, IF(t.status='QUEUED', (
        SELECT COUNT(*) FROM creation_task q WHERE q.status='RUNNING'
          OR (q.status='QUEUED' AND (q.created_at<t.created_at
            OR (q.created_at=t.created_at AND q.id<t.id)))
      ), NULL) AS ahead
      FROM creation_task t WHERE t.user_id=#{owner} AND t.id=#{id}
      """)
  Task owned(String owner, String id);

  @Select(
      """
      SELECT * FROM creation_task WHERE user_id=#{owner}
        AND (#{time} IS NULL OR created_at < #{time} OR (created_at=#{time} AND id < #{id}))
      ORDER BY created_at DESC,id DESC LIMIT #{limit}
      """)
  List<Task> page(String owner, Instant time, String id, int limit);

  @Select(
      "SELECT * FROM creation_task WHERE "
          + ACTIVE
          + " AND (#{owner} IS NULL OR user_id=#{owner}) ORDER BY created_at DESC,id DESC")
  List<Task> active(String owner);

  @Select("SELECT * FROM creation_task WHERE status='QUEUED' ORDER BY created_at,id LIMIT 1")
  Task first();

  @Select("SELECT * FROM creation_task WHERE id=#{id}")
  Task get(String id);

  @Select("SELECT COUNT(*) FROM creation_task WHERE result_key=#{key}")
  int hasResult(String key);

  @Select(
      """
SELECT COUNT(*) FROM task_event e JOIN creation_task t ON e.task_id=t.id AND e.version=t.version
WHERE t.id=#{id} AND t.status=e.status AND t.stage <=> e.stage AND t.failure_code <=> e.failure_code
""")
  int consistent(String id);

  @Update(
      """
UPDATE creation_task SET status=#{status},stage=#{stage},version=version+1,
  result_key=#{result},failure_code=#{code},failure_message=#{message},updated_at=UTC_TIMESTAMP(3),
  finished_at=IF(#{status}='RUNNING',NULL,UTC_TIMESTAMP(3))
WHERE id=#{old.id} AND version=#{old.version} AND status=#{old.status} AND stage <=> #{old.stage}
  AND status IN ('QUEUED','RUNNING')
""")
  int transition(Task old, Status status, Stage stage, String result, String code, String message);
}
