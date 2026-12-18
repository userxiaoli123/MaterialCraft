import type { NextConfig } from 'next';

const config: NextConfig = {
  output: 'standalone',
  poweredByHeader: false,
  async rewrites() {
    const url = process.env.API_INTERNAL_ORIGIN ?? 'http://api:8080';
    return [{ source: '/api/v1/:path*', destination: url + '/api/v1/:path*' }];
  },
};
export default config;
