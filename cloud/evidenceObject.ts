import firebase from '../firebase-applet-config.json' with { type: 'json' };

const objectPath = /^users\/[A-Za-z0-9_-]{1,128}\/evidence\/[A-Za-z0-9_-]{1,100}\/(package_[a-f0-9]{64}\.zip|manifest_[a-f0-9]{64}\.json|chunk_[0-9]+_[a-f0-9]{64}\.(mp4|wav))$/;
const downloadLimit = 512 * 1024 * 1024;
const responseHeaders = { 'Cache-Control': 'no-store', 'X-Content-Type-Options': 'nosniff' };
const types: Readonly<Record<string, string>> = {
  zip: 'application/zip',
  json: 'application/json',
  mp4: 'video/mp4',
  wav: 'audio/wav',
};

function problem(status: number, message: string, headers: HeadersInit = responseHeaders) {
  return new Response(message, { status, headers });
}

/** Firebase applies the owner's Storage rules using the original user token. */
export async function evidenceObjectResponse(incoming: Request, upstreamFetch: typeof fetch = fetch): Promise<Response> {
  if (incoming.method !== 'GET') return problem(405, 'GET required.', { ...responseHeaders, Allow: 'GET' });

  const authorization = incoming.headers.get('authorization') ?? '';
  const match = authorization.length <= 8192 && /^Bearer ([A-Za-z0-9._~+/=-]+)$/i.exec(authorization);
  if (!match) return problem(401, 'Firebase authentication required.');

  const key = new URL(incoming.url).searchParams.get('path') ?? '';
  if (key.length > 512 || !objectPath.test(key)) return problem(400, 'Invalid evidence object.');

  const url = `https://firebasestorage.googleapis.com/v0/b/${encodeURIComponent(firebase.storageBucket)}/o/${encodeURIComponent(key)}?alt=media`;
  const signal = AbortSignal.any([incoming.signal, AbortSignal.timeout(90_000)]);

  try {
    const upstream = await upstreamFetch(url, {
      headers: { Authorization: `Firebase ${match[1]}` },
      cache: 'no-store',
      redirect: 'manual',
      signal,
    });
    if (!upstream.ok) {
      void upstream.body?.cancel().catch(() => {});
      const status = upstream.status >= 400 ? upstream.status : 502;
      return problem(status, 'Cloud evidence read was refused or unavailable.');
    }
    if (!upstream.body) return problem(502, 'Cloud evidence download failed.');

    if (Number(upstream.headers.get('content-length')) > downloadLimit) {
      void upstream.body.cancel().catch(() => {});
      return problem(413, 'Evidence object exceeds supported download size.');
    }

    const reader = upstream.body.getReader();
    let bytesRead = 0;
    const body = new ReadableStream<Uint8Array>({
      async pull(controller) {
        const next = await reader.read();
        if (next.done) {
          controller.close();
          return;
        }
        bytesRead += next.value.byteLength;
        if (bytesRead > downloadLimit) {
          void reader.cancel().catch(() => {});
          throw new Error('Evidence object exceeds supported download size.');
        }
        controller.enqueue(next.value);
      },
      cancel(reason) { return reader.cancel(reason); },
    });

    const extension = key.slice(key.lastIndexOf('.') + 1);
    return new Response(body, { headers: { ...responseHeaders, 'Content-Type': types[extension] } });
  } catch {
    return problem(502, 'Cloud evidence download failed.');
  }
}
