import React, { useState } from 'react';
import {
  Shield,
  LogOut,
  CheckCircle2,
  X
} from 'lucide-react';
import { signInWithGoogle, logOut, signInWithEmail, signUpWithEmail, resetPassword } from '../lib/firebase';
import { User as FirebaseUser } from 'firebase/auth';

interface AuthModalProps {
  user: FirebaseUser | null;
  isOpen: boolean;
  onClose: () => void;
}

function mapFirebaseAuthError(err: any, action: 'signin' | 'signup' | 'reset' | 'google'): string {
  const code = err?.code || '';
  if (code === 'auth/invalid-credential' || code === 'auth/wrong-password' || code === 'auth/user-not-found') {
    return 'Invalid email or password. Double-check your credentials or register a new account.';
  }
  if (code === 'auth/invalid-email') {
    return 'Please enter a valid email address.';
  }
  if (code === 'auth/email-already-in-use') {
    return 'An account with this email already exists. Please sign in instead.';
  }
  if (code === 'auth/weak-password') {
    return 'Password must be at least 6 characters.';
  }
  if (code === 'auth/too-many-requests') {
    return 'Too many attempts. Wait a moment or reset your password.';
  }
  if (code === 'auth/operation-not-allowed') {
    return action === 'google'
      ? 'Google Sign-In is not enabled for this project.'
      : 'Email/Password authentication is not enabled in the Firebase Console. Please enable it or use Google Sign-In.';
  }
  if (code === 'auth/popup-closed-by-user') {
    return 'Google Sign-In popup was closed before completing authentication.';
  }
  if (code === 'auth/unauthorized-domain') {
    return 'This domain is not authorized in Firebase Authentication settings.';
  }
  return err?.message || 'Authentication failed. Please try again.';
}

export const AuthModal: React.FC<AuthModalProps> = ({ user, isOpen, onClose }) => {
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');

  if (!isOpen) return null;

  const handleGoogleSignIn = async () => {
    setLoading(true);
    setError(null);
    setNotice(null);
    try {
      await signInWithGoogle();
      onClose();
    } catch (err: any) {
      setError(mapFirebaseAuthError(err, 'google'));
    } finally {
      setLoading(false);
    }
  };

  const handleEmailSignIn = async () => {
    if (!email.trim() || !password) {
      setError('Please enter both email and password.');
      return;
    }
    setLoading(true);
    setError(null);
    setNotice(null);
    try {
      await signInWithEmail(email, password);
      onClose();
    } catch (err: any) {
      setError(mapFirebaseAuthError(err, 'signin'));
    } finally {
      setLoading(false);
    }
  };

  const handleEmailSignUp = async () => {
    if (!email.trim() || !password) {
      setError('Please enter both email and password.');
      return;
    }
    if (password.length < 6) {
      setError('Password must be at least 6 characters.');
      return;
    }
    setLoading(true);
    setError(null);
    setNotice(null);
    try {
      await signUpWithEmail(email, password);
      onClose();
    } catch (err: any) {
      setError(mapFirebaseAuthError(err, 'signup'));
    } finally {
      setLoading(false);
    }
  };

  const handlePasswordReset = async () => {
    if (!email.trim()) {
      setError('Enter your account email above to receive a password reset link.');
      return;
    }
    setLoading(true);
    setError(null);
    setNotice(null);
    try {
      await resetPassword(email);
      setNotice(`Password reset link sent to ${email.trim().toLowerCase()}. Check your inbox.`);
    } catch (err: any) {
      setError(mapFirebaseAuthError(err, 'reset'));
    } finally {
      setLoading(false);
    }
  };

  const handleSignOut = async () => {
    await logOut();
    onClose();
  };

  return (
    <div className="fixed inset-0 z-50 bg-slate-950/80 backdrop-blur-md flex items-center justify-center p-4">
      <div className="w-full max-w-md bg-slate-900 border border-slate-800 rounded-2xl p-6 shadow-2xl space-y-5">
        <div className="flex items-center justify-between border-b border-slate-800 pb-3">
          <div className="flex items-center space-x-2 text-slate-100 font-bold text-base">
            <Shield className="w-5 h-5 text-emerald-400" />
            <span>Account & Cloud Sync</span>
          </div>
          <button onClick={onClose} className="text-slate-400 hover:text-slate-200" aria-label="Close">
            <X className="w-5 h-5" />
          </button>
        </div>

        {user ? (
          <div className="space-y-4">
            <div className="flex items-center space-x-3 bg-slate-950 p-3.5 rounded-xl border border-slate-800">
              {user.photoURL ? (
                <img src={user.photoURL} alt="User" className="w-10 h-10 rounded-full border border-slate-700" />
              ) : (
                <div className="w-10 h-10 rounded-full bg-emerald-500/20 text-emerald-400 flex items-center justify-center font-bold">
                  {user.email ? user.email[0].toUpperCase() : 'U'}
                </div>
              )}
              <div className="flex-1 min-w-0">
                <p className="font-semibold text-slate-200 text-sm truncate">
                  {user.displayName || 'Authorized Evidence Custodian'}
                </p>
                <p className="text-xs text-slate-400 truncate">
                  {user.email || user.uid}
                </p>
                <div className="mt-1 flex items-center space-x-1 text-[11px] text-emerald-400">
                  <CheckCircle2 className="w-3 h-3" />
                  <span>Cloud Firestore Sync Active</span>
                </div>
              </div>
            </div>

            <button
              onClick={handleSignOut}
              className="w-full py-2.5 px-4 bg-red-600/20 hover:bg-red-600/30 text-red-300 border border-red-500/30 rounded-xl text-sm font-medium transition flex items-center justify-center space-x-2"
            >
              <LogOut className="w-4 h-4" />
              <span>Sign Out</span>
            </button>
          </div>
        ) : (
          <div className="space-y-4">
            <p className="text-xs text-slate-400 leading-relaxed">
              Sign in with Google or your Email and Password to synchronize encrypted evidence backups and ledger proofs across devices.
            </p>

            {error && (
              <div role="alert" className="p-3 bg-red-950/40 border border-red-800/60 rounded-xl text-xs text-red-300">
                {error}
              </div>
            )}

            {notice && (
              <div role="status" className="p-3 bg-emerald-950/40 border border-emerald-800/60 rounded-xl text-xs text-emerald-300">
                {notice}
              </div>
            )}

            <button
              onClick={handleGoogleSignIn}
              disabled={loading}
              className="w-full py-3 px-4 bg-white hover:bg-slate-100 text-slate-900 rounded-xl text-sm font-semibold transition flex items-center justify-center space-x-3 shadow-lg disabled:opacity-50"
            >
              <svg className="w-5 h-5" viewBox="0 0 24 24">
                <path
                  fill="#4285F4"
                  d="M22.56 12.25c0-.78-.07-1.53-.2-2.25H12v4.26h5.92c-.26 1.37-1.04 2.53-2.21 3.31v2.77h3.57c2.08-1.92 3.28-4.74 3.28-8.09z"
                />
                <path
                  fill="#34A853"
                  d="M12 23c2.97 0 5.46-.98 7.28-2.66l-3.57-2.77c-.98.66-2.23 1.06-3.71 1.06-2.86 0-5.29-1.93-6.16-4.53H2.18v2.84C3.99 20.53 7.7 23 12 23z"
                />
                <path
                  fill="#FBBC05"
                  d="M5.84 14.09c-.22-.66-.35-1.36-.35-2.09s.13-1.43.35-2.09V7.06H2.18C1.43 8.55 1 10.22 1 12s.43 3.45 1.18 4.94l2.85-2.22.81-.63z"
                />
                <path
                  fill="#EA4335"
                  d="M12 5.38c1.62 0 3.06.56 4.21 1.64l3.15-3.15C17.45 2.09 14.97 1 12 1 7.7 1 3.99 3.47 2.18 7.06l3.66 2.84c.87-2.6 3.3-4.52 6.16-4.52z"
                />
              </svg>
              <span>Continue with Google</span>
            </button>

            <div className="flex items-center my-2 text-slate-500 font-mono text-[9px] uppercase tracking-wider justify-center">
              <div className="h-[1px] bg-slate-800 flex-1 mr-2" />
              <span>Or Email & Password</span>
              <div className="h-[1px] bg-slate-800 flex-1 ml-2" />
            </div>

            <form
              onSubmit={(e) => {
                e.preventDefault();
                void handleEmailSignIn();
              }}
              className="p-4 rounded-xl bg-slate-950 border border-slate-800/80 space-y-3.5"
            >
              <div className="space-y-3">
                <div className="space-y-1">
                  <label htmlFor="auth-email" className="text-[11px] font-bold text-slate-300">Email Address</label>
                  <input
                    id="auth-email"
                    type="email"
                    value={email}
                    onChange={(e) => {
                      setEmail(e.target.value);
                      setError(null);
                    }}
                    placeholder="you@example.com"
                    autoComplete="email"
                    className="w-full bg-slate-900 border border-slate-700 px-3 py-2 text-xs rounded-lg text-white focus:outline-none focus:border-emerald-500"
                  />
                </div>

                <div className="space-y-1">
                  <div className="flex items-center justify-between">
                    <label htmlFor="auth-password" className="text-[11px] font-bold text-slate-300">Password</label>
                    <button
                      type="button"
                      onClick={() => void handlePasswordReset()}
                      disabled={loading}
                      className="text-[11px] text-emerald-400 hover:underline disabled:opacity-50"
                    >
                      Forgot password?
                    </button>
                  </div>
                  <input
                    id="auth-password"
                    type="password"
                    value={password}
                    onChange={(e) => {
                      setPassword(e.target.value);
                      setError(null);
                    }}
                    placeholder="••••••••••••"
                    autoComplete="current-password"
                    className="w-full bg-slate-900 border border-slate-700 px-3 py-2 text-xs rounded-lg text-white focus:outline-none focus:border-emerald-500"
                  />
                </div>
              </div>

              <div className="flex gap-2 pt-1">
                <button
                  type="submit"
                  disabled={loading}
                  className="flex-1 py-2 px-3 bg-emerald-600 hover:bg-emerald-500 disabled:opacity-50 text-white text-xs font-bold rounded-lg transition"
                >
                  {loading ? 'Working...' : 'Sign In'}
                </button>
                <button
                  type="button"
                  onClick={() => void handleEmailSignUp()}
                  disabled={loading}
                  className="flex-1 py-2 px-3 bg-slate-800 hover:bg-slate-700 disabled:opacity-50 text-slate-200 border border-slate-700 text-xs font-semibold rounded-lg transition"
                >
                  Register Account
                </button>
              </div>
            </form>
          </div>
        )}
      </div>
    </div>
  );
};
