import { useState, type FormEvent } from 'react';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { api, errorMessage } from '@/services/api';
import type { TokenResponse, TrustChallenge } from '@/types/api';

type PasskeyParser = typeof PublicKeyCredential & {
  parseCreationOptionsFromJSON?: (options: unknown) => PublicKeyCredentialCreationOptions;
  parseRequestOptionsFromJSON?: (options: unknown) => PublicKeyCredentialRequestOptions;
};

async function getPasskey(challenge: TrustChallenge) {
  const parser = globalThis.PublicKeyCredential as PasskeyParser | undefined;
  if (!challenge.options || !parser?.parseCreationOptionsFromJSON || !parser.parseRequestOptionsFromJSON) {
    throw new Error('Use a browser that supports passkeys and open the configured secure SUMA address.');
  }
  const data = JSON.parse(challenge.options);
  const result = challenge.method === 'PASSKEY_CREATE'
    ? await navigator.credentials.create({ publicKey: parser.parseCreationOptionsFromJSON(data.publicKey) })
    : await navigator.credentials.get({ publicKey: parser.parseRequestOptionsFromJSON(data.publicKey) });
  const credential = result as (PublicKeyCredential & { toJSON?: () => unknown }) | null;
  if (!credential?.toJSON) throw new Error('The browser did not return a passkey response.');
  return JSON.stringify(credential.toJSON());
}

export function TrustVerification({ initial, onComplete, onCancel }: {
  initial: TrustChallenge;
  onComplete: (credentials: TokenResponse) => void;
  onCancel: () => void;
}) {
  const [challenge, setChallenge] = useState(initial);
  const [code, setCode] = useState('');
  const [remember, setRemember] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [pending, setPending] = useState<TokenResponse | null>(null);
  const passkey = challenge.method.startsWith('PASSKEY_') && challenge.method !== 'PASSKEY_RECOVERY';

  async function verify(event: FormEvent) {
    event.preventDefault();
    setBusy(true);
    setError('');
    try {
      const credential = passkey ? await getPasskey(challenge) : undefined;
      const { data } = await api.post<TokenResponse | TrustChallenge>('/auth/verify', { id: challenge.id, code, remember, credential });
      setCode('');
      if ('accessToken' in data) {
        if (data.recoveryCodes?.length) setPending(data);
        else onComplete(data);
      } else {
        setChallenge(data);
      }
    } catch (e) {
      setError(errorMessage(e, 'Verification failed.'));
    } finally {
      setBusy(false);
    }
  }

  const recoveryCodes = pending?.recoveryCodes ?? challenge.recoveryCodes;
  return <form onSubmit={verify} className="mt-5 space-y-4">
    {recoveryCodes?.length ? <div className="rounded-lg border p-3 text-sm">
      <p className="font-medium">Save your one-time recovery codes somewhere private.</p>
      <ul className="mt-2 grid grid-cols-1 gap-1 font-mono sm:grid-cols-2">{recoveryCodes.map((value) => <li key={value}>{value}</li>)}</ul>
    </div> : null}
    {pending ? <Button type="button" onClick={() => onComplete(pending)}>I saved my codes</Button> : <>
      {challenge.method === 'ENROLL' && <div className="rounded-lg border p-3 text-sm">
        {challenge.enrollmentQr && <>
          <p>In your authenticator app, add an account and scan this QR code.</p>
          <img className="mx-auto my-3 h-auto max-w-full rounded bg-white" src={challenge.enrollmentQr}
            width={240} height={240} alt="QR code for SUMA authenticator enrollment" />
        </>}
        <details open={!challenge.enrollmentQr}>
          <summary className="cursor-pointer">Enter a setup key manually</summary>
          <p className="mt-2 break-all font-mono font-semibold">{challenge.secret}</p>
        </details>
      </div>}
      {passkey ? <p className="text-sm">{challenge.method === 'PASSKEY_CREATE' ? 'Register a passkey to finish securing this account.' : 'Use your registered passkey to continue.'}</p> : <>
        <label className="block space-y-1 text-sm">Authenticator or recovery code
          <Input value={code} onChange={(event) => setCode(event.target.value)} autoComplete="one-time-code" maxLength={100} required />
        </label>
        <label className="flex items-center gap-2 text-sm">
          <input type="checkbox" checked={remember} onChange={(event) => setRemember(event.target.checked)} />
          Trust this browser after verification
        </label>
      </>}
      {error && <p role="alert" className="text-sm text-breach">{error}</p>}
      <div className="flex flex-wrap gap-2">
        <Button type="submit" loading={busy}>{passkey ? 'Continue with passkey' : 'Verify'}</Button>
        <Button type="button" variant="outline" disabled={busy} onClick={onCancel}>Cancel</Button>
      </div>
    </>}
  </form>;
}
