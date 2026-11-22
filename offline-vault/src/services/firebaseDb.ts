import { doc, setDoc } from 'firebase/firestore';
import { ref, uploadBytes, getDownloadURL } from 'firebase/storage';
import { db, storage, auth } from '../lib/firebase';
import { EvidenceRecord } from '../types/evidence';

export class FirebaseDbService {
  async syncEvidenceToCloud(record: EvidenceRecord): Promise<string | null> {
    const user = auth.currentUser;
    if (!user) return null;

    try {
      const recordDocRef = doc(db, 'users', user.uid, 'evidence', record.id);
      const { audioBlobUrl, ...cleanRecord } = record;
      await setDoc(recordDocRef, {
        ...cleanRecord,
        syncedAt: Date.now(),
        userId: user.uid
      }, { merge: true });

      return record.id;
    } catch (err) {
      console.error('Error syncing evidence to Firestore:', err);
      return null;
    }
  }

  async uploadMediaBlob(incidentId: string, blob: Blob, filename: string): Promise<string | null> {
    const user = auth.currentUser;
    if (!user) return null;

    try {
      const fileRef = ref(storage, `users/${user.uid}/evidence/${incidentId}/${filename}`);
      const uploadResult = await uploadBytes(fileRef, blob);
      const downloadUrl = await getDownloadURL(uploadResult.ref);
      return downloadUrl;
    } catch (err) {
      console.error('Error uploading media blob to storage:', err);
      return null;
    }
  }
}

export const firebaseDb = new FirebaseDbService();
