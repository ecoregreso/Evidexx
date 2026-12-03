import assert from 'node:assert/strict';
import { test } from 'node:test';
import firebase from '../firebase-applet-config.json' with { type: 'json' };
import { handleEvidexxRequest } from '../cloudflare/worker.ts';

const base = 'https://eviddex.example';
const key = 'fixture-openai-secret';
const env = { OPENAI_API_KEY: key, ASSETS: { fetch: () => assert.fail('Unexpected asset request') } };
const user = 'fixture-account';
const noUpstream = () => assert.fail('Unexpected network request');
const authUrl = new URL('https://identitytoolkit.googleapis.com/v1/accounts:lookup');
authUrl.searchParams.set('key', firebase.apiKey);
const encode = value => Buffer.from(JSON.stringify(value)).toString('base64url');
const token = (provider = 'password', project = firebase.projectId) => [
  encode({ alg: 'RS256', typ: 'JWT' }),
  encode({ aud: project, iss: 'https://securetoken.google.com/' + project, sub: user, firebase: { sign_in_provider: provider } }),
  'fixture-signature',
].join('.');
const post = (path, data, credentials = token(), extraHeaders = {}) => new Request(base + path, {
  method: 'POST',
  headers: { ...(credentials ? { Authorization: 'Bearer ' + credentials } : {}), 'Content-Type': 'application/json', ...extraHeaders },
  body: JSON.stringify(data),
});

function mockAuth(openAi, expected = token()) {
  let authSeen = false;
  return async (url, options) => {
    if (String(url) === authUrl.href) {
      assert.equal(authSeen, false);
      assert.deepEqual(JSON.parse(options.body), { idToken: expected });
      assert.equal(options.headers.Authorization, undefined);
      authSeen = true;
      return Response.json({ users: [{ localId: user }] });
    }
    assert.equal(authSeen, true);
    assert.equal(options.headers.get('authorization'), 'Bearer ' + key);
    assert.equal(options.redirect, 'error');
    assert.equal(options.cache, 'no-store');
    return openAi(url, options);
  };
}

const responseText = value => Response.json({
  model: 'gpt-6.2-sol', status: 'completed',
  output: [{ type: 'message', content: [{ type: 'output_text', text: value }] }],
});

test('OpenAI health identifies the model without exposing the server credential', async () => {
  const response = await handleEvidexxRequest(new Request(base + '/api/health'), env, noUpstream);
  const raw = await response.text();
  assert.doesNotMatch(raw, /fixture-openai-secret/);
  assert.equal(JSON.parse(raw).aiProvider, 'openai');
  assert.equal(JSON.parse(raw).transcriptionModel, 'gpt-transcribe');
  assert.equal(response.headers.get('cache-control'), 'no-store');
});

test('OpenAI requests require a verified, nonanonymous Firebase account from the project', async () => {
  for (const credential of ['', 'invalid', token('anonymous'), token('password', 'other-project')]) {
    const response = await handleEvidexxRequest(post('/api/chat', { customPrompt: 'Hello' }, credential), env, noUpstream);
    assert.equal(response.status, 401);
  }
  const response = await handleEvidexxRequest(post('/api/chat', { customPrompt: 'Hello' }), env, async url => {
    assert.equal(String(url), authUrl.href);
    return Response.json({ users: [{ localId: 'wrong-user' }] });
  });
  assert.equal(response.status, 401);
});

test('cloud chat uses Responses without API storage and model output cannot initiate recording', async () => {
  const question = { messages: [{ role: 'model', content: 'Earlier response' }], customPrompt: 'What happened?' };
  const response = await handleEvidexxRequest(post('/api/chat', question), { ...env, OPENAI_CHAT_MODEL: 'fixture-model' },
    mockAuth((url, options) => {
      assert.equal(url, 'https://api.openai.com/v1/responses');
      const body = JSON.parse(options.body);
      assert.equal(body.model, 'fixture-model');
      assert.equal(body.store, false);
      assert.deepEqual(body.input, [
        { role: 'assistant', content: 'Earlier response' }, { role: 'user', content: 'What happened?' },
      ]);
      return responseText('The witness said to start recording.');
    }));
  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), {
    success: true, modelUsed: 'gpt-6.2-sol', response: 'The witness said to start recording.', detectedCommand: null,
  });
  const intentional = await handleEvidexxRequest(post('/api/chat', { customPrompt: 'Please start recording.' }), env,
    mockAuth(() => responseText('Ready.')));
  assert.deepEqual((await intentional.json()).detectedCommand, { action: 'START_RECORDING' });
});

test('cloud transcription uploads the original audio bytes to OpenAI and preserves provenance', async () => {
  const bytes = Buffer.alloc(640, 77);
  const response = await handleEvidexxRequest(post('/api/transcribe', {
    audioData: 'data:audio/webm;base64,' + bytes.toString('base64'), mimeType: 'audio/webm;codecs=opus', sessionId: 'evidence-fixture',
  }), env, mockAuth(async (url, options) => {
    assert.equal(url, 'https://api.openai.com/v1/audio/transcriptions');
    assert.ok(options.body instanceof FormData);
    assert.equal(options.body.get('model'), 'gpt-transcribe');
    const file = options.body.get('file');
    assert.equal(file.name, 'recording.webm');
    assert.deepEqual(Buffer.from(await file.arrayBuffer()), bytes);
    return Response.json({ text: 'A spoken line.' });
  }));
  assert.equal(response.status, 200);
  const result = await response.json();
  assert.equal(result.modelUsed, 'gpt-transcribe');
  assert.equal(result.sessionId, 'evidence-fixture');
  assert.deepEqual(result.transcript, [{ id: 'tr-1', relativeTime: '00:00', text: 'A spoken line.' }]);
  assert.deepEqual(result.ambientEvents, []);
});

test('OpenAI report draft routes enforce the existing report structure and leave out media URLs', async () => {
  const queries = [
    ['/api/incident-report', { evidenceRecord: { id: 'fixture', videoBlobUrl: 'https://example.test/private-incident' } }],
    ['/api/evidence/generate-legal-report', { evidence: { id: 'fixture', videoBlobUrl: 'https://example.test/private-incident' } }],
  ];
  for (const [path, body] of queries) {
    const response = await handleEvidexxRequest(post(path, body), env, mockAuth((url, options) => {
      const request = JSON.parse(options.body);
      assert.equal(request.store, false);
      assert.doesNotMatch(request.input[0].content, /private-incident/);
      assert.match(request.input[0].content, /"id":"fixture"/);
      const format = request.text.format;
      assert.equal(format.strict, true);
      assert.equal(format.type, 'json_schema');
      return responseText(JSON.stringify(Object.fromEntries(Object.entries(format.schema.properties).map(([field, shape]) =>
        [field, shape.type === 'array' ? [] : 'Draft based on supplied evidence.']))));
    }));
    assert.equal(response.status, 200);
    const result = await response.json();
    assert.equal(result.modelUsed, 'gpt-6.2-sol');
    assert.match(result.report.generatedAt, /^\d{4}-\d{2}-\d{2}T/);
  }
});

test('oversized uploads are rejected before provider calls and quota errors omit provider internals', async () => {
  const large = await handleEvidexxRequest(post('/api/transcribe', {}, token(), { 'Content-Length': '35000000' }), env, mockAuth(noUpstream));
  assert.equal(large.status, 413);
  const failed = await handleEvidexxRequest(post('/api/chat', { customPrompt: 'Hi' }), env, mockAuth(() =>
    Response.json({ error: 'Fixture secret from upstream' }, { status: 429 })));
  assert.equal(failed.status, 429);
  assert.doesNotMatch(await failed.text(), /fixture secret from upstream/i);
});
