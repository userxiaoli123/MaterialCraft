import { defineConfig } from 'eslint/config';
import next from 'eslint-config-next/core-web-vitals';
import ts from 'eslint-config-next/typescript';
export default defineConfig([
  ...next,
  ...ts,
  {
    // Local file previews and authenticated object URLs never pass through the image optimizer.
    rules: { '@next/next/no-img-element': 'off' },
  },
]);
