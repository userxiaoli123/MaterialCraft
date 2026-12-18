import { Catalog } from '../features/catalog';
export default async function Home({
  searchParams,
}: {
  searchParams: Promise<{ category?: string }>;
}) {
  const { category } = await searchParams;
  return <Catalog category={category ?? ''} />;
}
