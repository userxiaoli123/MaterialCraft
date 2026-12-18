import type { NextApiRequest, NextApiResponse } from 'next';
import { request, type OutgoingHttpHeaders } from 'node:http';

export const config = { api: { bodyParser: false, responseLimit: false } };

// Only forward business headers. Never accept a browser-supplied client IP.
const allowed = [
  'accept', 'content-type', 'content-length', 'cookie', 'origin', 'x-profile',
  'x-expected-user', 'idempotency-key', 'x-demo-fail-at', 'x-demo-step-ms',
];

export default async function proxy(req: NextApiRequest, res: NextApiResponse) {
  const origin = new URL(process.env.API_INTERNAL_ORIGIN ?? 'http://api:8080');
  const headers: OutgoingHttpHeaders = {};
  for (const name of allowed) {
    const value = req.headers[name];
    if (value !== undefined) headers[name] = value;
  }
  const peer = req.socket.remoteAddress;
  if (peer) headers['x-mc-client-ip'] = peer;
  const path = req.url ?? '';
  if (!path.startsWith('/api/v1/')) return res.status(404).end();

  await new Promise<void>((resolve) => {
    const upstream = request(origin, { path, method: req.method, headers }, (reply) => {
      res.statusCode = reply.statusCode ?? 502;
      for (const [name, value] of Object.entries(reply.headers)) {
        if (value !== undefined && !['connection','transfer-encoding','keep-alive'].includes(name))
          res.setHeader(name, value);
      }
      reply.on('error', () => res.destroy());
      reply.pipe(res);
    });
    upstream.setTimeout(35000, () => upstream.destroy(new Error('Gateway timeout')));
    upstream.on('error', () => {
      if (res.headersSent) res.destroy();
      else if (!res.destroyed) res.status(502).json({code:'GATEWAY_ERROR', message:'无法连接制作服务'});
    });
    res.on('finish', resolve);
    res.on('close', () => { upstream.destroy(); resolve(); });
    req.on('aborted', () => upstream.destroy());
    req.pipe(upstream);
  });
}
