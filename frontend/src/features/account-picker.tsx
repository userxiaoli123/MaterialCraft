'use client';

import { useRef, useState } from 'react';
import { useRouter } from 'next/navigation';
import { ArrowRight, LoaderCircle } from 'lucide-react';
import { useAccount } from './identity';
import { reason } from '../lib/api';

const examples = [
  { name: '林溪', username: 'demo01', password: 'CraftDemo01' },
  { name: '陆遥', username: 'demo02', password: 'CraftDemo02' },
];

export function AccountPicker({ goToProfile = false }: { goToProfile?: boolean }) {
  const { signIn, session, enabled, error, loading, retry } = useAccount();
  const router = useRouter();
  const [busy, setBusy] = useState('');
  const [message, say] = useState('');
  const lock = useRef(false);

  async function choose({ username, password }: (typeof examples)[number]) {
    if (lock.current) return;
    lock.current = true;
    setBusy(username);
    say('');
    try {
      await signIn({ username, password });
      if (goToProfile) router.replace('/profile');
    } catch (e) {
      say(reason(e));
    } finally {
      lock.current = false;
      setBusy('');
    }
  }

  return (
    <main className="wrap loginPage">
      <section className="loginPanel">
        <h1>{session ? '切换账号' : '选择测试账号登录'}</h1>
        {error ? (
          <p role="alert">
            {error} <button onClick={retry}>重试</button>
          </p>
        ) : loading && !busy ? (
          <p role="status">正在读取登录状态…</p>
        ) : !enabled ? (
          <p>测试账号已关闭。</p>
        ) : (
          <>
            <div className="demos">
              {examples.map((example) => (
                <button
                  key={example.username}
                  disabled={!!busy || example.username === session?.username}
                  onClick={() => choose(example)}
                >
                  <b className="avatar">{example.name[0]}</b>
                  <span>
                    <strong>{example.name}</strong>
                    <small>{example.username}</small>
                  </span>
                  {busy === example.username ? (
                    <LoaderCircle className="spin" />
                  ) : example.username === session?.username ? (
                    <small>当前账号</small>
                  ) : (
                    <ArrowRight />
                  )}
                </button>
              ))}
            </div>
            <small>同一账号的作品对所有使用者可见，请勿上传私人图片。</small>
            {message && (
              <p role="alert" className="danger">
                {message}
              </p>
            )}
          </>
        )}
      </section>
    </main>
  );
}
