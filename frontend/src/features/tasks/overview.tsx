import { useState } from 'react';
import Link from 'next/link';
import { ArrowUpRight, LogOut, Timer } from 'lucide-react';
import { useRead } from '../catalog';
import { useAccount } from '../identity';
import { reason, stages, type Session, type Task } from '../../lib/api';

type Stats = { joinedAt: string; total: number; succeeded: number; failed: number; active: number };

export function ProfileHeader({ session, revision }: { session: Session; revision: string }) {
  const { data, error, retry } = useRead<Stats>('/profile', session, revision);
  const { signOut } = useAccount();
  const [message, setMessage] = useState('');
  const name = session.displayName ?? '访客 ' + session.profile;
  return (
    <div className="memberPanel">
      <div className="memberHead">
        <div className="avatar">{session.displayName?.[0] ?? session.profile}</div>
        <div>
          <h1>{name}</h1>
          <p>
            {session.username ? '@' + session.username : '本机档案'}
            {data && ' · ' + new Date(data.joinedAt).toLocaleDateString('zh-CN') + ' 加入'}
          </p>
        </div>
        <div className="memberActions">
          <Link className="loginLink" href="/">
            开始创作 <ArrowUpRight />
          </Link>
          {session.username ? (
            <button onClick={() => signOut().catch((e) => setMessage(reason(e)))}>
              <LogOut />
              退出登录
            </button>
          ) : (
            <Link href="/login">登录账号</Link>
          )}
        </div>
      </div>
      {session.demo && (
        <p className="notice">这是共享演示账号，其他体验者也能查看和下载这里的作品。</p>
      )}
      {message && (
        <p role="alert" className="danger">
          {message}
        </p>
      )}
      {error ? (
        <button onClick={retry}>{error} · 重试统计</button>
      ) : (
        <div className="stats">
          {(
            [
              ['total', '全部任务'],
              ['active', '排队与制作中'],
              ['succeeded', '制作成功'],
              ['failed', '制作失败'],
            ] as const
          ).map(([key, label]) => (
            <div key={key}>
              <span>{label}</span>
              <strong>{data?.[key] ?? '—'}</strong>
            </div>
          ))}
        </div>
      )}
    </div>
  );
}

type Step = Pick<Task, 'version' | 'stage' | 'status'> & { occurredAt: string };

function Events({ task, session }: { task: Task; session: Session }) {
  const { data, error, retry } = useRead<Step[]>(
    '/tasks/' + encodeURIComponent(task.id) + '/events',
    session,
    String(task.version),
  );
  if (error) return <button onClick={retry}>加载流程失败 · 重试</button>;
  if (!data) return <small>正在读取流程…</small>;
  return (
    <ol className="timeline">
      {data.map((e, i) => {
        const next = data[i + 1];
        const seconds = next
          ? (Date.parse(next.occurredAt) - Date.parse(e.occurredAt)) / 1000
          : null;
        const label =
          e.status === 'SUCCEEDED'
            ? '完成'
            : e.status === 'FAILED'
              ? '失败'
              : e.stage
                ? stages[e.stage]
                : '排队';
        return (
          <li key={e.version} className={e.status === 'FAILED' ? 'danger' : ''}>
            <time dateTime={e.occurredAt}>
              {new Date(e.occurredAt).toLocaleTimeString('zh-CN', { hour12: false })}
            </time>
            <span>{label}</span>
            {seconds !== null && <small>{seconds.toFixed(2)}s</small>}
          </li>
        );
      })}
    </ol>
  );
}

export function Timeline({ task, session }: { task: Task; session: Session }) {
  const [open, setOpen] = useState(false);
  return (
    <details onToggle={(event) => setOpen(event.currentTarget.open)}>
      <summary>
        <Timer />
        制作流程
      </summary>
      {open && <Events session={session} task={task} />}
    </details>
  );
}
