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
import { ChevronDown, Check, History, LayoutGrid, UserRound, LogOut, X } from 'lucide-react';
import { api, ApiError, reason, type Person, type Profile, type Session } from '../lib/api';

const Account = createContext<{
  signIn: (body: { username: string; password: string }, register: boolean) => Promise<void>;
  signOut: () => Promise<void>;
} | null>(null);
export const useAccount = () => use(Account)!;
const Current = createContext<Session | null>(null);
export const useSession = () => use(Current);

async function identify(profile: Profile, signal: AbortSignal, replace: boolean) {
  const headers = { 'X-Profile': profile };
  const read = () => api<Person>('/me', { signal, headers });
  const key = 'mc.used.' + profile;
  async function init() {
    signal.throwIfAborted();
    try {
      return await read();
    } catch (e) {
      if (
        !(e instanceof ApiError) ||
        e.status !== 401 ||
        profile === 'USER' ||
        (!replace && localStorage.getItem(key))
      )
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
  if (profile !== 'USER') {
    localStorage.setItem(key, '1');
    sessionStorage.setItem('mc.profile', profile);
  }
  return person;
}

function guest() {
  return sessionStorage.getItem('mc.profile') === 'B' ? 'B' : 'A';
}

export function Shell({ children }: { children: ReactNode }) {
  const [profile, setProfile] = useState<Profile>('A');
  const [session, setSession] = useState<Session | null>(null);
  const [error, setError] = useState<'lost' | 'offline' | null>(null);
  const [logoutError, setLogoutError] = useState('');
  const dialog = useRef<HTMLDialogElement>(null);
  const current = useRef<AbortController | null>(null);
  const path = usePathname() ?? '';

  const select = useCallback((p: Profile, replace = false) => {
    current.current?.abort();
    const scope = new AbortController();
    current.current = scope;
    setProfile(p);
    setSession(null);
    setError(null);
    setLogoutError('');
    const expired = () => {
      if (!scope.signal.aborted) {
        scope.abort();
        setSession(null);
        setError('lost');
      }
    };
    identify(p, scope.signal, replace)
      .then((person) => {
        if (!scope.signal.aborted) setSession({ ...person, profile: p, expired });
      })
      .catch((e) => {
        if (scope.signal.aborted) return;
        if (e instanceof ApiError && e.status === 401) expired();
        else setError('offline');
      });
  }, []);
  useEffect(() => {
    const restore = () => select(localStorage.getItem('mc.account') ? 'USER' : guest());
    const changed = (event: StorageEvent) => {
      if (event.key === 'mc.account' || event.key === null) restore();
    };
    const request = setTimeout(restore, 0);
    window.addEventListener('storage', changed);
    return () => {
      window.removeEventListener('storage', changed);
      clearTimeout(request);
      current.current?.abort();
    };
  }, [select]);

  async function signIn(body: { username: string; password: string }, register: boolean) {
    const person = await api<Person>(register ? '/auth/register' : '/auth/login', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'X-Profile': 'USER' },
      body: JSON.stringify(body),
    });
    localStorage.setItem('mc.account', person.id);
    select('USER');
  }
  async function signOut() {
    if (session?.profile === 'USER') await api('/auth/logout', { method: 'POST' }, session);
    localStorage.removeItem('mc.account');
    dialog.current?.close();
    select(guest());
  }
  const member = profile === 'USER';
  return (
    <Account value={{ signIn, signOut }}>
      <Current value={session}>
        <header className="top">
          <div className="bar wrap">
            <Link className="brand" href="/" aria-label="MaterialCraft 首页">
              <i className="logo" />
              MaterialCraft
            </Link>
            <nav aria-label="主导航">
              <Link
                href="/"
                aria-current={path === '/' || path.startsWith('/templates/') ? 'page' : undefined}
              >
                <LayoutGrid />
                模板库
              </Link>
              <Link href="/history" aria-current={path === '/history' ? 'page' : undefined}>
                <History />
                我的记录
              </Link>
              <Link href="/profile" aria-current={path === '/profile' ? 'page' : undefined}>
                <UserRound />
                个人主页
              </Link>
            </nav>
            <div className="accountNav">
              {!member && (
                <Link className="loginLink" href="/login">
                  登录
                </Link>
              )}
              <button
                className="profile"
                onClick={() => dialog.current?.showModal()}
                aria-label="切换身份"
              >
                <b>{session?.displayName?.[0] ?? (member ? '·' : profile)}</b>
                <span>{session?.displayName ?? (member ? '账号' : '访客 ' + profile)}</span>
                <ChevronDown />
              </button>
            </div>
          </div>
        </header>
        <dialog ref={dialog} aria-label="切换身份">
          <div className="heading">
            <h2>切换身份</h2>
            <button aria-label="关闭" onClick={() => dialog.current?.close()}>
              <X />
            </button>
          </div>
          {member ? (
            <>
              <p>
                {session?.displayName} · {session?.username}　切换后会清空未提交的选择。
              </p>
              <Link
                className="option switchLink"
                href="/login"
                onClick={() => dialog.current?.close()}
              >
                登录其他账号
              </Link>
              <button
                className="option"
                onClick={() => signOut().catch((e) => setLogoutError(reason(e)))}
              >
                <LogOut />
                退出登录
              </button>
              {logoutError && <p role="alert">{logoutError}</p>}
            </>
          ) : (
            <>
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
            </>
          )}
        </dialog>
        {error && (
          <div className="wrap notice" role="alert">
            {error === 'lost'
              ? member
                ? '登录已过期，请重新登录。'
                : '档案已失效。新建后无法取回该档案的旧记录。'
              : '无法连接身份服务，请检查网络或浏览器存储权限。'}
            {member && error === 'lost' ? (
              <>
                <Link href="/login">重新登录</Link>
                <button onClick={() => void signOut()}>返回访客</button>
              </>
            ) : (
              <button onClick={() => select(profile, error === 'lost')}>
                {error === 'lost' ? '新建档案' : '重试'}
              </button>
            )}
          </div>
        )}
        {children}
      </Current>
    </Account>
  );
}
