import test from 'node:test';
import assert from 'node:assert/strict';
import { indexedDB } from 'fake-indexeddb';
import { emergencyMessage, emergencyPhraseMatches, tapGesture } from '../src/services/emergencyCapture.ts';

test('the selected tap gesture fires within one gesture window', () => {
  const tap = tapGesture(3);
  assert.deepEqual([0, 250, 800, 950, 1100, 1180].map(tap), [false, false, false, false, true, false]);
  const double = tapGesture(2);
  assert.equal(double(300), false);
  assert.equal(double(900), true);
});

test('a spoken trigger matches complete words and requires a configured phrase', () => {
  assert.equal(emergencyPhraseMatches('The violet lantern!', 'Violet lantern'), true);
  assert.equal(emergencyPhraseMatches('The violent lantern', 'violet lantern'), false);
  assert.equal(emergencyPhraseMatches('Lanternfish', 'lantern'), false);
  assert.equal(emergencyPhraseMatches('Emergency', ''), false);
});

test('the dispatch text identifies current location as an estimate and drops stale fixes', () => {
  const position = { latitude: 34.1, longitude: -118.3, accuracy: 11.6, timestamp: 100_000 };
  assert.match(emergencyMessage('Javier Ramos', position, 105_000), /Javier Ramos.*34\.100000.*-118\.300000.*12 meters/);
  assert.match(emergencyMessage('', position, 132_000), /current location is unavailable/);
  assert.match(emergencyMessage('', { ...position, accuracy: 0 }, 105_000), /current location is unavailable/);
});

test('editable dispatcher wording fills placeholders and includes omitted caller details', () => {
  const position = { latitude: 34.1, longitude: -118.3, accuracy: 11.6, timestamp: 100_000 };
  assert.equal(emergencyMessage('Javier Ramos', position, 105_000, 'I’m {name}.\nPlease send police to {location}.'),
    'I’m Javier Ramos.\nPlease send police to latitude 34.100000, longitude -118.300000, within 12 meters.');
  assert.equal(emergencyMessage('Javier Ramos', position, 132_000, 'Please send officers.'),
    'My name is Javier Ramos. Please send officers. My current location is unavailable.');
  assert.match(emergencyMessage('', null, 105_000, '   '), /I need police\./);
});

test('an interrupted browser capture retains committed bytes and full captions in separate draft storage', async () => {
  globalThis.indexedDB = indexedDB;
  const legacy = await new Promise(resolve => {
    const request = indexedDB.open('VeriVaultDB', 2);
    request.onupgradeneeded = () => request.result.createObjectStore('settings', { keyPath: 'key' })
      .put({ key: 'app_config', value: { autoLockMinutes: 10 } });
    request.onsuccess = () => resolve(request.result);
  });
  legacy.close();
  const { dbService } = await import('../src/services/db.ts');
  assert.equal((await dbService.getSettings()).autoLockMinutes, 10);
  const id = 'EVD-emergency-test';
  const transcript = [{ id: 'caption', timestamp: 1, relativeTime: '00:00', text: 'A full saved line of captured speech.' }];
  await dbService.saveEmergencyDraft({ id, startedAt: 1, mimeType: 'video/mp4', transcript });
  await dbService.saveLiveChunk(id, 1, new Blob(['segment'], { type: 'video/mp4' }), 2);
  assert.deepEqual((await dbService.getEmergencyDrafts())[0].transcript, transcript);
  assert.equal(await (await dbService.getLiveChunks(id))[0].blob.text(), 'segment');
  await dbService.removeEmergencyDraft(id);
  assert.deepEqual(await dbService.getEmergencyDrafts(), []);
  assert.equal((await dbService.getLiveChunks(id)).length, 1);
});
