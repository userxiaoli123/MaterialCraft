// @vitest-environment jsdom
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { download } from './api';

const session = { id: 'owner', profile: 'USER' as const, expired: vi.fn() };
const scope = new AbortController();

beforeEach(() => {
  vi.stubGlobal('fetch', vi.fn());
  URL.createObjectURL = vi.fn(() => 'blob:result');
  URL.revokeObjectURL = vi.fn();
  vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {});
});

afterEach(() => {
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
  vi.clearAllMocks();
});

it('requests a single private JPEG using the current session', async () => {
  vi.mocked(fetch).mockResolvedValueOnce(
    new Response('ok', { headers: { 'Content-Type': 'image/jpeg' } }),
  );
  await download(['a'], false, session, scope.signal);
  const [path, init] = vi.mocked(fetch).mock.calls[0];
  expect(path).toBe('/api/v1/tasks/a/result?download=true');
  expect(new Headers(init?.headers).get('X-Expected-User')).toBe(session.id);
  expect(new Headers(init?.headers).get('X-Profile')).toBe('USER');
  expect(HTMLAnchorElement.prototype.click).toHaveBeenCalledOnce();
});

it('sends ordered task IDs and rejects unauthorized or non-ZIP responses without saving', async () => {
  vi.mocked(fetch)
    .mockResolvedValueOnce(new Response('{}', { status: 401 }))
    .mockResolvedValueOnce(new Response('<html>'));
  await expect(download(['b', 'a'], true, session, scope.signal)).rejects.toMatchObject({
    status: 401,
  });
  expect(session.expired).toHaveBeenCalledOnce();
  expect(fetch).toHaveBeenCalledWith(
    '/api/v1/tasks/archive',
    expect.objectContaining({
      method: 'POST',
      body: JSON.stringify({ taskIds: ['b', 'a'] }),
    }),
  );
  await expect(download(['a'], true, session, scope.signal)).rejects.toThrow();
  expect(HTMLAnchorElement.prototype.click).not.toHaveBeenCalled();
});

it('does not save downloads that complete after an account switch', async () => {
  const request = new AbortController();
  const result = Promise.withResolvers<Response>();
  vi.mocked(fetch).mockReturnValueOnce(result.promise);
  const pending = download(['a'], true, session, request.signal);
  request.abort();
  result.resolve(new Response('ok', { headers: { 'Content-Type': 'application/zip' } }));
  await expect(pending).rejects.toThrow();
  expect(HTMLAnchorElement.prototype.click).not.toHaveBeenCalled();
});
