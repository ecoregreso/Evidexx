import assert from 'node:assert/strict';
import { test } from 'node:test';
import { handleEvidexxRequest } from '../cloudflare/worker.ts';

const host = 'https://evidexx.example';
const path = 'users/fixture/evidence/emergency/chunk_1_' + 'a'.repeat(64) + '.mp4';
const objectUrl = '/api/evidence/cloud-object?path=' + encodeURIComponent(path);
const incoming = (pathname, init) => new Request(host + pathname, init);
const unexpectedFetch = async () => assert.fail('No upstream request expected');
const bundles = new Map([['/', 'main app'], ['/offline-vault/', 'encrypted vault'], ['/sw.js', 'service worker']]);
const assets = { fetch: async (request) => {
  const pathname = new URL(request.url).pathname;
  return bundles.has(pathname) ? new Response(bundles.get(pathname)) : new Response('Missing file', { status: 404 });
} };

const apkSha = '1'.repeat(64);
const apkUrl = 'https://github.com/ecoregreso/Evidexx/releases/download/v1.1.0/eviddex-android.apk';
const apkAsset = { state: 'uploaded', name: 'eviddex-android.apk', size: 235_000_000, digest: `sha256:${apkSha}`, browser_download_url: apkUrl };
const apkRelease = { tag_name: 'v1.1.0', draft: false, prerelease: false, assets: [apkAsset] };

test('Worker advertises and redirects to the same published APK by SHA-256', async () => {
  const getRelease = async (url, options) => {
    assert.equal(String(url), 'https://api.github.com/repos/ecoregreso/Evidexx/releases/latest');
    assert.equal(options.redirect, 'manual');
    return Response.json(apkRelease);
  };
  const env = { ASSETS: assets };
  const response = await handleEvidexxRequest(incoming('/api/download/apk/metadata'), env, getRelease);
  assert.equal(response.status, 200);
  assert.equal(response.headers.get('cache-control'), 'no-store');
  const metadata = await response.json();
  assert.equal(metadata.sha256, apkSha);
  assert.equal(metadata.size, apkAsset.size);
  assert.equal(metadata.downloadUrl, `/api/download/apk?sha256=${apkSha}`);
  const download = await handleEvidexxRequest(incoming(metadata.downloadUrl), env, getRelease);
  assert.equal(download.status, 302);
  assert.equal(download.headers.get('location'), apkUrl);
  const changed = await handleEvidexxRequest(incoming('/api/download/apk?sha256=' + '2'.repeat(64)), env, getRelease);
  assert.equal(changed.status, 409);
  assert.equal(changed.headers.get('location'), null);
});

test('Worker leaves the APK unavailable when a verified public release is missing', async () => {
  const invalidReleases = [
    () => new Response(null, { status: 404 }),
    () => Response.json({ ...apkRelease, draft: true }),
    () => Response.json({ ...apkRelease, prerelease: true }),
    () => Response.json({ ...apkRelease, assets: [] }),
    () => Response.json({ ...apkRelease, assets: [{ ...apkAsset, digest: 'unverified' }] }),
    () => Response.json({ ...apkRelease, assets: [{ ...apkAsset, browser_download_url: 'https://other.example/eviddex-android.apk' }] }),
  ];
  for (const fetchRelease of invalidReleases) {
    const response = await handleEvidexxRequest(incoming('/api/download/apk/metadata'), { ASSETS: assets }, fetchRelease);
    assert.equal(response.status, 503);
    assert.equal((await response.json()).available, false);
  }
});

test('Worker serves the two app shells and leaves missing assets and APIs as 404s', async () => {
  const headers = { accept: 'text/html' };
  for (const [url, html] of [['/', 'main app'], ['/restore/record', 'main app'], ['/offline-vault/restore', 'encrypted vault']]) {
    const response = await handleEvidexxRequest(incoming(url, { headers }), { ASSETS: assets }, unexpectedFetch);
    assert.equal(await response.text(), html);
  }
  assert.equal(await (await handleEvidexxRequest(incoming('/sw.js'), { ASSETS: assets }, unexpectedFetch)).text(), 'service worker');
  for (const url of ['/missing.js', '/offline-vault/assets/missing.js', '/api/missing', '/api']) {
    const response = await handleEvidexxRequest(incoming(url, { headers }), { ASSETS: assets }, unexpectedFetch);
    assert.equal(response.status, 404);
  }
});

test('evidence reads require a credential, an allowed object path, and GET', async () => {
  const cases = [
    [incoming(objectUrl), 401],
    [incoming(objectUrl, { headers: { authorization: 'Bearer wrong token' } }), 401],
    [incoming('/api/evidence/cloud-object?path=' + encodeURIComponent('users/fixture/evidence/../private')), 401],
    [incoming('/api/evidence/cloud-object?path=' + encodeURIComponent('users/fixture/evidence/../private'), { headers: { authorization: 'Bearer fixture' } }), 400],
    [incoming(objectUrl, { method: 'POST' }), 405],
  ];
  for (const [request, status] of cases) {
    const response = await handleEvidexxRequest(request, { ASSETS: assets }, unexpectedFetch);
    assert.equal(response.status, status);
    assert.equal(response.headers.get('cache-control'), 'no-store');
  }
});

test('evidence reads stream exact bytes and use Firebase rules and no-store', async () => {
  const bytes = new Uint8Array([12, 34, 56]);
  const request = incoming(objectUrl, { headers: { authorization: 'Bearer test.id.token', cookie: 'private=value' } });
  const checkRequest = (url, options) => {
    const upstream = new URL(url);
    assert.equal(upstream.origin, 'https://firebasestorage.googleapis.com');
    assert.equal(decodeURIComponent(upstream.pathname.split('/o/')[1]), path);
    assert.equal(upstream.search, '?alt=media');
    assert.deepEqual(options.headers, { Authorization: 'Firebase test.id.token' });
    assert.equal(options.redirect, 'manual');
    assert.equal(options.cache, 'no-store');
  };
  const response = await handleEvidexxRequest(request, { ASSETS: assets }, async (url, options) => {
    checkRequest(url, options);
    return new Response(bytes, { headers: { 'content-type': 'text/html' } });
  });
  assert.equal(response.headers.get('content-type'), 'video/mp4');
  assert.equal(response.headers.get('x-content-type-options'), 'nosniff');
  assert.equal(response.headers.get('cache-control'), 'no-store');
  assert.deepEqual(new Uint8Array(await response.arrayBuffer()), bytes);
  const denied = await handleEvidexxRequest(request, { ASSETS: assets }, async (url, options) => {
    checkRequest(url, options);
    return new Response('upstream details', { status: 403 });
  });
  assert.equal(denied.status, 403);
  assert.doesNotMatch(await denied.text(), /upstream details/);

  const redirected = await handleEvidexxRequest(request, { ASSETS: assets }, async (url, options) => {
    checkRequest(url, options);
    return Response.redirect('https://external.example/private');
  });
  assert.equal(redirected.status, 502);
  assert.equal(redirected.headers.get('location'), null);
});

test('oversize evidence is bounded with and without a declared length', async () => {
  const request = incoming(objectUrl, { headers: { authorization: 'Bearer fixture' } });
  const requestEnv = { ASSETS: assets };
  const bytesLimit = 512 * 1024 * 1024;
  const tooLarge = await handleEvidexxRequest(request, requestEnv, async () => new Response('!', { headers: { 'content-length': String(bytesLimit + 1) } }));
  assert.equal(tooLarge.status, 413);

  const chunk = new Uint8Array(8 * 1024 * 1024);
  let cancelled = false;
  const response = await handleEvidexxRequest(request, requestEnv, async () => new Response(new ReadableStream({
    pull(controller) { controller.enqueue(chunk); },
    cancel() { cancelled = true; },
  })));
  const reader = response.body.getReader();
  for (let i = 0; i < bytesLimit / chunk.length; i++) assert.equal((await reader.read()).value.byteLength, chunk.length);
  await assert.rejects(reader.read(), /exceeds supported download size/);
  assert.ok(cancelled);
});

test('the optional Node origin receives only known routes and selected headers', async () => {
  const env = { ASSETS: assets };
  const health = await handleEvidexxRequest(incoming('/api/health'), env, unexpectedFetch);
  assert.equal((await health.json()).aiEnabled, false);
  assert.equal((await handleEvidexxRequest(incoming('/api/chat', { method: 'POST' }), env, unexpectedFetch)).status, 503);
  for (const value of [host, 'http://node.example', 'https://node.example/extra', 'https://user:pass@node.example']) {
    assert.equal((await handleEvidexxRequest(incoming('/api/health'), { ...env, EVIDDEX_NODE_ORIGIN: value }, unexpectedFetch)).status, 503);
  }

  const node = { ...env, EVIDDEX_NODE_ORIGIN: 'https://node.example' };
  const result = await handleEvidexxRequest(incoming('/api/chat', {
    method: 'POST', headers: { 'content-type': 'application/json', authorization: 'Bearer private', cookie: 'session=private' }, body: '{}',
  }), node, async (url, options) => {
    assert.equal(String(url), 'https://node.example/api/chat');
    assert.equal(options.method, 'POST');
    assert.equal(await new Response(options.body).text(), '{}');
    assert.deepEqual([...options.headers], [['content-type', 'application/json']]);
    assert.equal(options.redirect, 'manual');
    return Response.json({ success: true }, { headers: { 'set-cookie': 'upstream=value' } });
  });
  assert.equal(result.status, 200);
  assert.equal(result.headers.get('set-cookie'), null);
  assert.equal(result.headers.get('cache-control'), 'no-store');
});

test('the APK route can redirect to an approved GitHub release but other redirects stop', async () => {
  const node = { ASSETS: assets, EVIDDEX_NODE_ORIGIN: 'https://node.example' };
  const request = incoming('/api/download/apk');
  const release = 'https://github.com/ecoregreso/Evidexx/releases/download/v1.1/app.apk';
  const approved = await handleEvidexxRequest(request, node, async () => Response.redirect(release));
  assert.equal(approved.status, 302);
  assert.equal(approved.headers.get('location'), release);
  const declined = await handleEvidexxRequest(request, node, async () => Response.redirect('https://external.example/app.apk'));
  assert.equal(declined.status, 502);
  assert.equal(declined.headers.get('location'), null);
});
