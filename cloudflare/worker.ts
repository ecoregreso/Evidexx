import { evidenceObjectResponse } from '../cloud/evidenceObject.ts';
import { androidApkResponse } from './androidApk.ts';
import { handleOpenAiRequest, openAiHealth, openAiRoutes, type OpenAiEnv } from '../cloud/openAi.ts';

interface Env extends OpenAiEnv {
  ASSETS: { fetch(request: Request): Promise<Response> };
  EVIDDEX_NODE_ORIGIN?: string;
}

const originRoutes = new Map([
  ['/api/health', 'GET'],
  ['/api/download/apk', 'GET'],
  ['/api/download/apk/metadata', 'GET'],
  ...openAiRoutes.map(path => [path, 'POST'] as const),
]);
const privateHeaders = { 'Cache-Control': 'no-store', 'X-Content-Type-Options': 'nosniff' };

function jsonError(status: number, error: string, extra: HeadersInit = {}) {
  const headers = new Headers(privateHeaders);
  for (const [name, value] of new Headers(extra)) headers.set(name, value);
  return Response.json({ success: false, error }, { status, headers });
}

function backendOrigin(value: string, currentOrigin: string): string | null {
  try {
    const url = new URL(value);
    if (url.protocol === 'https:' && url.origin !== currentOrigin &&
        !url.username && !url.password && url.pathname === '/' && !url.search && !url.hash) return url.origin;
  } catch {
    // Invalid configuration is reported without echoing the URL.
  }
  return null;
}

function releaseDownload(location: string | null): URL | null {
  try {
    const url = new URL(location ?? '');
    if (url.origin === 'https://github.com' && !url.username && !url.password &&
        /^\/[\w.-]+\/[\w.-]+\/releases\/download\/[^/]+\/[^/]+\.apk$/i.test(url.pathname)) return url;
  } catch {
    // Only absolute GitHub release asset links can leave this endpoint.
  }
  return null;
}

async function originResponse(incoming: Request, url: URL, origin: string, upstreamFetch: typeof fetch) {
  const target = new URL(url.pathname, origin);
  target.search = url.search;
  const requestHeaders = new Headers();
  for (const name of ['accept', 'content-type', 'range']) {
    const value = incoming.headers.get(name);
    if (value) requestHeaders.set(name, value);
  }
  const authorization = incoming.headers.get('authorization');
  if (openAiRoutes.includes(url.pathname) && authorization && authorization.length <= 8192 &&
      /^Bearer [\w-]+\.[\w-]+\.[\w-]+$/i.test(authorization)) {
    requestHeaders.set('authorization', authorization);
  }
  try {
    const upstream = await upstreamFetch(target, {
      method: incoming.method,
      headers: requestHeaders,
      body: incoming.method === 'POST' ? incoming.body : undefined,
      redirect: 'manual',
      cache: 'no-store',
      signal: incoming.signal,
    });
    if (upstream.status >= 300 && upstream.status < 400) {
      void upstream.body?.cancel().catch(() => {});
      const download = url.pathname === '/api/download/apk' && releaseDownload(upstream.headers.get('location'));
      return download
        ? new Response(null, { status: 302, headers: { ...privateHeaders, Location: download.href } })
        : jsonError(502, 'Unexpected redirect from the Evidexx server.');
    }
    const responseHeaders = new Headers(privateHeaders);
    for (const name of ['content-type', 'content-disposition', 'content-range', 'accept-ranges', 'allow']) {
      const value = upstream.headers.get(name);
      if (value) responseHeaders.set(name, value);
    }
    return new Response(upstream.body, { status: upstream.status, headers: responseHeaders });
  } catch {
    return jsonError(502, 'The Evidexx server is unavailable.');
  }
}

export async function handleEvidexxRequest(incoming: Request, env: Env, upstreamFetch: typeof fetch = fetch): Promise<Response> {
  const url = new URL(incoming.url);
  if (url.pathname === '/api/evidence/cloud-object') return evidenceObjectResponse(incoming, upstreamFetch);
  if (url.pathname === '/api' || url.pathname.startsWith('/api/')) {
    const method = originRoutes.get(url.pathname);
    if (!method) return jsonError(404, 'API route not found.');
    if (incoming.method !== method) return jsonError(405, `${method} required.`, { Allow: method });

    if (env.OPENAI_API_KEY?.trim()) {
      if (url.pathname === '/api/health') return openAiHealth(env);
      if (openAiRoutes.includes(url.pathname)) return handleOpenAiRequest(incoming, env, upstreamFetch);
    }
    if (!env.EVIDDEX_NODE_ORIGIN && url.pathname === '/api/health') {
      return Response.json({ status: 'ok', aiEnabled: false, timestamp: new Date().toISOString() }, { headers: privateHeaders });
    }
    if (!env.EVIDDEX_NODE_ORIGIN && (url.pathname === '/api/download/apk' || url.pathname === '/api/download/apk/metadata')) {
      return androidApkResponse(incoming, url, upstreamFetch);
    }
    const origin = backendOrigin(env.EVIDDEX_NODE_ORIGIN ?? '', url.origin);
    if (!origin) return jsonError(503, 'This feature requires the configured Evidexx Node server.');
    return originResponse(incoming, url, origin, upstreamFetch);
  }

  if (incoming.method !== 'GET' && incoming.method !== 'HEAD') return jsonError(405, 'GET or HEAD required.', { Allow: 'GET, HEAD' });
  const asset = await env.ASSETS.fetch(incoming);
  const isNavigation = incoming.headers.get('sec-fetch-mode') === 'navigate' || incoming.headers.get('accept')?.includes('text/html');
  const hasFileExtension = /\.[^/]+$/.test(url.pathname);
  if (asset.status !== 404 || !isNavigation || hasFileExtension) return asset;

  void asset.body?.cancel().catch(() => {});
  const app = url.pathname.startsWith('/offline-vault/') ? '/offline-vault/' : '/';
  return env.ASSETS.fetch(new Request(new URL(app, url.origin), incoming));
}

export default {
  fetch(incoming: Request, env: Env) { return handleEvidexxRequest(incoming, env); },
};
