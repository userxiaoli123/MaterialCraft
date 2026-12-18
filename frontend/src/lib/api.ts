export type Profile = 'A' | 'B';
export type Session = { profile: Profile; id: string; expired: () => void };
export type Template = {
  id: string;
  title: string;
  categoryId: string;
  description: string;
  coverUrl: string;
  requiredImageCount: number;
  acceptedMimeTypes: string[];
  maxFileSizeBytes: number;
  maxImagePixels: number;
  maxImageSide: number;
};
export type Stage = 'CHECK' | 'GENERATE' | 'FINALIZE';
export type Task = {
  id: string;
  templateId: string;
  templateTitle: string;
  createdAt: string;
  updatedAt: string;
  status: 'QUEUED' | 'RUNNING' | 'SUCCEEDED' | 'FAILED';
  stage: Stage | null;
  version: number;
  failure: { code: string; message: string } | null;
  resultUrl: string | null;
};
export type Page = { items: Task[]; activeItems?: Task[] | null; nextCursor: string | null };
export class ApiError extends Error {
  constructor(
    public status: number,
    public code: string,
    message: string,
    public field?: string,
  ) {
    super(message);
  }
}

export function reason(e: unknown) {
  return e instanceof ApiError ? e.message : '网络异常，请稍后再试';
}

async function send(path: string, options: RequestInit, session?: Session) {
  const headers = new Headers(options.headers);
  if (session) {
    headers.set('X-Profile', session.profile);
    headers.set('X-Expected-User', session.id);
  }
  const timeout = AbortSignal.timeout(options.method === 'POST' ? 30000 : 8000);
  const signal = options.signal ? AbortSignal.any([options.signal, timeout]) : timeout;
  const response = await fetch('/api/v1' + path, {
    ...options,
    headers,
    signal,
    cache: 'no-store',
    credentials: 'same-origin',
  });
  if (!response.ok) {
    const body = await response.json().catch(() => null);
    if (!signal.aborted && (response.status === 401 || body?.code === 'PROFILE_CHANGED'))
      session?.expired();
    throw new ApiError(
      response.status,
      body?.code ?? 'HTTP_ERROR',
      body?.message ?? '暂时无法访问服务',
      body?.field,
    );
  }
  return response;
}
export async function api<T>(
  path: string,
  options: RequestInit = {},
  session?: Session,
): Promise<T> {
  return (await send(path, options, session)).json();
}
export async function result(id: string, signal: AbortSignal, session: Session) {
  return (await send('/tasks/' + encodeURIComponent(id) + '/result', { signal }, session)).blob();
}
export const active = (t: Task) => t.status === 'RUNNING' || t.status === 'QUEUED';
export const stages = { CHECK: '素材检查', GENERATE: '模拟生成', FINALIZE: '结果整理' };
export function valid(t: Task, id: string = t.id) {
  if (
    !id ||
    id !== t.id ||
    !Number.isInteger(t.version) ||
    t.version < 0 ||
    !Number.isFinite(Date.parse(t.createdAt))
  )
    return false;
  const stage = t.stage !== null && Object.hasOwn(stages, t.stage);
  switch (t.status) {
    case 'QUEUED':
      return t.stage === null && !t.failure && !t.resultUrl;
    case 'RUNNING':
      return stage && !t.failure && !t.resultUrl;
    case 'SUCCEEDED':
      return (
        t.stage === 'FINALIZE' && !t.failure && t.resultUrl === '/api/v1/tasks/' + id + '/result'
      );
    case 'FAILED':
      return (
        !t.resultUrl &&
        !!t.failure?.message &&
        (stage || (t.stage === null && t.failure.code === 'INTERRUPTED'))
      );
    default:
      return false;
  }
}
