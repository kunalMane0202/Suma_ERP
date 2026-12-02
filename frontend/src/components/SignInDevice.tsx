export interface SignInDeviceInfo {
  loginIp?: string | null;
  loginIpSource?: string | null;
  device?: string | null;
  browser?: string | null;
}

const sources: Record<string, string> = {
  VERCEL_EDGE: 'Vercel edge',
  TRUSTED_PROXY: 'Trusted proxy',
  CONNECTION_PEER: 'Connection peer (may be a proxy)',
  UNAVAILABLE: 'Unavailable',
};

export function SignInDevice({ info }: { info: SignInDeviceInfo }) {
  const ip = info.loginIp && info.loginIp !== '0.0.0.0' ? info.loginIp : null;
  return (
    <div className="space-y-0.5 text-xs">
      <p className="break-all font-mono">{ip ?? 'IP unavailable'}</p>
      {ip && <p className="text-muted-foreground">{sources[info.loginIpSource ?? ''] ?? 'Source unrecorded'}</p>}
      <p>{info.device || 'Unknown device'} · {info.browser || 'Unknown browser'}</p>
    </div>
  );
}
