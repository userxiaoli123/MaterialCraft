import { useEffect, useState, useSyncExternalStore, useRef } from 'react';
import Link from 'next/link';
import {
  Clock3,
  LoaderCircle,
  Maximize2,
  RefreshCw,
  TriangleAlert,
  X,
  Images,
  Download,
  FileArchive,
} from 'lucide-react';
import {
  download,
  reason,
  result,
  hints,
  phaseList,
  stages,
  type Session,
  type Task,
} from '../../lib/api';
import { ProfileHeader, Timeline } from './overview';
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
        <strong>等待处理</strong>
        {t.ahead != null && (
          <span>{t.ahead ? '前方还有 ' + t.ahead + ' 个任务' : '即将开始制作'}</span>
        )}
        {!!t.stepMs && <span>制作约 {(phaseList.length * t.stepMs) / 1000} 秒，另计排队时间</span>}
      </div>
    );
  const step = phaseList.indexOf(t.stage!) + 1;
  return (
    <div className="jobCenter">
      <LoaderCircle className="spin" />
      <strong>{stage}</strong>
      <span>{hints[t.stage!]}</span>
      <span>
        处理中 · 第 {step} / {phaseList.length} 步
      </span>
      <div className="steps">
        {phaseList.map((n, index) => (
          <i key={n} data-done={index < step - 1} data-current={index === step - 1} />
        ))}
      </div>
    </div>
  );
}

export function History({
  tracker,
  session,
  profile,
}: {
  tracker: Tracker;
  session: Session;
  profile?: boolean;
}) {
  const [selected, setSelected] = useState<string[]>([]);
  const [downloading, setDownloading] = useState('');
  const [downloadError, setDownloadError] = useState('');
  const request = useRef<AbortController | null>(null);
  useEffect(() => () => request.current?.abort(), []);

  async function save(ids: string[], archive = false) {
    if (request.current || !ids.length) return;
    const scope = new AbortController();
    request.current = scope;
    setDownloading(archive ? 'archive' : ids[0]);
    setDownloadError('');
    try {
      await download(ids, archive, session, scope.signal);
      if (archive && !scope.signal.aborted) setSelected([]);
    } catch (e) {
      if (!scope.signal.aborted) setDownloadError(reason(e));
    } finally {
      if (!scope.signal.aborted) {
        request.current = null;
        setDownloading('');
      }
    }
  }
  const { items, errors, loading, message, cursor } = useSyncExternalStore(
    tracker.subscribe,
    tracker.snapshot,
    tracker.snapshot,
  );
  useEffect(() => tracker.start(), [tracker]);
  const ready = items.filter((t) => t.status === 'SUCCEEDED');
  return (
    <section className="history" id="history">
      {profile && (
        <ProfileHeader
          session={session}
          revision={
            items
              .filter((t) => t.status === 'RUNNING' || t.status === 'QUEUED')
              .map((t) => t.id)
              .join() + loading
          }
        />
      )}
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
      {ready.length > 0 && (
        <div className="batch">
          <button
            disabled={!!downloading}
            onClick={() => setSelected(selected.length ? [] : ready.slice(0, 20).map((t) => t.id))}
          >
            {selected.length ? '取消选择' : ready.length > 20 ? '选前 20 张' : '全选成品'}
          </button>
          <small>已选 {selected.length} / 20</small>
          <button
            className="zip"
            disabled={!selected.length || !!downloading}
            onClick={() => save(selected, true)}
          >
            <FileArchive />
            {downloading === 'archive' ? '打包中…' : '批量下载 ZIP'}
          </button>
        </div>
      )}
      {downloadError && (
        <p role="alert" className="danger">
          下载失败 · {downloadError}
        </p>
      )}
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
          <article key={t.id} data-selected={selected.includes(t.id)}>
            {t.status === 'SUCCEEDED' && (
              <label className="pick">
                <input
                  type="checkbox"
                  checked={selected.includes(t.id)}
                  aria-label={'选择成品 ' + t.templateTitle + ' ' + t.id.slice(0, 8)}
                  disabled={!!downloading || (selected.length >= 20 && !selected.includes(t.id))}
                  onChange={(event) => {
                    const checked = event.target.checked;
                    setSelected((ids) =>
                      checked ? [...ids, t.id] : ids.filter((id) => id !== t.id),
                    );
                  }}
                />
              </label>
            )}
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
            <div className="jobActions">
              <Timeline task={t} session={session} />
              {t.status === 'SUCCEEDED' && (
                <button disabled={!!downloading} onClick={() => save([t.id])}>
                  <Download />
                  {downloading === t.id ? '下载中' : '下载'}
                </button>
              )}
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
