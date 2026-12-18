import { Workspace } from '../../../features/workspace';
export default async function Page({
  params,
  searchParams,
}: {
  params: Promise<{ id: string }>;
  searchParams: Promise<Record<string, string | undefined>>;
}) {
  const [{ id }, { category, stepMs, failAt }] = await Promise.all([params, searchParams]);
  return <Workspace key={id} editor={{ id, category, stepMs, failAt }} />;
}
