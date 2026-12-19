import { active, api, valid, type Page, type Task, type Session } from '../../lib/api';

type View = {
  items: Task[];
  errors: Record<string, string>;
  loading: boolean;
  message: string;
  cursor: string | null;
};
type Entry = { task: Task; error?: string };
type Pending = { timer?: ReturnType<typeof setTimeout>; abort?: AbortController };
const empty: View = { items: [], errors: {}, loading: true, message: '', cursor: null };

// One tracker belongs to one mounted history panel and one identity.
export class Tracker {
  private rows = new Map<string, Entry>();
  private jobs = new Map<string, Pending>();
  private queue = new Set<string>();
  private inflight = 0;
  private list?: AbortController;
  private disposed = false;
  private view = empty;
  private listeners = new Set<() => void>();
  constructor(private session: Session) {}
  subscribe = (listener: () => void) => {
    this.listeners.add(listener);
    return () => {
      this.listeners.delete(listener);
    };
  };
  snapshot = () => this.view;
  private notify(change: Partial<View> = {}) {
    if (this.disposed) return;
    const rows = [...this.rows.values()];
    const items = rows
      .map((r) => r.task)
      .sort(
        (a, b) => Date.parse(b.createdAt) - Date.parse(a.createdAt) || b.id.localeCompare(a.id),
      );
    const errors = Object.fromEntries(
      rows.filter((r) => r.error).map((r) => [r.task.id, r.error!]),
    );
    this.view = { ...this.view, ...change, items, errors };
    this.listeners.forEach((fn) => fn());
  }
  private cancel(id: string) {
    const job = this.jobs.get(id);
    this.jobs.delete(id);
    this.queue.delete(id);
    clearTimeout(job?.timer);
    job?.abort?.abort();
  }
  private merge(task: Task) {
    if (this.disposed || !valid(task)) return;
    const old = this.rows.get(task.id);
    if (old && (!active(old.task) || old.task.version > task.version)) return;
    this.cancel(task.id);
    // Queue position changes without a task transition. History pages omit it.
    let latest = old?.task.version === task.version ? old.task : task;
    if (latest.status === 'QUEUED' && task.status === 'QUEUED' && task.ahead != null)
      latest = { ...latest, ahead: task.ahead };
    this.rows.set(task.id, { task: latest });
    if (active(latest)) this.schedule(task.id);
  }
  accept = (task: Task) => {
    this.merge(task);
    this.notify();
  };
  private schedule(id: string, ms = 1000) {
    const job: Pending = {};
    this.jobs.set(id, job);
    job.timer = setTimeout(() => {
      if (this.jobs.get(id) !== job) return;
      this.queue.add(id);
      this.pump();
    }, ms);
  }
  private pump() {
    while (this.queue.size && this.inflight < 4 && !this.disposed) {
      const id = this.queue.values().next().value!;
      this.queue.delete(id);
      const job = this.jobs.get(id);
      if (!job) continue;
      this.inflight++;
      job.abort = new AbortController();
      api<Task>('/tasks/' + encodeURIComponent(id), { signal: job.abort.signal }, this.session)
        .then((task) => {
          if (this.jobs.get(id) !== job) return;
          if (!valid(task, id) || task.version < this.rows.get(id)!.task.version)
            throw new Error('Invalid snapshot');
          this.accept(task);
        })
        .catch(() => {
          if (this.jobs.get(id) !== job) return;
          this.jobs.delete(id);
          this.rows.get(id)!.error = '状态暂时无法更新';
          this.notify();
        })
        .finally(() => {
          this.inflight--;
          this.pump();
        });
    }
  }
  retry = (id: string) => {
    const row = this.rows.get(id);
    if (row?.error && !this.disposed) {
      row.error = undefined;
      this.schedule(id, 0);
      this.notify();
    }
  };
  load = async (cursor?: string) => {
    this.list?.abort();
    const request = new AbortController();
    this.list = request;
    this.notify({ loading: true, message: '' });
    try {
      const data = await api<Page>(
        '/tasks' + (cursor ? '?cursor=' + encodeURIComponent(cursor) : ''),
        { signal: request.signal },
        this.session,
      );
      if (request.signal.aborted) return;
      const tasks = [...data.items, ...(data.activeItems ?? [])];
      if (!tasks.every((t) => valid(t))) throw new Error('Invalid task');
      const seen = new Set(tasks.map((t) => t.id));
      tasks.forEach((t) => this.merge(t));
      if (!cursor)
        for (const [id, row] of this.rows) {
          if (!seen.has(id) && active(row.task) && !this.jobs.has(id)) this.schedule(id, 0);
        }
      this.notify({ loading: false, cursor: data.nextCursor });
    } catch {
      if (!request.signal.aborted) this.notify({ loading: false, message: '暂时无法加载记录' });
    }
  };
  start = () => {
    this.disposed = false;
    for (const [id, row] of this.rows) if (active(row.task)) this.schedule(id);
    void this.load();
    return () => {
      this.disposed = true;
      this.list?.abort();
      for (const id of this.jobs.keys()) this.cancel(id);
    };
  };
}
