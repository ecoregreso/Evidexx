import { auth } from '../lib/firebase';

type CloudAiPath = '/api/chat' | '/api/transcribe' | '/api/incident-report' | '/api/evidence/generate-legal-report';

export async function postCloudAi(path: CloudAiPath, body: unknown, signal?: AbortSignal) {
  const headers = new Headers({ 'Content-Type': 'application/json' });
  const user = auth.currentUser;
  if (user && !user.isAnonymous) {
    const token = await user.getIdToken();
    if (auth.currentUser?.uid !== user.uid) throw new Error('Your Eviddex account changed. Please try again.');
    headers.set('Authorization', 'Bearer ' + token);
  }
  return fetch(path, { method: 'POST', headers, body: JSON.stringify(body), signal, redirect: 'error' });
}
