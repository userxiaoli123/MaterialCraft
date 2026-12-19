'use client';
import { useEffect, useRef, useState, type FormEvent } from 'react';
import Link from 'next/link';
import { ArrowLeft, ImagePlus, LoaderCircle, Sparkles, X, RefreshCw, Check } from 'lucide-react';
import { AccountPicker } from './account-picker';
import { useSession } from './identity';
import { Cover, useRead } from './catalog';
import { api, ApiError, reason, valid, type Task, type Session, type Template } from '../lib/api';
import { History } from './tasks/history';
import { Tracker } from './tasks/tracker';

const slotNames: Record<string, string[]> = {
  'demo-postcard': ['主图 · 上方', '特写 · 下方'],
  'demo-diary': ['主图 · 上方', '片段 · 左下', '片段 · 右下'],
  'demo-pair': ['第一只 · 上方', '第二只 · 下方'],
};

type Editor = { id: string; category?: string; failAt?: string; stepMs?: string };
type Submission = {
  key: string;
  templateId: string;
  assetIds: string[];
  failAt?: string;
  stepMs?: string;
};
type Slot = { file: File; url: string; asset?: string; error?: string; scope: AbortController };

export function Form({
  template: t,
  session,
  tracker,
  editor,
}: {
  template: Template;
  session: Session;
  tracker: Tracker;
  editor: Editor;
}) {
  const [slots, setSlots] = useState<(Slot | null)[]>(() => Array(t.requiredImageCount).fill(null));
  const requests = useRef(new Map<number, Slot>());
  const sending = useRef<AbortController | null>(null);
  const storage = 'mc.pending.' + session.id + '.' + t.id;
  const [pending, setPending] = useState<Submission | null>(() => {
    try {
      return JSON.parse(sessionStorage.getItem(storage) ?? 'null');
    } catch {
      return null;
    }
  });
  const [submitting, setSubmitting] = useState(false);
  const [message, say] = useState('');
  const [accepted, show] = useState('');
  const ready = slots.filter((slot) => slot?.asset).length;
  const complete = ready === t.requiredImageCount;
  const demo = editor.failAt !== undefined || editor.stepMs !== undefined;

  useEffect(() => {
    const active = requests.current;
    return () => {
      sending.current?.abort();
      active.forEach((s) => {
        s.scope.abort();
        URL.revokeObjectURL(s.url);
      });
      active.clear();
    };
  }, []);

  function change(i: number, slot: Slot | null) {
    setSlots((previous) => previous.map((value, index) => (i === index ? slot : value)));
  }
  function remove(i: number) {
    const old = requests.current.get(i);
    if (old) {
      old.scope.abort();
      URL.revokeObjectURL(old.url);
      requests.current.delete(i);
    }
    change(i, null);
    say('');
    show('');
  }
  async function choose(i: number, file: File) {
    if (
      !t.acceptedMimeTypes.includes(file.type) ||
      file.size === 0 ||
      file.size > t.maxFileSizeBytes
    ) {
      say('第 ' + (i + 1) + ' 张图片格式或大小不符，请检查后重选');
      return;
    }
    remove(i);
    const slot = { file, url: URL.createObjectURL(file), scope: new AbortController() };
    requests.current.set(i, slot);
    change(i, slot);
    const body = new FormData();
    body.append('file', file);
    body.append('templateId', t.id);
    try {
      const asset = await api<{ id: string }>(
        '/assets',
        { method: 'POST', signal: slot.scope.signal, body },
        session,
      );
      if (requests.current.get(i) === slot) change(i, { ...slot, asset: asset.id });
    } catch (e) {
      if (requests.current.get(i) === slot) change(i, { ...slot, error: reason(e) });
    }
  }
  function remember(order: Submission | null) {
    setPending(order);
    try {
      if (order) sessionStorage.setItem(storage, JSON.stringify(order));
      else sessionStorage.removeItem(storage);
    } catch {
      if (order) say('浏览器无法保存确认信息，刷新后请查看记录');
    }
  }

  async function submit(event: FormEvent) {
    event.preventDefault();
    if (sending.current || (!pending && !complete)) return;
    const order = pending ?? {
      key: crypto.randomUUID(),
      templateId: t.id,
      assetIds: slots.map((s) => s!.asset!),
      failAt: editor.failAt,
      stepMs: editor.stepMs,
    };
    const request = new AbortController();
    sending.current = request;
    setSubmitting(true);
    say('');
    show('');
    remember(order);
    try {
      const headers: Record<string, string> = {
        'Content-Type': 'application/json',
        'Idempotency-Key': order.key,
      };
      if (order.failAt !== undefined) headers['X-Demo-Fail-At'] = order.failAt;
      if (order.stepMs !== undefined) headers['X-Demo-Step-Ms'] = order.stepMs;
      const task = await api<Task>(
        '/tasks',
        {
          method: 'POST',
          headers,
          signal: request.signal,
          body: JSON.stringify({ templateId: t.id, assetIds: order.assetIds }),
        },
        session,
      );
      if (request.signal.aborted) return;
      if (!valid(task) || task.templateId !== t.id) throw new Error('Invalid task');
      tracker.accept(task);
      remember(null);
      show(task.id);
    } catch (e) {
      if (request.signal.aborted) return;
      if (e instanceof ApiError && e.status < 500 && e.status !== 429) {
        remember(null);
        const index = e.field?.match(/^assetIds\[(\d+)\]$/)?.[1];
        if (index != null) {
          const slot = slots[Number(index)];
          if (slot) change(Number(index), { ...slot, asset: undefined, error: e.message });
        }
        say(e.message);
      } else
        say(
          e instanceof ApiError && [429, 503].includes(e.status)
            ? e.message
            : '未能确认是否提交成功，请先查看记录。',
        );
    } finally {
      if (!request.signal.aborted) {
        sending.current = null;
        setSubmitting(false);
      }
    }
  }

  return (
    <form onSubmit={submit}>
      <div className="heading">
        <h3>上传图片</h3>
        <small>
          已就绪 {ready}/{slots.length}
        </small>
      </div>
      <p className="rules">
        {t.acceptedMimeTypes.map((x) => x.slice(6).toUpperCase()).join(' / ')} · 单张 ≤{' '}
        {t.maxFileSizeBytes / 1048576} MiB · 最长边 {t.maxImageSide}px ·{' '}
        <span style={{ whiteSpace: 'nowrap' }}>≤ {t.maxImagePixels / 10000} 万像素</span>
      </p>
      {session.demo && (
        <p className="notice">演示账号的作品可被其他体验者查看和下载，请使用非私密素材。</p>
      )}
      <div className="slots">
        {slots.map((slot, i) => (
          <div key={i} className="slotWrap">
            {slotNames[t.id]?.[i] && <small className="slotName">{slotNames[t.id][i]}</small>}
            <div className="slot">
              {slot && <img src={slot.url} alt={'图片 ' + (i + 1) + ' 预览'} />}
              <label className={slot ? 'replace' : ''}>
                {slot ? (
                  <>
                    <RefreshCw />
                    替换
                  </>
                ) : (
                  <>
                    <ImagePlus />
                    选择图片 {i + 1}
                  </>
                )}
                <input
                  type="file"
                  aria-label={(slot ? '替换' : '选择') + '图片 ' + (i + 1)}
                  accept={t.acceptedMimeTypes.join(',')}
                  disabled={submitting || !!pending}
                  onChange={(e) => {
                    const file = e.target.files?.[0];
                    e.target.value = '';
                    if (file) void choose(i, file);
                  }}
                />
              </label>
              {slot && (
                <button
                  type="button"
                  className="remove"
                  aria-label={'移除图片 ' + (i + 1)}
                  disabled={submitting || !!pending}
                  onClick={() => remove(i)}
                >
                  <X />
                </button>
              )}
            </div>
            {slot && (
              <small role="status">
                {slot.error ? (
                  <button type="button" className="danger" onClick={() => choose(i, slot.file)}>
                    {slot.error} · 重试
                  </button>
                ) : slot.asset ? (
                  <>
                    <Check /> 已就绪
                  </>
                ) : (
                  <>
                    <LoaderCircle className="spin" /> 上传中
                  </>
                )}
              </small>
            )}
          </div>
        ))}
      </div>
      {demo && (
        <p className="notice">
          模拟设置 {editor.failAt} {editor.stepMs && editor.stepMs + ' ms'}{' '}
          <Link href={'/templates/' + t.id}>恢复默认</Link>
        </p>
      )}
      {message && (
        <p className="danger" role="alert">
          {message}
        </p>
      )}
      {accepted && (
        <a className="success" href="#history" role="status">
          已受理 #{accepted.slice(0, 8)} · 查看记录 →
        </a>
      )}
      {pending && !submitting && (
        <p>
          确认会使用原来的图片。如果上次没有提交成功，将创建一次任务。{' '}
          <button
            type="button"
            onClick={() => {
              remember(null);
              say('请核对历史记录后再开始新的制作');
            }}
          >
            放弃确认
          </button>
        </p>
      )}
      <button className="primary" disabled={submitting || (!complete && !pending)}>
        {submitting ? (
          <>
            <LoaderCircle className="spin" />
            正在提交
          </>
        ) : pending ? (
          '确认原提交'
        ) : (
          <>
            <Sparkles />
            开始制作
          </>
        )}
      </button>
      <small>
        {!complete && !pending ? '请先完成全部图片上传 · ' : ''}按顺序居中裁切 · 1200 × 1500 JPEG ·
        共 7 步
      </small>
    </form>
  );
}

function Studio({
  editor,
  session,
  tracker,
}: {
  editor: Editor;
  session: Session;
  tracker: Tracker;
}) {
  const { data, error, retry } = useRead<Template>('/templates/' + encodeURIComponent(editor.id));
  return (
    <section className="studio">
      <div className="heading">
        <Link
          aria-label="返回模板库"
          href={editor.category ? '/?category=' + encodeURIComponent(editor.category) : '/'}
        >
          <ArrowLeft />
        </Link>
        <h2>{data?.title ?? '模板详情'}</h2>
      </div>
      {data ? (
        <>
          <div className="hero">
            <Cover template={data} />
          </div>
          <p>{data.description}</p>
          <Form template={data} session={session} tracker={tracker} editor={editor} />
        </>
      ) : error ? (
        <div className="empty">
          {error}
          <button onClick={retry}>重新加载</button>
          <Link href="/">返回模板库</Link>
        </div>
      ) : (
        <div className="skeleton" />
      )}
    </section>
  );
}

function Panels({
  session,
  editor,
  profile,
}: {
  session: Session;
  editor?: Editor;
  profile?: boolean;
}) {
  const [tracker] = useState(() => new Tracker(session));
  return (
    <main className={'wrap ' + (editor ? 'workspace' : 'records')}>
      {editor && <Studio editor={editor} session={session} tracker={tracker} />}
      <History tracker={tracker} session={session} profile={profile} />
    </main>
  );
}
export function Workspace({ editor, profile }: { editor?: Editor; profile?: boolean }) {
  const session = useSession();
  return session ? (
    <Panels session={session} key={session.id} editor={editor} profile={profile} />
  ) : (
    <AccountPicker />
  );
}
