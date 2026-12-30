import { useEffect, useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { Activity, Ban, CheckCircle2, Download, Laptop, Settings2, ShieldAlert, UserRoundX } from 'lucide-react';
import { toast } from 'sonner';
import { EmptyState, ErrorState, Pagination, Stat } from '@/components/common';
import { Badge, type BadgeTone } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Card, CardContent } from '@/components/ui/card';
import { Dialog } from '@/components/ui/dialog';
import { Input, NativeSelect } from '@/components/ui/input';
import { Table, TBody, TD, TH, THead, TR } from '@/components/ui/table';
import { TableSkeleton } from '@/components/ui/skeleton';
import { useAuth } from '@/contexts/AuthContext';
import { useApi } from '@/hooks/useApi';
import { api, download, errorMessage } from '@/services/api';
import { titleCase } from '@/utils/format';
import type { Page } from '@/types/api';

interface SignIn {
  id: string; userId?: string; employee?: string; employeeCode?: string; email?: string; attemptedUsername?: string;
  at: string; endedAt?: string; sessionStatus?: string; sessionId?: string; sessionSeconds?: number; ip: string;
  location?: string; deviceId?: string; deviceName?: string; hostname?: string; hostnameSource?: string; deviceStatus?: string;
  deviceType: string; os: string; browser?: string; browserVersion?: string; method: string; outcome: string; reason?: string;
  recognized?: boolean; trusted: boolean; risk: string; indicators?: string; projects?: string;
}
type Totals = Record<'attempts' | 'successful' | 'failed' | 'blocked' | 'activeSessions' | 'unrecognizedDevices', number>;
interface Policy {
  failedLoginThreshold: number; lockMinutes: number; retentionDays: number;
  newDeviceMfa: boolean; approvalRequired: boolean; notifications: boolean;
}
interface Location { network: string; location: string }

const statuses: Record<string, [string, BadgeTone]> = {
  SUCCESS: ['Successful', 'green'], FAILED: ['Failed', 'red'], BLOCKED: ['Blocked', 'red'],
  PENDING_OTP: ['Pending OTP', 'amber'], PENDING_MFA: ['Pending MFA', 'amber'],
  FAILED_MFA: ['Failed MFA', 'red'], FAILED_OTP: ['Failed OTP', 'red'], VERIFIED: ['Verification complete', 'neutral'],
};
const ist = new Intl.DateTimeFormat('en-IN', { dateStyle: 'medium', timeStyle: 'medium', timeZone: 'Asia/Kolkata' });
const time = (value?: string) => value ? ist.format(new Date(value)) : '—';
const duration = (seconds?: number) => seconds == null ? '—' : `${Math.floor(seconds / 3600)}h ${Math.floor(seconds % 3600 / 60)}m ${seconds % 60}s`;
const display = (value?: string) => value || '—';

export function SignInsPanel() {
  const { user, can } = useAuth();
  const admin = user?.role === 'ADMIN' && can('SECURITY_MANAGE');
  const canExport = !can('SECURITY_VIEW') || can('REPORT_EXPORT');
  const [filters, setFilters] = useState<Record<string, string>>({ sort: 'newest' });
  const [search, setSearch] = useState('');
  const [page, setPage] = useState(0);
  const [selected, setSelected] = useState<SignIn | null>(null);
  const [policy, setPolicy] = useState(false);
  const [exporting, setExporting] = useState(false);
  useEffect(() => {
    const id = window.setTimeout(() => { setFilters(f => ({ ...f, search })); setPage(0); }, 300);
    return () => window.clearTimeout(id);
  }, [search]);
  const params = Object.fromEntries(Object.entries(filters).filter(([, value]) => value !== ''));
  const events = useApi<Page<SignIn>>('/security/sign-ins', { ...params, page, size: 50 });
  const totals = useApi<Totals>('/security/sign-ins/summary', params);
  const projects = useApi<{ id: string; name: string }[]>('/security/sign-ins/projects');
  const set = (key: string, value: string) => { setFilters(f => ({ ...f, [key]: value })); setPage(0); };
  const stats = totals.data;
  const selectedRecord = events.data?.content.find(e => e.id === selected?.id) ?? selected;
  const exportHistory = async (format: 'csv' | 'xlsx') => {
    setExporting(true);
    try { await download('/security/sign-ins/export', { ...params, format }); }
    catch (e) { toast.error(errorMessage(e, 'The export could not be created.')); }
    finally { setExporting(false); }
  };

  return <section aria-label="Sign-in monitoring" className="space-y-4">
    {totals.error && <ErrorState message={totals.error} onRetry={totals.reload} />}
    {stats && <div className="grid grid-cols-2 gap-3 md:grid-cols-3 xl:grid-cols-6">
      <Stat label="Total attempts" value={stats.attempts} icon={<Activity />} />
      <Stat label="Successful" value={stats.successful} icon={<CheckCircle2 />} />
      <Stat label="Failed" value={stats.failed} icon={<UserRoundX />} />
      <Stat label="Blocked" value={stats.blocked} icon={<Ban />} />
      <Stat label="Active sessions" value={stats.activeSessions} icon={<Laptop />} />
      <Stat label="Unrecognized devices" value={stats.unrecognizedDevices} icon={<ShieldAlert />} />
    </div>}
    <Card>
      <CardContent className="space-y-3 pt-5">
        <div className="flex flex-wrap items-center gap-2">
          <Input className="min-w-52 flex-1" aria-label="Search sign-ins" placeholder="Search employee, device, or IP" value={search} onChange={e => setSearch(e.target.value)} />
          {canExport && <>
            <Button size="sm" variant="outline" disabled={exporting} onClick={() => void exportHistory('csv')}><Download /> CSV</Button>
            <Button size="sm" variant="outline" disabled={exporting} onClick={() => void exportHistory('xlsx')}><Download /> Excel</Button>
          </>}
          {admin && <Button size="sm" variant="outline" onClick={() => setPolicy(true)}><Settings2 /> Sign-in policy</Button>}
        </div>
        <div className="grid gap-2 sm:grid-cols-2 lg:grid-cols-4 xl:grid-cols-5">
          {[['employee','Employee'],['device','Device'],['ip','IP address']].map(([key, name]) => <label className="text-xs text-muted-foreground" key={key}>
            {name}<Input className="mt-1" value={filters[key] ?? ''} onChange={e => set(key, e.target.value)} />
          </label>)}
          <label className="text-xs text-muted-foreground">Project<NativeSelect className="mt-1" value={filters.project ?? ''} onChange={e => set('project', e.target.value)}>
            <option value="">All projects</option>{projects.data?.map(p => <option value={p.id} key={p.id}>{p.name}</option>)}
          </NativeSelect></label>
          <label className="text-xs text-muted-foreground">Sign-in status<NativeSelect className="mt-1" value={filters.status ?? ''} onChange={e => set('status', e.target.value)}>
            <option value="">All statuses</option>{Object.entries(statuses).map(([key, [name]]) => <option value={key} key={key}>{name}</option>)}
          </NativeSelect></label>
          {([['from', 'From (IST)'], ['to', 'To (IST)']] as const).map(([key, name]) => <label className="text-xs text-muted-foreground" key={key}>
            {name}<Input type="date" className="mt-1" value={filters[key] ?? ''} onChange={e => set(key,e.target.value)} />
          </label>)}
          <label className="text-xs text-muted-foreground">Sort by<NativeSelect className="mt-1" value={filters.sort} onChange={e => set('sort',e.target.value)}>
            <option value="newest">Newest first</option><option value="oldest">Oldest first</option>
            <option value="employee">Employee</option><option value="risk">Risk</option><option value="ip">IP address</option><option value="outcome">Outcome</option>
          </NativeSelect></label>
          <label className="flex items-center gap-2 self-end py-2 text-sm"><input type="checkbox" checked={filters.suspicious === 'true'} onChange={e => set('suspicious',e.target.checked ? 'true' : '')} /> Suspicious only</label>
        </div>
      </CardContent>
      {events.error ? <div className="p-4"><ErrorState message={events.error} onRetry={events.reload} /></div> :
        events.loading && !events.data ? <TableSkeleton /> : events.data && (events.data.content.length === 0 ?
          <EmptyState title="No sign-in attempts match" /> : <>
            <Table scrollLabel="Sign-in history">
              <THead><TR><TH>Sign-in (IST)</TH><TH>Employee</TH><TH>Status</TH><TH>Device</TH><TH>IP and location</TH><TH>Risk</TH><TH>Details</TH></TR></THead>
              <TBody>{events.data.content.map(row => {
                const [status, tone] = statuses[row.outcome] ?? [titleCase(row.outcome), 'neutral'];
                return <TR key={row.id}>
                  <TD className="whitespace-nowrap text-xs">{time(row.at)}</TD>
                  <TD><span className="font-medium">{row.employee || row.attemptedUsername || 'Unknown'}</span>
                    {row.employeeCode && <div className="text-xs text-muted-foreground">{row.employeeCode}</div>}</TD>
                  <TD><Badge tone={tone}>{status}</Badge><p className="text-xs text-muted-foreground">{titleCase(row.reason ?? row.method)}</p></TD>
                  <TD><span>{row.deviceName || [row.os, row.deviceType].filter(Boolean).join(' · ')}</span>
                    <p className="text-xs text-muted-foreground">{row.trusted ? 'Trusted' : row.recognized ? 'Recognized' : 'Unrecognized'}</p></TD>
                  <TD><span className="font-mono text-xs">{row.ip}</span><p className="text-xs text-muted-foreground">{row.location || 'Location unavailable'}</p></TD>
                  <TD><Badge tone={row.risk === 'HIGH' ? 'red' : row.risk === 'MEDIUM' ? 'amber' : 'neutral'}>{titleCase(row.risk)}</Badge></TD>
                  <TD><Button size="sm" variant="outline" onClick={() => setSelected(row)}>View</Button></TD>
                </TR>;
              })}</TBody>
            </Table>
            <Pagination page={events.data.page} totalPages={events.data.totalPages} total={events.data.totalElements} onPage={setPage} />
          </>)}
    </Card>
    {selectedRecord && <SignInDetails key={selectedRecord.id} row={selectedRecord} admin={admin}
      own={selectedRecord.userId === user?.id} currentSession={user?.sessionId} close={() => setSelected(null)}
      reload={async () => { await Promise.all([events.reload(),totals.reload()]); }} />}
    {policy && <SignInPolicy close={() => setPolicy(false)} />}
  </section>;
}

function SignInDetails({ row, admin, own, currentSession, close, reload }: {
  row: SignIn; admin: boolean; own: boolean; currentSession?: string; close: () => void; reload: () => Promise<void>;
}) {
  const route = `/security/sign-in-devices/${row.userId}/${row.deviceId}`;
  const hasDevice = Boolean(row.userId && row.deviceId && row.deviceStatus);
  const [name, setName] = useState(row.deviceName ?? '');
  const [hostname, setHostname] = useState(row.hostname ?? '');
  const [credential, setCredential] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const run = async (fn: () => Promise<unknown>, notice: string) => {
    setBusy(true); setError('');
    try { await fn(); await reload(); toast.success(notice); }
    catch (e) { setError(errorMessage(e)); }
    finally { setBusy(false); }
  };
  const decide = (status: string) => {
    if (status === 'BLOCKED' && !window.confirm('Block this browser and terminate its active sessions?')) return;
    void run(() => api.put(`${route}/status`, { status }), 'Device status updated.');
  };
  const details = [
    ['Employee', row.employee], ['Employee ID',row.employeeCode], ['Email',row.email], ['Attempted username',row.attemptedUsername],
    ['Authentication',titleCase(row.method)], ['Status',statuses[row.outcome]?.[0]], ['Failure reason',titleCase(row.reason)],
    ['IP address',row.ip], ['Approximate location',row.location], ['Sign-in (IST)',time(row.at)], ['Session ended (IST)',time(row.endedAt)],
    ['Session duration',duration(row.sessionSeconds)], ['Public device ID',row.deviceId], ['Device name',row.deviceName],
    ['Registered hostname',row.hostname], ['Hostname source',row.hostnameSource === 'AGENT' ? 'Enrolled desktop agent' : titleCase(row.hostnameSource)],
    ['Device type',row.deviceType], ['Operating system',row.os], ['Browser',row.browser], ['Browser version',row.browserVersion],
    ['Device approval',titleCase(row.deviceStatus)], ['Trust at sign-in',row.trusted ? 'Trusted' : 'Untrusted'],
    ['Risk',titleCase(row.risk)], ['Risk indicators',row.indicators?.split(',').map(titleCase).join(', ')], ['Project and roster validation',row.projects],
  ];
  return <Dialog open onOpenChange={open => !open && close()} title="Sign-in details" className="max-w-2xl" dismissible={!busy}>
    <div className="space-y-4">
      {error && <p role="alert" className="text-sm text-breach">{error}</p>}
      <dl className="grid gap-3 text-sm sm:grid-cols-2">
        {details.map(([label,value]) => <div key={label} className="min-w-0"><dt className="text-xs text-muted-foreground">{label}</dt><dd className="break-words">{display(value)}</dd></div>)}
      </dl>
      {hasDevice && (own || admin) && <form className="grid items-end gap-2 border-t pt-3 sm:grid-cols-[1fr_1fr_auto]" onSubmit={event => {
        event.preventDefault();
        void run(() => api.put(`${route}/registration`, { name, hostname }), 'Device registration saved.');
      }}>
        <label className="text-xs">Device name<Input className="mt-1" value={name} maxLength={120} required onChange={e => setName(e.target.value)} /></label>
        <label className="text-xs">Manual hostname<Input className="mt-1" value={hostname} maxLength={253} disabled={row.hostnameSource === 'AGENT'} onChange={e => setHostname(e.target.value)} /></label>
        <Button size="sm" type="submit" disabled={busy || row.deviceStatus === 'BLOCKED'}>Save device</Button>
      </form>}
      {hasDevice && (own || admin) && <Button size="sm" variant="outline" disabled={busy}
        onClick={() => void run(() => api.delete(`${route}/trust`), 'Trust revoked for this browser.')}>Revoke browser trust</Button>}
      {admin && <div className="flex flex-wrap gap-2 border-t pt-3">
        {hasDevice && row.deviceStatus !== 'APPROVED' && <Button size="sm" variant="outline" disabled={busy} onClick={() => decide('APPROVED')}>Approve device</Button>}
        {hasDevice && row.deviceStatus !== 'BLOCKED' && <Button size="sm" variant="destructive" disabled={busy} onClick={() => decide('BLOCKED')}>Block device</Button>}
        {hasDevice && row.deviceStatus === 'APPROVED' && <Button size="sm" variant="outline" disabled={busy} onClick={() => {
          void run(async () => { const response = await api.post<{ credential: string }>(`${route}/agent`); setCredential(response.data.credential); }, 'Enrollment credential issued.');
        }}>Enroll desktop agent</Button>}
        {row.sessionId && row.sessionId !== currentSession && row.sessionStatus === 'ACTIVE' && <Button size="sm" variant="outline" disabled={busy} onClick={() => {
          if (window.confirm('Terminate this active session?')) void run(() => api.post(`/security/sessions/${row.sessionId}/terminate`), 'Session terminated.');
        }}>Terminate session</Button>}
      </div>}
      {credential && <div className="rounded-lg border p-3 text-sm"><p>One-time desktop agent credential. Expires in 10 minutes.</p><code className="break-all">{credential}</code></div>}
      {(own || admin) && <Link to="/trust" className="text-sm font-medium text-primary">Verify identity or manage trusted browsers</Link>}
    </div>
  </Dialog>;
}

function SignInPolicy({ close }: { close: () => void }) {
  const policy = useApi<Policy>('/security/sign-ins/policy');
  const locations = useApi<Location[]>('/security/sign-ins/locations');
  const [editing, setEditing] = useState<Policy | null>(null);
  const [network, setNetwork] = useState('');
  const [location, setLocation] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const values = editing ?? policy.data;
  const run = async (fn: () => Promise<unknown>) => {
    setBusy(true); setError('');
    try { await fn(); }
    catch (e) { setError(errorMessage(e)); }
    finally { setBusy(false); }
  };
  const save = (event: FormEvent) => {
    event.preventDefault();
    if (values) void run(async () => { const result = await api.put<Policy>('/security/sign-ins/policy', values); policy.setData(result.data); setEditing(null); toast.success('Sign-in policy saved.'); });
  };
  return <Dialog open onOpenChange={open => !open && close()} title="Sign-in security policy" className="max-w-xl" dismissible={!busy}>
    <div className="space-y-4">
      {(error || policy.error || locations.error) && <p role="alert" className="text-sm text-breach">{error || policy.error || locations.error}</p>}
      {values && <form className="space-y-3" onSubmit={save}>
        <div className="grid gap-2 sm:grid-cols-3">
          {([['failedLoginThreshold','Failed attempts',1,20],['lockMinutes','Lock duration (minutes)',1,1440],['retentionDays','Log retention (days)',1,3650]] as const)
            .map(([key,label,min,max]) => <label className="text-xs" key={key}>{label}<Input type="number" min={min} max={max} className="mt-1" required value={values[key]}
              onChange={e => setEditing({ ...values, [key]: Number(e.target.value) })} /></label>)}
        </div>
        {([['newDeviceMfa','Require authenticator verification on new browsers'],['approvalRequired','Require administrator approval for browser devices'],['notifications','Notify Super Admins about new browsers and high-risk sign-ins']] as const)
          .map(([key,label]) => <label className="flex gap-2 text-sm" key={key}><input type="checkbox" checked={values[key]} onChange={e => setEditing({ ...values,[key]:e.target.checked })} />{label}</label>)}
        <Button disabled={busy}>Save policy</Button>
      </form>}
      <div className="space-y-2 border-t pt-3">
        <h3 className="font-medium">Approximate IP locations</h3>
        <form className="grid items-end gap-2 sm:grid-cols-[1fr_1fr_auto]" onSubmit={event => {
          event.preventDefault(); void run(async () => { await api.put('/security/sign-ins/locations',{ network, location }); setNetwork(''); setLocation(''); await locations.reload(); });
        }}>
          <label className="text-xs">CIDR network<Input className="mt-1" value={network} onChange={e => setNetwork(e.target.value)} maxLength={64} required /></label>
          <label className="text-xs">Approximate location<Input className="mt-1" value={location} onChange={e => setLocation(e.target.value)} maxLength={120} required /></label>
          <Button size="sm" variant="outline" disabled={busy}>Save mapping</Button>
        </form>
        {locations.data?.map(x => <div className="flex items-center justify-between gap-2 text-sm" key={x.network}>
          <span>{x.network} · {x.location}</span><Button size="sm" variant="ghost" disabled={busy} onClick={() => {
            if (window.confirm(`Remove the location mapping for ${x.network}?`)) void run(async () => { await api.delete('/security/sign-ins/locations',{params:{network:x.network}}); await locations.reload(); });
          }}>Remove</Button>
        </div>)}
      </div>
    </div>
  </Dialog>;
}
