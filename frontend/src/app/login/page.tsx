'use client';

import { useRef, useState, type FormEvent } from 'react';
import { useRouter } from 'next/navigation';
import { ArrowRight, Check, Eye, EyeOff, LockKeyhole, UserRound } from 'lucide-react';
import { useAccount } from '../../features/identity';
import { useRead } from '../../features/catalog';
import { reason } from '../../lib/api';

const examples = [
  { name: '林溪', username: 'demo01', password: 'CraftDemo01' },
  { name: '陆遥', username: 'demo02', password: 'CraftDemo02' },
];

export default function Login() {
  const { signIn } = useAccount();
  const options = useRead<{ demos: boolean }>('/auth/options');
  const router = useRouter();
  const [register, changeMode] = useState(false);
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [visible, reveal] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const lock = useRef(false);

  async function submit(event: FormEvent) {
    event.preventDefault();
    if (lock.current) return;
    lock.current = true;
    setBusy(true);
    setError('');
    try {
      await signIn({ username, password }, register);
      router.replace('/profile');
    } catch (e) {
      setError(reason(e));
      lock.current = false;
      setBusy(false);
    }
  }

  return (
    <main className="wrap loginPage">
      <div className="loginPanel">
        <div className="loginArt" aria-hidden="true">
          <img src="/api/v1/covers/demo-postcard" alt="" />
          <div>
            <span>MaterialCraft</span>
            <h2>把旅途装进明信片</h2>
          </div>
        </div>
        <form className="credentials" onSubmit={submit}>
          <h1>{register ? '创建私人账号' : '登录工作室'}</h1>
          <p>{register ? '访客记录会保留在原档案中。' : '登录后，可跨设备查看进度和下载作品。'}</p>
          <label htmlFor="account">账号</label>
          <div className="field">
            <UserRound />
            <input
              id="account"
              autoComplete="username"
              required
              pattern="[A-Za-z0-9_]{4,32}"
              placeholder="4–32 位字母、数字或下划线"
              value={username}
              maxLength={32}
              onChange={(e) => setUsername(e.target.value)}
            />
          </div>
          <label htmlFor="password">密码</label>
          <div className="field">
            <LockKeyhole />
            <input
              id="password"
              type={visible ? 'text' : 'password'}
              required
              minLength={register ? 12 : 1}
              maxLength={128}
              autoComplete={register ? 'new-password' : 'current-password'}
              placeholder={register ? '至少 12 位' : '请输入密码'}
              value={password}
              onChange={(e) => setPassword(e.target.value)}
            />
            <button
              type="button"
              aria-label={visible ? '隐藏密码' : '显示密码'}
              onClick={() => reveal(!visible)}
            >
              {visible ? <EyeOff /> : <Eye />}
            </button>
          </div>
          {error && (
            <p role="alert" className="danger">
              {error}
            </p>
          )}
          <button className="primary" disabled={busy}>
            {busy ? '正在验证…' : register ? '注册并登录' : '登录'}
            <ArrowRight />
          </button>
          <button
            type="button"
            className="mode"
            disabled={busy}
            onClick={() => {
              changeMode(!register);
              setUsername('');
              setPassword('');
              setError('');
              reveal(false);
            }}
          >
            {register ? '已有账号？返回登录' : '注册私人账号'}
          </button>
          {!register && options.error && (
            <button type="button" onClick={options.retry}>
              重新加载演示账号
            </button>
          )}
          {!register && options.data?.demos && (
            <div className="demos">
              <h3>
                演示账号 <small>点击填入</small>
              </h3>
              <div>
                {examples.map((example) => (
                  <button
                    key={example.username}
                    type="button"
                    disabled={busy}
                    aria-pressed={username === example.username && password === example.password}
                    onClick={() => {
                      setUsername(example.username);
                      setPassword(example.password);
                      setError('');
                    }}
                  >
                    <strong>
                      {example.name} · {example.username}
                    </strong>
                    <span>{example.password}</span>
                    {username === example.username && password === example.password && <Check />}
                  </button>
                ))}
              </div>
              <small>同一演示账号的作品公开共享，请勿上传私人图片。</small>
            </div>
          )}
        </form>
      </div>
    </main>
  );
}
