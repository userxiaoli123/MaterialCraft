'use client';

import {
  use,
  createContext,
  useCallback,
  useEffect,
  useRef,
  useState,
  type ReactNode,
} from 'react';
import Link from 'next/link';
import { usePathname } from 'next/navigation';
import { History, LayoutGrid } from 'lucide-react';
import { api, ApiError, reason, type Person, type Session } from '../lib/api';

type Options = { demos: boolean; person: Person | null };
type AccountState = {
  session: Session | null;
  enabled: boolean;
  loading: boolean;
  error: string;
  retry: () => void;
  signIn: (body: { username: string; password: string }) => Promise<void>;
  signOut: () => Promise<void>;
};
const Account = createContext<AccountState | null>(null);
export const useAccount = () => use(Account)!;
export const useSession = () => useAccount().session;

export function Shell({ children }: { children: ReactNode }) {
  const path = usePathname() ?? '';
  const [session, setSession] = useState<Session | null>(null);
  const [enabled, setEnabled] = useState(false);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const current = useRef<AbortController | null>(null);
  const channel = useRef<BroadcastChannel | null>(null);

  const restore = useCallback(async (expectedId?: string) => {
    current.current?.abort();
    const scope = new AbortController();
    current.current = scope;
    setSession(null);
    setError('');
    setLoading(true);
    try {
      const { person, demos } = await api<Options>('/auth/options', { signal: scope.signal });
      scope.signal.throwIfAborted();
      setEnabled(demos);
      if (expectedId && person?.id !== expectedId) {
        setError('登录状态未保存，请允许本站使用 Cookie 后重试。');
        return;
      }
      if (person)
        setSession({
          ...person,
          profile: 'USER',
          expired: () => {
            if (scope.signal.aborted) return;
            scope.abort();
            setSession(null);
          },
        });
      return person;
    } catch (e) {
      if (!scope.signal.aborted) setError(reason(e));
    } finally {
      if (!scope.signal.aborted) setLoading(false);
    }
  }, []);

  useEffect(() => {
    const update = () => void restore();
    const request = setTimeout(update, 0);
    const onShow = (event: PageTransitionEvent) => {
      if (event.persisted) update();
    };
    window.addEventListener('pageshow', onShow);
    if (typeof BroadcastChannel !== 'undefined') {
      channel.current = new BroadcastChannel('mc-session');
      channel.current.onmessage = update;
    }
    return () => {
      clearTimeout(request);
      current.current?.abort();
      channel.current?.close();
      window.removeEventListener('pageshow', onShow);
    };
  }, [restore]);

  async function signIn(body: { username: string; password: string }) {
    const person = await api<Person>('/auth/login', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'X-Profile': 'USER' },
      body: JSON.stringify(body),
    });
    channel.current?.postMessage('changed');
    const confirmed = await restore(person.id);
    if (!confirmed) throw new Error('Session unavailable');
  }

  async function signOut() {
    if (!session) return;
    try {
      await api('/auth/logout', { method: 'POST' }, session);
    } catch (e) {
      if (!(e instanceof ApiError && e.status === 401)) throw e;
    }
    current.current?.abort();
    setSession(null);
    channel.current?.postMessage('changed');
  }

  return (
    <Account
      value={{ session, enabled, loading, error, retry: () => void restore(), signIn, signOut }}
    >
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
          </nav>
          <div className="accountNav">
            {session ? (
              <Link
                className="profile"
                href="/profile"
                aria-label={session.displayName + '的个人主页'}
              >
                <b>{session.displayName?.[0]}</b>
                <span>{session.displayName}</span>
              </Link>
            ) : !loading && path !== '/login' ? (
              <Link className="loginLink" href="/login">
                登录
              </Link>
            ) : null}
          </div>
        </div>
      </header>
      {children}
    </Account>
  );
}
