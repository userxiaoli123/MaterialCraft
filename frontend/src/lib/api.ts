export type Profile = 'A' | 'B' | 'USER';
export type Person = {
  id: string;
  username?: string;
  displayName?: string;
  demo?: boolean;
  expiresAt?: string;
};
export type Session = Person & { profile: Profile; expired: () => void };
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
export const stages = {
  CHECK: '素材检查',
  PREPARE: '图片解码',
  LAYOUT: '版式编排',
  GENERATE: '画面合成',
  ENCODE: 'JPEG 编码',
  VERIFY: '成品校验',
  FINALIZE: '结果整理',
};
export type Stage = keyof typeof stages;
export const phaseList = Object.keys(stages) as Stage[];
export const hints: Record<Stage, string> = {
  CHECK: '核对素材数量、归属和文件',
  PREPARE: '读取原图并按尺寸采样',
  LAYOUT: '为每张图片分配画面区域',
  GENERATE: '居中裁切并绘制到画布',
  ENCODE: '将画布导出为 JPEG',
  VERIFY: '重新解码并核对成品尺寸',
  FINALIZE: '写入成品并保存下载地址',
};
export type Task = {
  id: string;
  templateId: string;
  templateTitle: string;
  createdAt: string;
  updatedAt: string;
  finishedAt?: string | null;
  stepMs?: number;
  ahead?: number | null;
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
export async function download(
  ids: string[],
  archive: boolean,
  session: Session,
  signal: AbortSignal,
) {
  const response = archive
    ? await send(
        '/tasks/archive',
        {
          signal,
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ taskIds: ids }),
        },
        session,
      )
    : await send(
        '/tasks/' + encodeURIComponent(ids[0]) + '/result?download=true',
        { signal },
        session,
      );
  const file = await response.blob();
  signal.throwIfAborted();
  if (!file.size || file.type !== (archive ? 'application/zip' : 'image/jpeg'))
    throw new Error('Invalid download');
  const link = document.createElement('a');
  link.href = URL.createObjectURL(file);
  link.download = archive ? 'MaterialCraft.zip' : 'material-' + ids[0] + '.jpg';
  link.click();
  setTimeout(() => URL.revokeObjectURL(link.href), 1000);
}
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
