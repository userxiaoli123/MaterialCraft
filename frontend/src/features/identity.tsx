'use client';

import {
  use,
  createContext,
  useEffect,
  useRef,
  useState,
  useCallback,
  type ReactNode,
} from 'react';
import Link from 'next/link';
import { usePathname } from 'next/navigation';
import { ChevronDown, Check, History, LayoutGrid, X } from 'lucide-react';
import { api, ApiError, type Profile, type Session } from '../lib/api';

const Current = createContext<Session | null>(null);
export const useSession = () => use(Current);

async function identify(profile: Profile, signal: AbortSignal, replace: boolean) {
  const headers = { 'X-Profile': profile };
  const read = () => api<{ id: string }>('/me', { signal, headers });
  const key = 'mc.used.' + profile;
  async function init() {
    signal.throwIfAborted();
    try {
      return await read();
    } catch (e) {
      if (!(e instanceof ApiError) || e.status !== 401 || (!replace && localStorage.getItem(key)))
        throw e;
    }
    await api('/identities', {
      method: 'POST',
      signal,
      body: '{}',
      headers: { ...headers, 'Content-Type': 'application/json' },
    });
    return read();
  }
  const person = await (navigator.locks
    ? navigator.locks.request('mc:' + profile, { signal }, init)
    : init());
  signal.throwIfAborted();
  localStorage.setItem(key, '1');
  sessionStorage.setItem('mc.profile', profile);
  return person.id;
}

export function Shell({ children }: { children: ReactNode }) {
  const [profile, setProfile] = useState<Profile>('A');
  const [session, setSession] = useState<Session | null>(null);
  const [error, setError] = useState<'lost' | 'offline' | null>(null);
  const dialog = useRef<HTMLDialogElement>(null);
  const current = useRef<AbortController | null>(null);
  const path = usePathname();

  const select = useCallback((p: Profile, replace = false) => {
    current.current?.abort();
    const scope = new AbortController();
    current.current = scope;
    setProfile(p);
    setSession(null);
    setError(null);
    const expired = () => {
      if (!scope.signal.aborted) {
        scope.abort();
        setSession(null);
        setError('lost');
      }
    };
    identify(p, scope.signal, replace)
      .then((id) => {
        if (!scope.signal.aborted) setSession({ profile: p, id, expired });
      })
      .catch((e) => {
        if (scope.signal.aborted) return;
        if (e instanceof ApiError && e.status === 401) expired();
        else setError('offline');
      });
  }, []);
  useEffect(() => {
    const request = setTimeout(
      () => select(sessionStorage.getItem('mc.profile') === 'B' ? 'B' : 'A'),
      0,
    );
    return () => {
      clearTimeout(request);
      current.current?.abort();
    };
  }, [select]);

  return (
    <Current value={session}>
      <header className="top">
        <div className="bar wrap">
          <Link className="brand" href="/" aria-label="MaterialCraft 首页">
            <i className="logo" />
            MaterialCraft
          </Link>
          <nav aria-label="主导航">
            <Link href="/" aria-current={path !== '/history' ? 'page' : undefined}>
              <LayoutGrid />
              模板库
            </Link>
            <Link href="/history" aria-current={path === '/history' ? 'page' : undefined}>
              <History />
              我的记录
            </Link>
          </nav>
          <button
            className="profile"
            onClick={() => dialog.current?.showModal()}
            aria-label="切换身份"
          >
            <b>{profile}</b>
            <span>身份 {profile}</span>
            <ChevronDown />
          </button>
        </div>
      </header>
      <dialog ref={dialog} aria-label="切换身份">
        <div className="heading">
          <h2>切换身份</h2>
          <button aria-label="关闭" onClick={() => dialog.current?.close()}>
            <X />
          </button>
        </div>
        <p>本机档案的素材和记录相互独立。切换后会清空未提交的选择。</p>
        {(['A', 'B'] as const).map((p) => (
          <button
            key={p}
            className="option"
            onClick={() => {
              dialog.current?.close();
              if (profile !== p || !session) select(p);
            }}
          >
            <b>{p}</b> 身份 {p}
            {session?.profile === p && <Check />}
          </button>
        ))}
      </dialog>
      {error && (
        <div className="wrap notice" role="alert">
          {error === 'lost'
            ? '档案已失效。新建后无法取回该档案的旧记录。'
            : '无法连接身份服务，请检查网络或浏览器存储权限。'}
          <button onClick={() => select(profile, error === 'lost')}>
            {error === 'lost' ? '新建档案' : '重试'}
          </button>
        </div>
      )}
      {children}
    </Current>
  );
}
