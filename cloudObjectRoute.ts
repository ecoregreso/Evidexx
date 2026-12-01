import type { IncomingMessage, ServerResponse } from 'node:http';
import { Readable } from 'node:stream';
import { pipeline } from 'node:stream/promises';
import { evidenceObjectResponse } from './cloud/evidenceObject.ts';

/** Node and the Worker expose the same private evidence endpoint. */
export async function cloudObjectRoute(req: IncomingMessage, res: ServerResponse, upstreamFetch: typeof fetch = fetch): Promise<void> {
  const disconnected = new AbortController();
  const abort = () => disconnected.abort();
  res.once('close', abort);
  try {
    const authorization = req.headers.authorization;
    const request = new Request(new URL(req.url ?? '/', 'http://localhost'), {
      method: req.method === 'GET' ? 'GET' : 'POST',
      headers: typeof authorization === 'string' ? { Authorization: authorization } : {},
      signal: disconnected.signal,
    });
    const response = await evidenceObjectResponse(request, upstreamFetch);
    res.statusCode = response.status;
    for (const [key, value] of response.headers) res.setHeader(key, value);
    if (response.body) await pipeline(Readable.fromWeb(response.body as import('node:stream/web').ReadableStream<Uint8Array>), res);
    else res.end();
  } catch {
    if (!res.headersSent && !res.destroyed) {
      res.statusCode = 502;
      res.setHeader('Cache-Control', 'no-store');
      res.setHeader('X-Content-Type-Options', 'nosniff');
      res.end('Cloud evidence download failed.');
    } else if (!res.destroyed) {
      res.destroy();
    }
  } finally {
    res.off('close', abort);
  }
}
