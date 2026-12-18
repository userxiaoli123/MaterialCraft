import './globals.css';
import { Shell } from '../features/identity';
export const metadata = {
  title: 'MaterialCraft · 素材工作室',
  description: '挑选模板，制作属于你的创意图片',
};
export default function Layout({ children }: { children: React.ReactNode }) {
  return (
    <html lang="zh-CN">
      <body>
        <Shell>{children}</Shell>
      </body>
    </html>
  );
}
