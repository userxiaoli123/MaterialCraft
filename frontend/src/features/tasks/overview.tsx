import { useState } from 'react';
import Link from 'next/link';
import { LogOut, Timer } from 'lucide-react';
import { useRead } from '../catalog';
import { useAccount } from '../identity';
import { reason, stages, type Session, type Task } from '../../lib/api';

type Stats = { joinedAt: string; total: number; succeeded: number; failed: number; active: number };

export function ProfileHeader({ session, revision }: { session: Session; revision: string }) {
  const { data, error, retry } = useRead<Stats>('/profile', session, revision);
  const { signOut } = useAccount();
  const [message, setMessage] = useState('');
  return (
    <header className="memberHead">
      <b className="avatar">{session.displayName?.[0]}</b>
      <div>
        <h1>
          {session.displayName} <small>@{session.username}</small>
        </h1>
        {error ? (
          <button onClick={retry}>重试统计</button>
        ) : (
          data && (
            <p>
              {data.succeeded} 件作品 · {data.active} 个进行中 · {data.failed} 个失败
            </p>
          )
        )}
      </div>
      <div className="memberActions">
        <Link href="/login">切换账号</Link>
        <button onClick={() => signOut().catch((e) => setMessage(reason(e)))}>
          <LogOut />
          退出登录
        </button>
      </div>
      {message && (
        <p role="alert" className="danger">
          {message}
        </p>
      )}
    </header>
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
