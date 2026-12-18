// @vitest-environment node
import { afterEach, describe, expect, it } from 'vitest';
import {
  createServer,
  request as httpRequest,
  type IncomingHttpHeaders,
  type RequestListener,
  type Server,
  type ServerResponse,
} from 'node:http';
import type { AddressInfo } from 'node:net';
import type { NextApiRequest, NextApiResponse } from 'next';
import proxy from '../pages/api/v1/[...path]';

const originalOrigin = process.env.API_INTERNAL_ORIGIN;

function nextResponse(res: ServerResponse) {
  const out = res as NextApiResponse;
  out.status = (code) => {
    res.statusCode = code;
    return out;
  };
  out.json = (body) => {
    res.setHeader('content-type', 'application/json');
    res.end(JSON.stringify(body));
    return out;
  };
  return out;
}

async function listen(handler: RequestListener) {
  const server = createServer(handler);
  await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', resolve));
  const { port } = server.address() as AddressInfo;
  return { server, url: `http://127.0.0.1:${port}` };
}

async function close(server: Server) {
  if (!server.listening) return;
  await new Promise<void>((resolve, reject) => {
    server.close((error) => (error ? reject(error) : resolve()));
  });
}

async function send(
  url: string,
  options: { method?: string; headers?: Record<string, string>; body?: Buffer } = {},
) {
  const target = new URL(url);
  return new Promise<{ status: number; headers: IncomingHttpHeaders; body: Buffer }>(
    (resolve, reject) => {
      const req = httpRequest(
        target,
        { method: options.method ?? 'GET', headers: options.headers },
        (res) => {
          const chunks: Buffer[] = [];
          res.on('data', (chunk) => chunks.push(Buffer.from(chunk)));
          res.on('end', () =>
            resolve({
              status: res.statusCode ?? 0,
              headers: res.headers,
              body: Buffer.concat(chunks),
            }),
          );
        },
      );
      req.on('error', reject);
      if (options.body) req.end(options.body);
      else req.end();
    },
  );
}

afterEach(() => {
  if (originalOrigin === undefined) delete process.env.API_INTERNAL_ORIGIN;
  else process.env.API_INTERNAL_ORIGIN = originalOrigin;
});

describe('same-origin API proxy', () => {
  it('streams multipart data and business headers with a trusted source IP', async () => {
    let upstreamHeaders: IncomingHttpHeaders = {};
    let upstreamUrl = '';
    let upstreamBody = Buffer.alloc(0);
    const upstream = await listen((req, res) => {
      upstreamHeaders = req.headers;
      upstreamUrl = req.url ?? '';
      const chunks: Buffer[] = [];
      req.on('data', (chunk) => chunks.push(Buffer.from(chunk)));
      req.on('end', () => {
        upstreamBody = Buffer.concat(chunks);
        res.statusCode = 201;
        res.setHeader('content-type', 'image/png');
        res.setHeader('set-cookie', 'mc_a=issued; HttpOnly; SameSite=Strict');
        res.setHeader('x-request-id', 'request-1');
        res.end(Buffer.from([0, 255, 1, 2]));
      });
    });
    const web = await listen((req, res) => {
      void proxy(req as NextApiRequest, nextResponse(res));
    });

    try {
      process.env.API_INTERNAL_ORIGIN = upstream.url;
      const payload = Buffer.from([0, 1, 2, 255, 254, 3]);
      const reply = await send(web.url + '/api/v1/assets?slot=1', {
        method: 'POST',
        headers: {
          accept: 'application/json',
          'content-type': 'multipart/form-data; boundary=boundary-1',
          'content-length': String(payload.length),
          cookie: 'mc_a=browser-cookie',
          origin: 'http://localhost:3000',
          'x-profile': 'A',
          'x-expected-user': 'user-1',
          'idempotency-key': 'key-1',
          'x-demo-fail-at': 'GENERATE',
          'x-demo-step-ms': '25',
          'x-mc-client-ip': '203.0.113.200',
          'x-forwarded-for': '203.0.113.201',
          'x-untrusted-header': 'drop-me',
        },
        body: payload,
      });

      expect(reply.status).toBe(201);
      expect(reply.body).toEqual(Buffer.from([0, 255, 1, 2]));
      expect(reply.headers['set-cookie']).toEqual(['mc_a=issued; HttpOnly; SameSite=Strict']);
      expect(reply.headers['x-request-id']).toBe('request-1');

      expect(upstreamUrl).toBe('/api/v1/assets?slot=1');
      expect(upstreamHeaders.cookie).toBe('mc_a=browser-cookie');
      expect(upstreamHeaders['x-profile']).toBe('A');
      expect(upstreamHeaders['x-expected-user']).toBe('user-1');
      expect(upstreamHeaders['idempotency-key']).toBe('key-1');
      expect(upstreamHeaders['x-demo-fail-at']).toBe('GENERATE');
      expect(upstreamHeaders['x-demo-step-ms']).toBe('25');
      expect(upstreamHeaders['x-mc-client-ip']).toBe('127.0.0.1');
      expect(upstreamHeaders['x-forwarded-for']).toBeUndefined();
      expect(upstreamHeaders['x-untrusted-header']).toBeUndefined();
      expect(upstreamBody).toEqual(payload);
    } finally {
      await close(web.server);
      await close(upstream.server);
    }
  });

  it('preserves rate-limit responses and reports an unavailable upstream', async () => {
    const upstream = await listen((_req, res) => {
      res.statusCode = 429;
      res.setHeader('content-type', 'application/json;charset=UTF-8');
      res.setHeader('retry-after', '7');
      res.setHeader('x-ratelimit-limit', '20');
      res.end(JSON.stringify({ code: 'RATE_LIMITED', message: 'slow down', field: null }));
    });
    const web = await listen((req, res) => {
      void proxy(req as NextApiRequest, nextResponse(res));
    });

    try {
      process.env.API_INTERNAL_ORIGIN = upstream.url;
      const limited = await send(web.url + '/api/v1/tasks');
      expect(limited.status).toBe(429);
      expect(limited.headers['retry-after']).toBe('7');
      expect(limited.headers['x-ratelimit-limit']).toBe('20');
      expect(JSON.parse(limited.body.toString())).toMatchObject({ code: 'RATE_LIMITED' });

      await close(upstream.server);
      const failed = await send(web.url + '/api/v1/templates');
      expect(failed.status).toBe(502);
      expect(JSON.parse(failed.body.toString())).toMatchObject({ code: 'GATEWAY_ERROR' });
    } finally {
      await close(upstream.server);
      await close(web.server);
    }
  });
});
