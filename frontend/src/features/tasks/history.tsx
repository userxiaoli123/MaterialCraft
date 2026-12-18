import { useEffect, useState, useSyncExternalStore, useRef } from 'react';
import Link from 'next/link';
import { Clock3, LoaderCircle, Maximize2, RefreshCw, TriangleAlert, X, Images } from 'lucide-react';
import { result, stages, type Session, type Task } from '../../lib/api';
import { Tracker } from './tracker';

function Artwork({ task, session }: { task: Task; session: Session }) {
  const ref = useRef<HTMLButtonElement>(null);
  const dialog = useRef<HTMLDialogElement>(null);
  const [url, setUrl] = useState('');
  const [error, setError] = useState(false);
  const [round, retry] = useState(0);
  useEffect(() => {
    const scope = new AbortController();
    let local = '';
    const observer = new IntersectionObserver((entries) => {
      if (!entries.some((entry) => entry.isIntersecting)) return;
      observer.disconnect();
      result(task.id, scope.signal, session)
        .then((blob) => {
          if (scope.signal.aborted) return;
          local = URL.createObjectURL(blob);
          setUrl(local);
        })
        .catch(() => {
          if (!scope.signal.aborted) setError(true);
        });
    });
    observer.observe(ref.current!);
    return () => {
      scope.abort();
      observer.disconnect();
      if (local) URL.revokeObjectURL(local);
    };
  }, [round, task.id, session]);
  return (
    <>
      <button
        ref={ref}
        className="art"
        aria-label={error ? '重新加载图片' : '预览 ' + task.templateTitle}
        onClick={() => {
          if (error) {
            setError(false);
            setUrl('');
            retry((i) => i + 1);
          } else if (url) dialog.current?.showModal();
        }}
      >
        {error ? (
          '图片加载失败，点击重试'
        ) : url ? (
          <>
            <img src={url} alt={task.templateTitle} onError={() => setError(true)} />
            <Maximize2 />
          </>
        ) : (
          <LoaderCircle className="spin" />
        )}
      </button>
      <dialog className="preview" ref={dialog} aria-label="图片预览">
        <div className="heading">
          <h2>{task.templateTitle}</h2>
          <button onClick={() => dialog.current?.close()} aria-label="关闭预览">
            <X />
          </button>
        </div>
        {url && <img alt={task.templateTitle} src={url} />}
      </dialog>
    </>
  );
}

function Job({ task: t, session }: { task: Task; session: Session }) {
  if (t.status === 'SUCCEEDED') return <Artwork task={t} session={session} />;
  const stage = t.stage ? stages[t.stage] : '等待处理';
  if (t.status === 'FAILED')
    return (
      <div className="jobCenter failed">
        <TriangleAlert />
        <strong>制作失败 · {stage}</strong>
        <span>{t.failure?.message}</span>
      </div>
    );
  if (t.status === 'QUEUED')
    return (
      <div className="jobCenter">
        <Clock3 />
        等待处理
      </div>
    );
  const step = Object.keys(stages).indexOf(t.stage!) + 1;
  return (
    <div className="jobCenter">
      <LoaderCircle className="spin" />
      <strong>{stage}</strong>
      <span>处理中 · {step}/3</span>
      <div className="steps">
        {[1, 2, 3].map((n) => (
          <i key={n} data-done={n <= step} />
        ))}
      </div>
    </div>
  );
}

export function History({ tracker, session }: { tracker: Tracker; session: Session }) {
  const { items, errors, loading, message, cursor } = useSyncExternalStore(
    tracker.subscribe,
    tracker.snapshot,
    tracker.snapshot,
  );
  useEffect(() => tracker.start(), [tracker]);
  return (
    <section className="history" id="history">
      <div className="heading">
        <h2>我的记录</h2>
        <button
          title="刷新记录"
          aria-label="刷新记录"
          disabled={loading}
          onClick={() => tracker.load()}
        >
          <RefreshCw className={loading ? 'spin' : ''} />
        </button>
      </div>
      {message && (
        <div className="notice" role="alert">
          {message}
          <button onClick={() => tracker.load()}>重新加载</button>
        </div>
      )}
      {!items.length && !message && (
        <div className="empty">
          {loading ? (
            '正在加载记录…'
          ) : (
            <>
              <Images />
              <strong>还没有制作记录</strong>
              <span>提交制作后，可以在这里查看进度和结果。</span>
              <Link href="/">浏览模板</Link>
            </>
          )}
        </div>
      )}
      <div className="jobs">
        {items.map((t) => (
          <article key={t.id}>
            <div className="job" aria-live="polite">
              <Job task={t} session={session} />
            </div>
            {errors[t.id] && (
              <div className="notice">
                {errors[t.id]}
                <button onClick={() => tracker.retry(t.id)}>重新查询</button>
              </div>
            )}
            <div className="meta">
              <strong>{t.templateTitle}</strong>
              {t.status === 'SUCCEEDED' && <em>制作成功</em>}
            </div>
            <div className="sub">
              <time dateTime={t.createdAt}>
                {new Date(t.createdAt).toLocaleString('zh-CN', { hour12: false })}
              </time>
              <span title={t.id}>#{t.id.slice(0, 8)}</span>
            </div>
          </article>
        ))}
      </div>
      {cursor && (
        <button className="more" disabled={loading} onClick={() => tracker.load(cursor)}>
          加载更多
        </button>
      )}
    </section>
  );
}
