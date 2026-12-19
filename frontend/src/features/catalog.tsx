'use client';
import Link from 'next/link';
import { useState, useEffect } from 'react';
import {
  ArrowUpRight,
  Image as ImageIcon,
  Images,
  LayoutGrid,
  PawPrint,
  Sun,
  WandSparkles,
} from 'lucide-react';
import { api, reason, type Session, type Template } from '../lib/api';

export function useRead<T>(path: string, session?: Session, revision?: string) {
  const [tries, retry] = useState(0);
  const [state, set] = useState<{ path: string; tries: number; data?: T; error?: string }>();
  useEffect(() => {
    const scope = new AbortController();
    api<T>(path, { signal: scope.signal }, session)
      .then((data) => {
        if (!scope.signal.aborted) set({ path, tries, data });
      })
      .catch((e) => {
        if (!scope.signal.aborted) set({ path, tries, error: reason(e) });
      });
    return () => scope.abort();
  }, [path, tries, session, revision]);
  return {
    ...(state?.path === path && state?.tries === tries ? state : {}),
    retry: () => retry((i) => i + 1),
  };
}
export function Cover({ template: t }: { template: Template }) {
  const [broken, set] = useState(false);
  return broken ? (
    <div className="placeholder">
      <ImageIcon />
      封面暂不可用
    </div>
  ) : (
    <img src={t.coverUrl} alt={t.title} onError={() => set(true)} />
  );
}
const symbols: Record<string, typeof Sun> = { creative: WandSparkles, life: Sun, pets: PawPrint };
type Category = { id: string; name: string };

export function Catalog({ category }: { category: string }) {
  const categories = useRead<{ items: Category[] }>('/categories');
  const list = useRead<{ items: Template[] }>(
    '/templates' + (category ? '?categoryId=' + encodeURIComponent(category) : ''),
  );
  return (
    <main className="wrap gallery">
      <div className="title">
        <h1>模板库</h1>
        <p>选一个喜欢的模板，开始你的创作。</p>
      </div>
      <div className="filters" aria-label="按分类筛选">
        {[{ id: '', name: '全部' }, ...(categories.data?.items ?? [])].map((c) => {
          const Icon = symbols[c.id] ?? LayoutGrid;
          return (
            <Link
              key={c.id}
              href={c.id ? '/?category=' + encodeURIComponent(c.id) : '/'}
              scroll={false}
              aria-current={category === c.id ? 'true' : undefined}
            >
              <Icon />
              {c.name}
            </Link>
          );
        })}
        {categories.error && <button onClick={categories.retry}>重试分类</button>}
      </div>
      {list.error ? (
        <div className="empty" role="alert">
          {list.error}
          <button onClick={list.retry}>重新加载</button>
        </div>
      ) : !list.data ? (
        <div className="galleryGrid" aria-label="正在加载模板">
          {Array.from({ length: 6 }, (_, i) => (
            <div className="skeleton" key={i} />
          ))}
        </div>
      ) : !list.data.items.length ? (
        <div className="empty">
          这个分类暂时没有模板 <Link href="/">查看全部</Link>
        </div>
      ) : (
        <div className="galleryGrid">
          {list.data.items.map((t) => (
            <Link
              key={t.id}
              className="card"
              href={
                '/templates/' +
                encodeURIComponent(t.id) +
                (category ? '?category=' + encodeURIComponent(category) : '')
              }
            >
              <Cover template={t} />
              <span className="count">
                <Images />
                {t.requiredImageCount} 张
              </span>
              <span className="cardTitle">
                {t.title}
                <ArrowUpRight />
              </span>
            </Link>
          ))}
        </div>
      )}
    </main>
  );
}
