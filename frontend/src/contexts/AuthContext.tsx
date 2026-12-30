import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import { api, onSessionChange, refreshSession, setAccessToken } from '@/services/api';
import type { Me, TokenResponse, TrustChallenge } from '@/types/api';

interface AuthState {
  user: Me | null;
  ready: boolean;
  login: (username: string, password: string, recoverPasskey?: boolean) => Promise<Me | TrustChallenge>;
  acceptToken: (credentials: TokenResponse) => Me;
  logout: () => Promise<void>;
  can: (permission: string) => boolean;
  canAny: (...permissions: string[]) => boolean;
  updateUser: (u: Me) => void;
}

const AuthContext = createContext<AuthState | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<Me | null>(null);
  const [ready, setReady] = useState(false);

  useEffect(() => {
    const off = onSessionChange((t: TokenResponse | null) => setUser(t ? t.user : null));
    refreshSession().finally(() => setReady(true));
    return () => {
      off();
    };
  }, []);

  const acceptToken = useCallback((credentials: TokenResponse) => {
    setAccessToken(credentials.accessToken);
    setUser(credentials.user);
    return credentials.user;
  }, []);

  const login = useCallback(async (username: string, password: string, recoverPasskey = false) => {
    const r = await api.post<TokenResponse | TrustChallenge>('/auth/login', { username, password, recoverPasskey });
    return 'accessToken' in r.data ? acceptToken(r.data) : r.data;
  }, [acceptToken]);

  const logout = useCallback(async () => {
    try {
      await api.post('/auth/logout');
    } finally {
      setAccessToken(null);
      setUser(null);
    }
  }, []);

  const value = useMemo<AuthState>(() => ({
    user,
    ready,
    login,
    acceptToken,
    logout,
    can: (p) => !!user?.permissions.includes(p),
    canAny: (...ps) => ps.some((p) => user?.permissions.includes(p)),
    updateUser: setUser,
  }), [user, ready, login, acceptToken, logout]);

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth() {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error('useAuth must be used inside AuthProvider');
  return ctx;
}
