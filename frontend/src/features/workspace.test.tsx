// @vitest-environment jsdom
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { render, fireEvent, screen, cleanup, act } from '@testing-library/react';
import { Form } from './workspace';
import { Tracker } from './tasks/tracker';
import { api, type Template, type Session } from '../lib/api';

vi.mock('../lib/api', async (orig) => ({
  ...(await orig<typeof import('../lib/api')>()),
  api: vi.fn(),
}));
const call = vi.mocked(api);
const template: Template = {
  id: 'pet',
  categoryId: 'pets',
  title: '萌宠',
  description: '',
  coverUrl: '',
  requiredImageCount: 1,
  maxImagePixels: 24000000,
  maxImageSide: 8192,
  maxFileSizeBytes: 5242880,
  acceptedMimeTypes: ['image/png'],
};
const user: Session = { id: 'viewer', profile: 'USER', expired: vi.fn() };
function choose(name: string, type = 'image/png') {
  fireEvent.change(screen.getByLabelText(/(选择|替换)图片 1/), {
    target: { files: [new File(['test'], name, { type })] },
  });
}
function submit() {
  return screen.getByRole('button', { name: '开始制作' }) as HTMLButtonElement;
}
beforeEach(() => {
  URL.createObjectURL = vi.fn(() => 'blob:photo');
  URL.revokeObjectURL = vi.fn();
  sessionStorage.clear();
  render(
    <Form session={user} template={template} tracker={new Tracker(user)} editor={{ id: 'pet' }} />,
  );
});
afterEach(() => {
  cleanup();
  vi.resetAllMocks();
});

it('prevents invalid uploads and keeps a removed upload from returning', async () => {
  choose('wrong.jpg', 'image/jpeg');
  expect(call).not.toHaveBeenCalled();
  const pending = Promise.withResolvers<{ id: string }>();
  call.mockReturnValueOnce(pending.promise);
  choose('a.png');
  fireEvent.click(screen.getByRole('button', { name: '移除图片 1' }));
  await act(async () => pending.resolve({ id: 'removed' }));
  expect(submit().disabled).toBe(true);
  expect(screen.queryByRole('img')).toBeNull();
  expect(URL.revokeObjectURL).toHaveBeenCalled();
});

it('uses the replacement only, blocks duplicate clicks and reuses the lost request key', async () => {
  const slow = Promise.withResolvers<{ id: string }>();
  const send = Promise.withResolvers<unknown>();
  call
    .mockReturnValueOnce(slow.promise)
    .mockResolvedValueOnce({ id: 'new' })
    .mockReturnValueOnce(send.promise);
  choose('before.png');
  choose('after.png');
  await act(async () => slow.resolve({ id: 'old' }));
  expect(submit().disabled).toBe(false);
  const button = submit();
  fireEvent.click(button);
  fireEvent.click(button);
  expect(call).toHaveBeenCalledTimes(3);
  const original = call.mock.calls[2][1]!;
  expect(JSON.parse(original.body as string).assetIds).toEqual(['new']);
  await act(async () => send.reject(new Error('offline')));
  call.mockRejectedValueOnce(new Error('offline'));
  await act(async () => {
    fireEvent.click(screen.getByRole('button', { name: '确认原提交' }));
  });
  expect(call.mock.calls[3][1]?.headers).toEqual(original.headers);
  expect(call.mock.calls[3][1]?.body).toEqual(original.body);
});
