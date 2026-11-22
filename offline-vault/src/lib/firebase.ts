import { initializeApp, getApps, getApp } from 'firebase/app';
import { getAuth, GoogleAuthProvider } from 'firebase/auth';
import { getFirestore } from 'firebase/firestore';
import { getStorage } from 'firebase/storage';

export const firebaseConfig = {
  projectId: "gen-lang-client-0288644335",
  appId: "1:923314686011:web:8ddc2696c12147247eb41e",
  apiKey: "AIzaSyBJZmyayAOMEzmj3V1Vyb5_a9R2NUOKVok",
  authDomain: "gen-lang-client-0288644335.firebaseapp.com",
  firestoreDatabaseId: "ai-studio-eviddexandroidap-6490a194-ed2a-4e2d-bfdf-ce369c30f48d",
  storageBucket: "gen-lang-client-0288644335.firebasestorage.app",
  messagingSenderId: "923314686011"
};

export const app = getApps().length > 0 ? getApp() : initializeApp(firebaseConfig);
export const auth = getAuth(app);
export const db = getFirestore(app, firebaseConfig.firestoreDatabaseId);
export const storage = getStorage(app);
export const googleProvider = new GoogleAuthProvider();
