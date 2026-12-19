import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { Tracker } from './tracker';
import { api, type Task } from '../../lib/api';

vi.mock('../../lib/api', async (original) => ({
  ...(await original<typeof import('../../lib/api')>()),
  api: vi.fn(),
}));
const fetchTask = vi.mocked(api);
const session = { id: 'alice', profile: 'USER' as const, expired: vi.fn() };
const waiting = (id: string): Task => ({
  id,
  templateId: 'pet',
  templateTitle: 'Pet',
  status: 'QUEUED',
  stage: null,
  version: 0,
  createdAt: '2026-01-02T01:00:00.000Z',
  updatedAt: '2026-01-02T01:00:00.000Z',
  resultUrl: null,
  failure: null,
});
const success = (id: string): Task => ({
  ...waiting(id),
  status: 'SUCCEEDED',
  stage: 'FINALIZE',
  version: 4,
  resultUrl: '/api/v1/tasks/' + id + '/result',
});
const failed = (id: string): Task => ({
  ...waiting(id),
  status: 'FAILED',
  version: 2,
  stage: 'CHECK',
  failure: { code: 'FAIL', message: '失败' },
});
const history = (items: Task[]) => ({
  items,
  activeItems: items.filter((t) => t.status === 'QUEUED'),
  nextCursor: null,
});
const tick = (ms = 1000) => vi.advanceTimersByTimeAsync(ms);

describe('personal task lifecycle', () => {
  let tracker: Tracker;
  beforeEach(() => {
    vi.useFakeTimers();
    tracker = new Tracker(session);
  });
  afterEach(() => {
    vi.useRealTimers();
    vi.resetAllMocks();
  });

  it('tracks independent jobs and stops all timers at terminal states', async () => {
    fetchTask
      .mockResolvedValueOnce({ ...waiting('1'), version: 1, status: 'RUNNING', stage: 'CHECK' })
      .mockResolvedValueOnce(success('2'))
      .mockResolvedValueOnce(failed('1'));
    tracker.accept(waiting('1'));
    tracker.accept(waiting('2'));
    await tick();
    expect(tracker.snapshot().items.map((t) => t.status)).toEqual(['SUCCEEDED', 'RUNNING']);
    await tick(10000);
    expect(fetchTask.mock.calls.map((c) => c[0])).toEqual(['/tasks/1', '/tasks/2', '/tasks/1']);
    expect(tracker.snapshot().items).toEqual([success('2'), failed('1')]);
    expect(vi.getTimerCount()).toBe(0);
  });
  it('keeps snapshots after a request failure and recovers only the failed query', async () => {
    fetchTask
      .mockRejectedValueOnce(new Error('offline'))
      .mockResolvedValueOnce(success('2'))
      .mockResolvedValueOnce(failed('1'));
    tracker.accept(waiting('1'));
    tracker.accept(waiting('2'));
    await tick();
    expect(tracker.snapshot().items).toEqual([success('2'), waiting('1')]);
    expect(Object.keys(tracker.snapshot().errors)).toEqual(['1']);
    tracker.retry('1');
    await tick(1);
    expect(tracker.snapshot().items[1]).toEqual(failed('1'));
    expect(tracker.snapshot().errors).toEqual({});
  });
  it('restores active jobs outside page one and ignores old list snapshots', async () => {
    fetchTask.mockResolvedValueOnce({ ...history([success('3')]), activeItems: [waiting('1')] });
    const loading = tracker.load();
    tracker.accept(waiting('2'));
    await loading;
    expect(tracker.snapshot().items).toHaveLength(3);
    tracker.accept(success('1'));
    tracker.accept(waiting('1'));
    expect(tracker.snapshot().items.at(-1)).toEqual(success('1'));
    expect(vi.getTimerCount()).toBe(1);
  });
  it('prevents a late failure from overwriting a fresh terminal snapshot', async () => {
    const read = Promise.withResolvers<Task>();
    fetchTask.mockReturnValueOnce(read.promise);
    tracker.accept(waiting('a'));
    await tick(5000);
    expect(fetchTask).toHaveBeenCalledTimes(1);
    tracker.accept(success('a'));
    read.reject(new Error('late'));
    await tick();
    expect(tracker.snapshot().errors).toEqual({});
    expect(vi.getTimerCount()).toBe(0);
  });
  it('cancels previous identity requests and ignores results even if the transport does not', async () => {
    const read = Promise.withResolvers<Task>();
    fetchTask.mockResolvedValueOnce(history([waiting('a')])).mockReturnValueOnce(read.promise);
    const stop = tracker.start();
    await tick(1100);
    stop();
    expect(fetchTask.mock.calls[1][1]?.signal?.aborted).toBe(true);
    read.resolve(success('a'));
    await tick(4000);
    expect(tracker.snapshot().items[0].status).toBe('QUEUED');
    expect(fetchTask).toHaveBeenCalledTimes(2);
  });
  it('limits concurrent reads and rejects mismatched ids', async () => {
    const jobs = Array.from({ length: 5 }, () => Promise.withResolvers<Task>());
    jobs.forEach((j, i) => {
      fetchTask.mockReturnValueOnce(j.promise);
      tracker.accept(waiting(String(i)));
    });
    await tick();
    expect(fetchTask).toHaveBeenCalledTimes(4);
    jobs[0].resolve(success('1'));
    await tick();
    expect(fetchTask).toHaveBeenCalledTimes(5);
    expect(tracker.snapshot().errors['0']).toBeTruthy();
    expect(tracker.snapshot().items.every((t) => t.status === 'QUEUED')).toBe(true);
  });
});

it('accepts queue position updates without changing a task version or regressing to a stale list', async () => {
  vi.useFakeTimers();
  const tracker = new Tracker(session);
  try {
    tracker.accept(waiting('queued'));
    tracker.accept({ ...waiting('queued'), ahead: 3 });
    tracker.accept({ ...waiting('queued'), ahead: 1 });
    tracker.accept(waiting('queued'));
    expect(tracker.snapshot().items[0].ahead).toBe(1);
    for (const [index, stage] of (
      ['CHECK', 'PREPARE', 'LAYOUT', 'GENERATE', 'ENCODE', 'VERIFY', 'FINALIZE'] as const
    ).entries()) {
      tracker.accept({ ...waiting('queued'), version: index + 1, status: 'RUNNING', stage });
      expect(tracker.snapshot().items[0].stage).toBe(stage);
    }
    tracker.accept({ ...success('queued'), version: 8 });
    tracker.accept({ ...waiting('queued'), ahead: 1 });
    expect(tracker.snapshot().items[0].status).toBe('SUCCEEDED');
    expect(vi.getTimerCount()).toBe(0);
  } finally {
    vi.useRealTimers();
  }
});
