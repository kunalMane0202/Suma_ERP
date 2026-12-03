import type { SignInDetails } from '@/types/api';

const sources: Record<string, string> = {
  VERCEL_EDGE: 'Vercel edge',
  TRUSTED_PROXY: 'Trusted proxy',
  CONNECTION_PEER: 'Connection peer (may be a proxy)',
  UNAVAILABLE: 'Unavailable',
};

export function SignInIp({ info }: { info: SignInDetails }) {
  const ip = info.loginIp && info.loginIp !== '0.0.0.0' ? info.loginIp : null;
  return (
    <div className="space-y-0.5 text-xs">
      <p className="break-all font-mono">{ip ?? 'IP unavailable'}</p>
      {ip && <p className="text-muted-foreground">{sources[info.loginIpSource ?? ''] ?? 'Source unrecorded'}</p>}
    </div>
  );
}

export function BrowserDetails({ info }: { info: SignInDetails }) {
  return (
    <div className="space-y-0.5 text-xs">
      <p>{info.device || 'Unknown device'} · {info.browser || 'Unknown browser'}</p>
      <p className="text-muted-foreground">{info.browserProfileId
        ? <>Browser profile <code className="break-all">{info.browserProfileId}</code></>
        : 'Browser profile unrecorded'}</p>
    </div>
  );
}

export function SignInDevice({ info }: { info: SignInDetails }) {
  return <div className="space-y-1"><SignInIp info={info} /><BrowserDetails info={info} /></div>;
}
