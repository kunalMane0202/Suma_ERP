import { useState, type FormEvent, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import { toast } from 'sonner';
import { PageHeader, EmptyState, ErrorState } from '@/components/common';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Input, NativeSelect } from '@/components/ui/input';
import { Table, TBody, TD, TH, THead, TR } from '@/components/ui/table';
import { useAuth } from '@/contexts/AuthContext';
import { useApi } from '@/hooks/useApi';
import { api, errorMessage } from '@/services/api';
import { TrustVerification } from '@/modules/auth/TrustVerification';
import type { TrustChallenge } from '@/types/api';
import type { WorkforceProject } from '@/types/workforce';

type Session = { id: string; status: string; browser?: string; device?: string; createdAt: string; lastSeenAt: string; current: boolean };
type Device = { id: string; label: string; expiresAt: string };
type Account = { authenticatorEnrolled: boolean; devices: Device[]; sessions: Session[] };
type Roster = { entryId: string; employee: string; day: string; shift: string; timezone: string; scheduledStart: string; observedLogin?: string; outcome: string; review?: string; note?: string };
type Scorecard = { userId: string; employee: string; role: string; metrics: Record<string, number>; score?: number };
type Assessment = { id: string; number: string; title: string; quality?: number; satisfaction?: number; note?: string };
type Correction = { id: string; employee: string; note: string; createdAt: string; resolution?: string };
type Event = { id: string; actor?: string; action: string; entityType: string; entityId: string; occurredAt: string };
type Alert = { id: string; category: string; subject?: string; occurredAt: string; review?: string };
type Policy = { requireMfa: boolean; requireAdminPasskey: boolean; trustDays: number; rosterGraceMinutes: number; retentionDays: number; scoreWeights: Record<string, Record<string, number>> };
const metricNames = ['quality', 'sla', 'completion', 'satisfaction', 'roster'];
const metricLabels = ['Quality', 'SLA', 'Completion', 'Customer satisfaction', 'Roster adherence'];
const defaultWeights = { quality: 25, sla: 25, completion: 20, satisfaction: 20, roster: 10 };
const label = (value: string) => value.replaceAll('_', ' ');
const dateTime = (value?: string, timeZone?: string) => value
  ? new Date(value).toLocaleString(undefined, { timeZone }) : '—';
const percent = (value?: number | null) => value == null ? '—' : `${value}%`;

function DataTable<T>({ source, headings, row }: {
  source: { data: T[] | null; error: string | null; loading: boolean };
  headings: string[];
  row: (item: T) => ReactNode;
}) {
  if (source.error) return <ErrorState message={source.error} />;
  if (source.loading) return <p role="status" className="text-sm text-muted-foreground">Loading…</p>;
  if (!source.data?.length) return <EmptyState title="No records found" />;
  return <Table scrollLabel={headings.join(', ')}>
    <THead><TR>{headings.map((heading) => <TH key={heading}>{heading}</TH>)}</TR></THead>
    <TBody>{source.data.map(row)}</TBody>
  </Table>;
}

function useAction() {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const run = async (action: () => Promise<unknown>, success?: string) => {
    setBusy(true);
    setError('');
    try {
      await action();
      if (success) toast.success(success);
    } catch (e) {
      setError(errorMessage(e));
    } finally {
      setBusy(false);
    }
  };
  return { busy, run, error };
}

function ActionError({ error }: { error: string }) {
  return error ? <p className="text-sm text-breach" role="alert">{error}</p> : null;
}

function AccountPanel() {
  const account = useApi<Account>('/trust/account');
  const { acceptToken, logout } = useAuth();
  const [password, setPassword] = useState('');
  const [challenge, setChallenge] = useState<TrustChallenge | null>(null);
  const [code, setCode] = useState('');
  const action = useAction();
  const submit = (event: FormEvent, kind: 'enroll-authenticator' | 'step-up') => {
    event.preventDefault();
    void action.run(async () => {
      const { data } = await api.post<TrustChallenge>(`/auth/${kind}`, { code: kind === 'step-up' ? code : password });
      setCode('');
      setPassword('');
      if (kind === 'enroll-authenticator') setChallenge(data);
    }, kind === 'step-up' ? 'Identity verified for 10 minutes.' : undefined);
  };
  if (challenge) return <Card><CardHeader><CardTitle>Set up your authenticator</CardTitle></CardHeader><CardContent>
    <TrustVerification initial={challenge} onComplete={(token) => { acceptToken(token); setChallenge(null); void account.reload(); }}
      onCancel={() => void logout()} />
  </CardContent></Card>;
  const enrolled = account.data?.authenticatorEnrolled;
  return <div className="space-y-4">
    <Card>
      <CardHeader><CardTitle>Authenticator</CardTitle><CardDescription>Verify your identity before making sensitive changes.</CardDescription></CardHeader>
      <CardContent className="space-y-4">
        <ActionError error={action.error || account.error || ''} />
        {enrolled && <form className="flex flex-wrap items-end gap-2" onSubmit={(event) => submit(event, 'step-up')}>
          <label className="text-sm">Authenticator or recovery code<Input className="mt-1" value={code} onChange={(e) => setCode(e.target.value)} autoComplete="one-time-code" required /></label>
          <Button loading={action.busy}>Verify identity</Button>
        </form>}
        {account.data && <form className="flex flex-wrap items-end gap-2" onSubmit={(event) => {
          if (enrolled && !window.confirm('Replace your authenticator? Existing sessions and recovery codes will be revoked.')) { event.preventDefault(); return; }
          submit(event, 'enroll-authenticator');
        }}>
          <label className="text-sm">Current password<Input className="mt-1" type="password" value={password} onChange={(e) => setPassword(e.target.value)} autoComplete="current-password" required /></label>
          <Button variant="outline" loading={action.busy}>{enrolled ? 'Replace authenticator' : 'Set up authenticator'}</Button>
        </form>}
      </CardContent>
    </Card>
    <Card><CardHeader><CardTitle>Trusted devices</CardTitle></CardHeader><CardContent>
      <DataTable source={{ ...account, data: account.data?.devices ?? null }} headings={['Browser', 'Expires', 'Action']} row={(d) => <TR key={d.id}>
        <TD>{d.label}</TD><TD>{dateTime(d.expiresAt)}</TD><TD><Button size="sm" variant="outline" disabled={action.busy}
          onClick={() => void action.run(async () => { await api.delete(`/trust/devices/${d.id}`); await account.reload(); }, 'Device revoked.')}>Revoke</Button></TD>
      </TR>} />
    </CardContent></Card>
    <Card><CardHeader><CardTitle>My sessions</CardTitle></CardHeader><CardContent>
      <DataTable source={{ ...account, data: account.data?.sessions ?? null }} headings={['Device', 'Status', 'Started', 'Last active', 'Action']} row={(s) => <TR key={s.id}>
        <TD>{[s.device, s.browser].filter(Boolean).join(' · ') || 'Browser'} {s.current && <Badge>Current</Badge>}</TD>
        <TD>{label(s.status)}</TD><TD>{dateTime(s.createdAt)}</TD><TD>{dateTime(s.lastSeenAt)}</TD>
        <TD>{s.status === 'ACTIVE' && <Button size="sm" variant="outline" disabled={action.busy} onClick={() => {
          if (s.current) void logout();
          else void action.run(async () => { await api.delete(`/auth/sessions/${s.id}`); await account.reload(); }, 'Session ended.');
        }}>{s.current ? 'Sign out' : 'End session'}</Button>}</TD>
      </TR>} />
    </CardContent></Card>
  </div>;
}

function ProjectPanel({ panel, project, from, to }: { panel: string; project: string; from: string; to: string }) {
  const root = `/trust/projects/${project}`;
  const dates = { from, to };
  const capabilities = useApi<{ review: boolean; assess: boolean }>(`${root}/capabilities`);
  const canReview = capabilities.data?.review === true;
  const canAssess = capabilities.data?.assess === true;
  const roster = useApi<Roster[]>(panel === 'roster' ? `${root}/roster` : null, dates);
  const scores = useApi<Scorecard[]>(panel === 'scorecards' ? `${root}/scorecards` : null, dates);
  const assessments = useApi<Assessment[]>(panel === 'scorecards' && canAssess ? `${root}/assessments` : null, dates);
  const corrections = useApi<Correction[]>(panel === 'corrections' ? `${root}/corrections` : null);
  const audit = useApi<Event[]>(panel === 'audit' ? `${root}/audit` : null);
  const [note, setNote] = useState('');
  const action = useAction();

  const reviewRoster = (entry: Roster) => {
    const outcome = window.prompt('Review outcome (CONFIRMED, EXCUSED or OUTAGE)', entry.review || 'CONFIRMED')?.trim().toUpperCase();
    if (!outcome) return;
    const reason = window.prompt('Reason for the roster review', entry.note || '')?.trim();
    if (!reason) return;
    void action.run(async () => { await api.put(`${root}/roster/${entry.entryId}`, { outcome, note: reason }); await roster.reload(); }, 'Roster review saved.');
  };

  const assess = (ticket: Assessment) => {
    const quality = window.prompt('Quality score (0–100, or blank if unavailable)', ticket.quality?.toString() ?? '');
    if (quality === null) return;
    const satisfaction = window.prompt('Customer satisfaction score (0–100, or blank if unavailable)', ticket.satisfaction?.toString() ?? '');
    if (satisfaction === null) return;
    const values = [quality, satisfaction].map((value) => value.trim() ? Number(value) : null);
    if (values.some((value) => value != null && (!Number.isInteger(value) || value < 0 || value > 100))) {
      toast.error('Enter whole scores from 0 to 100 or leave them blank.');
      return;
    }
    const reason = window.prompt('Assessment note and source', ticket.note ?? '')?.trim();
    if (!reason) return;
    void action.run(async () => {
      await api.put(`${root}/assessments/${ticket.id}`, {
        quality: values[0], satisfaction: values[1], note: reason,
      });
      await Promise.all([assessments.reload(), scores.reload()]);
    }, 'Ticket assessment saved.');
  };

  return <Card><CardContent className="space-y-4 pt-5">
    <ActionError error={action.error || capabilities.error || ''} />
    {panel === 'roster' && <>
      <p className="text-sm text-muted-foreground">Sign-in timing is compared with published shifts in the project time zone. Review exceptions using the employee’s context.</p>
      <DataTable source={roster} headings={['Employee', 'Shift', 'Scheduled start', 'First sign-in', 'Result', 'Review']} row={(r) => <TR key={r.entryId}>
        <TD>{r.employee}</TD><TD>{r.day} · {r.shift}</TD><TD>{dateTime(r.scheduledStart, r.timezone)} {r.timezone}</TD>
        <TD>{dateTime(r.observedLogin, r.timezone)}</TD><TD><Badge tone={r.outcome === 'ON_TIME' ? 'green' : r.outcome === 'LATE' || r.outcome === 'MISSED' ? 'amber' : 'neutral'}>{label(r.outcome)}</Badge></TD>
        <TD>{r.review && <div className="mb-1 text-xs">{label(r.review)} · {r.note}</div>}
          {canReview && <Button size="sm" variant="outline" disabled={action.busy} onClick={() => reviewRoster(r)}>Review</Button>}</TD>
      </TR>} />
      <Button variant="outline" asChild><Link to="/attendance">My attendance</Link></Button>
    </>}
    {panel === 'scorecards' && <>
      <p className="text-sm text-muted-foreground">Scores use available metrics and are for human review. Approved leave and excused roster exceptions are excluded from roster adherence.</p>
      <DataTable source={scores} headings={['Employee', 'Role', ...metricLabels, 'Score']} row={(s) => <TR key={s.userId}>
        <TD>{s.employee}</TD><TD>{label(s.role)}</TD>{metricNames.map((metric) => <TD key={metric}>{percent(s.metrics[metric])}</TD>)}<TD>{percent(s.score)}</TD>
      </TR>} />
      {canAssess && <>
        <h3 className="font-medium">Completed tickets for assessment</h3>
        <DataTable source={assessments} headings={['Ticket', 'Quality', 'Customer satisfaction', 'Action']} row={(t) => <TR key={t.id}>
          <TD>{t.number} · {t.title}</TD><TD>{percent(t.quality)}</TD><TD>{percent(t.satisfaction)}</TD>
          <TD><Button size="sm" variant="outline" disabled={action.busy} onClick={() => assess(t)}>Assess</Button></TD>
        </TR>} />
      </>}
    </>}
    {panel === 'corrections' && <>
      <form className="flex flex-wrap items-end gap-2" onSubmit={(event) => {
        event.preventDefault();
        if (!note.trim()) return;
        void action.run(async () => { await api.post(`${root}/corrections`, { note }); setNote(''); await corrections.reload(); }, 'Correction requested.');
      }}>
        <label className="flex-1 text-sm">Activity or scorecard correction<Input className="mt-1" value={note} onChange={(e) => setNote(e.target.value)} maxLength={1000} required /></label>
        <Button loading={action.busy}>Request correction</Button>
      </form>
      <DataTable source={corrections} headings={['Employee', 'Request', 'Submitted', 'Resolution']} row={(c) => <TR key={c.id}>
        <TD>{c.employee}</TD><TD>{c.note}</TD><TD>{dateTime(c.createdAt)}</TD><TD>{c.resolution ?? (canReview ?
          <Button size="sm" variant="outline" disabled={action.busy} onClick={() => {
            const resolution = window.prompt('Correction resolution')?.trim();
            if (resolution) void action.run(async () => { await api.put(`${root}/corrections/${c.id}`, { note: resolution }); await corrections.reload(); }, 'Resolution saved.');
          }}>Resolve</Button> : 'Pending review')}</TD>
      </TR>} />
    </>}
    {panel === 'audit' && <DataTable source={audit} headings={['When', 'Actor', 'Action', 'Record']} row={(event) => <TR key={event.id}>
      <TD>{dateTime(event.occurredAt)}</TD><TD>{event.actor || 'System'}</TD><TD>{label(event.action)}</TD><TD>{event.entityType} · {event.entityId}</TD>
    </TR>} />}
  </CardContent></Card>;
}

function AlertsPanel({ admin }: { admin: boolean }) {
  const alerts = useApi<Alert[]>('/trust/alerts');
  const action = useAction();
  return <Card><CardHeader><CardTitle>Security alerts</CardTitle></CardHeader><CardContent className="space-y-3">
    <ActionError error={action.error} />
    <DataTable source={alerts} headings={['When', 'Category', 'Account or record', 'Review']} row={(alert) => <TR key={alert.id}>
      <TD>{dateTime(alert.occurredAt)}</TD><TD>{label(alert.category)}</TD><TD>{alert.subject || '—'}</TD>
      <TD>{alert.review ?? (admin ? <Button size="sm" variant="outline" disabled={action.busy} onClick={() => {
        const note = window.prompt('Security review note')?.trim();
        if (note) void action.run(async () => { await api.put(`/trust/alerts/${alert.id}`, { note }); await alerts.reload(); }, 'Alert reviewed.');
      }}>Review</Button> : 'Pending review')}</TD>
    </TR>} />
    <Button variant="outline" asChild><Link to="/security">Login security</Link></Button>
  </CardContent></Card>;
}

function PolicyForm({ initial, saved }: { initial: Policy; saved: (policy: Policy) => void }) {
  const [policy, setPolicy] = useState(initial);
  const [role, setRole] = useState('DEFAULT');
  const action = useAction();
  const weights = policy.scoreWeights[role] ?? policy.scoreWeights.DEFAULT ?? defaultWeights;
  return <form className="space-y-4" onSubmit={(event) => {
    event.preventDefault();
    if ((!initial.requireMfa && policy.requireMfa) || (!initial.requireAdminPasskey && policy.requireAdminPasskey)) {
      if (!window.confirm('Apply mandatory authentication? Affected users will be signed out and must verify again.')) return;
    }
    void action.run(async () => { const { data } = await api.put<Policy>('/trust/policy', policy); setPolicy(data); saved(data); }, 'Security policy saved.');
  }}>
    <ActionError error={action.error} />
    <label className="flex items-center gap-2 text-sm"><input type="checkbox" checked={policy.requireMfa} disabled={initial.requireMfa} onChange={(e) => setPolicy({ ...policy, requireMfa: e.target.checked })} />Require an authenticator for all accounts</label>
    <label className="flex items-center gap-2 text-sm"><input type="checkbox" checked={policy.requireAdminPasskey} disabled={initial.requireAdminPasskey} onChange={(e) => setPolicy({ ...policy, requireAdminPasskey: e.target.checked })} />Require passkeys for Super Admins</label>
    <div className="grid gap-3 sm:grid-cols-3">
      {([['trustDays', 'Trusted device lifetime (days)', 1, 30], ['rosterGraceMinutes', 'Roster grace (minutes)', 0, 120], ['retentionDays', 'Review retention (days)', 30, 730]] as const)
        .map(([key, field, min, max]) => <label key={key} className="text-sm">{field}<Input className="mt-1" type="number" min={min} max={max} value={policy[key]} onChange={(e) => setPolicy({ ...policy, [key]: Number(e.target.value) })} required /></label>)}
    </div>
    <label className="block max-w-56 text-sm">Scorecard role<NativeSelect className="mt-1" value={role} onChange={(e) => setRole(e.target.value)}>
      {['DEFAULT', 'ADMIN', 'MANAGER', 'TEAM_LEADER', 'L1', 'L2', 'L3'].map((value) => <option key={value}>{value}</option>)}
    </NativeSelect></label>
    <div className="grid gap-3 sm:grid-cols-5">
      {metricNames.map((metric, index) => <label className="text-sm" key={metric}>{metricLabels[index]}<Input className="mt-1" type="number" min={0} max={100} value={weights[metric]} onChange={(e) =>
        setPolicy({ ...policy, scoreWeights: { ...policy.scoreWeights, [role]: { ...weights, [metric]: Number(e.target.value) } } })} required /></label>)}
    </div>
    <Button loading={action.busy}>Save security policy</Button>
  </form>;
}

export default function TrustCenterPage() {
  const { user, can, logout } = useAuth();
  const admin = user?.role === 'ADMIN' && can('SETTINGS_MANAGE');
  const [panel, setPanel] = useState('account');
  const [project, setProject] = useState('');
  const today = new Date().toISOString().slice(0, 10);
  const [from, setFrom] = useState(`${today.slice(0, 7)}-01`);
  const [to, setTo] = useState(today);
  const projects = useApi<WorkforceProject[]>(can('PROJECT_READ') ? '/workforce/projects' : null);
  const policy = useApi<Policy>(panel === 'policy' && admin ? '/trust/policy' : null);
  const projectPanel = ['roster', 'scorecards', 'corrections', 'audit'].includes(panel);
  const tabs = [
    ['account', 'My account', true], ['roster', 'Roster checks', can('PROJECT_READ')],
    ['scorecards', 'Scorecards', can('PROJECT_READ')], ['corrections', 'Corrections', can('PROJECT_READ')],
    ['audit', 'Project audit', can('PROJECT_READ') && can('AUDIT_VIEW')],
    ['alerts', 'Security alerts', can('SECURITY_VIEW')], ['policy', 'Security policy', admin],
  ] as const;

  return <div className="space-y-4">
    <PageHeader title="Enterprise Trust & Accountability Center" description="Manage your account security, review roster activity, and view project accountability records." />
    <div className="flex flex-wrap gap-2" role="group" aria-label="Trust Center sections">
      {tabs.filter(([, , visible]) => visible).map(([key, name]) => <Button key={key} size="sm" variant={key === panel ? 'secondary' : 'outline'}
        aria-pressed={key === panel} onClick={() => setPanel(key)}>{name}</Button>)}
    </div>
    {panel === 'account' && <AccountPanel />}
    {projectPanel && <>
      <div className="flex flex-wrap items-end gap-3">
        <label className="min-w-56 text-sm">Project<NativeSelect className="mt-1" value={project} onChange={(e) => setProject(e.target.value)}>
          <option value="">Choose a project</option>{projects.data?.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}
        </NativeSelect></label>
        {['roster', 'scorecards'].includes(panel) && <>
          <label className="text-sm">From<Input className="mt-1" type="date" value={from} onChange={(e) => setFrom(e.target.value)} /></label>
          <label className="text-sm">To<Input className="mt-1" type="date" min={from} value={to} onChange={(e) => setTo(e.target.value)} /></label>
        </>}
      </div>
      <ActionError error={projects.error || ''} />
      {project && from && to ? <ProjectPanel key={`${panel}/${project}/${from}/${to}`} panel={panel} project={project} from={from} to={to} />
        : <EmptyState title="Select a project and date range" />}
    </>}
    {panel === 'alerts' && <AlertsPanel admin={admin} />}
    {panel === 'policy' && admin && <Card>
      <CardHeader><CardTitle>Super Admin security policy</CardTitle><CardDescription>Verify your identity under My account before saving. Each role’s weights must add up to 100.</CardDescription></CardHeader>
      <CardContent><ActionError error={policy.error || ''} />{policy.data && <PolicyForm initial={policy.data} saved={(next) => {
        const previous = policy.data;
        policy.setData(next);
        if (previous && ((!previous.requireMfa && next.requireMfa) || (!previous.requireAdminPasskey && next.requireAdminPasskey))) void logout();
      }} />}</CardContent>
    </Card>}
  </div>;
}
