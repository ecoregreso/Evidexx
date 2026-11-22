import assert from 'node:assert/strict';
import { test } from 'node:test';

const windowEvents = new EventTarget();
globalThis.window = windowEvents;
globalThis.location = { href: 'https://appassets.androidplatform.net/', origin: 'https://appassets.androidplatform.net' };
globalThis.document = { documentElement: { dataset: {} }, addEventListener() {} };
let responder;
let foreignFetches = 0;
window.fetch = async () => { foreignFetches++; return new Response('foreign'); };
window.EVIDDEXNative = { postMessage(message) {
  const request = JSON.parse(message);
  responder?.(request);
} };
const { initializeAndroid, androidCall } = await import('../src/services/android.ts');
initializeAndroid();
function reply(request, result, error) {
  window.dispatchEvent(new CustomEvent('eviddex-native-response', { detail: { id: request.id, result, error } }));
}

test('native bridge resolves correlated replies and rejects explicit failures', async () => {
  responder = request => reply(request, { saved: true });
  assert.deepEqual(await androidCall('configGet'), { saved: true });
  responder = request => reply(request, undefined, 'Permission denied');
  await assert.rejects(androidCall('recordingStart'), /Permission denied/);
});
test('missing native responses time out', async () => {
  responder = () => {};
  await assert.rejects(androidCall('configGet', {}, 5), /timed out/);
});
test('same-origin APIs preserve request method and body and response errors', async () => {
  responder = request => {
    assert.equal(request.method, 'api');
    assert.equal(request.params.path, '/api/chat');
    assert.equal(request.params.method, 'POST');
    assert.equal(request.params.body, '{"message":"hello"}');
    reply(request, { status: 503, body: '{"error":"AI unavailable"}', contentType: 'application/json' });
  };
  const result = await window.fetch('/api/chat', { method: 'POST', body: '{"message":"hello"}' });
  assert.equal(result.status, 503);
  assert.equal(result.ok, false);
  assert.deepEqual(await result.json(), { error: 'AI unavailable' });
});
test('foreign API URLs are never forwarded through the native backend bridge', async () => {
  responder = () => assert.fail('Foreign URL reached native bridge');
  assert.equal(await (await window.fetch('https://example.com/api/chat')).text(), 'foreign');
  assert.equal(foreignFetches, 1);
});
test('already-aborted API requests never reach the backend', async () => {
  responder = () => assert.fail('Aborted request reached native bridge');
  const controller = new AbortController();
  controller.abort();
  await assert.rejects(window.fetch('/api/chat', { signal: controller.signal }), { name: 'AbortError' });
});
