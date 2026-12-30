import { zodResolver } from '@hookform/resolvers/zod';
import { Bell, Check, CheckCircle2, LayoutGrid, ListPlus, Clock, Coffee, FileText, Loader, Mail as MailIcon, MailCheck, MailX, Moon, Paperclip, Plus, RotateCw, SlidersHorizontal, Trash2, XCircle } from 'lucide-react';
import { FeedItem, IconTile } from '@/components/layout';
import { Fragment, useEffect, useState } from 'react';
import { useForm } from 'react-hook-form';
import { Link } from 'react-router-dom';
import { toast } from 'sonner';
import { z } from 'zod';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { TabsContent, TabsList, TabsTrigger, UrlTabs } from '@/components/ui/tabs';
import { Button } from '@/components/ui/button';
import { Input, NativeSelect, Textarea } from '@/components/ui/input';
import { Field } from '@/components/ui/label';
import { Switch } from '@/components/ui/switch';
import { Dialog } from '@/components/ui/dialog';
import { Badge } from '@/components/ui/badge';
import { TableSkeleton } from '@/components/ui/skeleton';
import { EmptyState, PageHeader, Pagination } from '@/components/common';
import { useApi } from '@/hooks/useApi';
import { useLookups } from '@/hooks/useLookups';
import { useAuth } from '@/contexts/AuthContext';
import { api, errorMessage } from '@/services/api';
import { dateTime, titleCase } from '@/utils/format';
import type { AttendanceSettings } from '@/types/attendance';
import type { Page } from '@/types/api';
import type { WorkforceConfiguration } from '@/types/workforce';

export default function SettingsPage() {
  const { can } = useAuth();
  const first = can('ATTENDANCE_MANAGE') ? 'attendance' : can('SETTINGS_MANAGE') ? 'system' : 'roles';
  return (
    <>
      <PageHeader title="Configuration" description="Attendance policies, platform settings, roles and permissions. Every change is recorded in the audit trail." />
      <UrlTabs fallback={first}>
        <TabsList>
          {can('ATTENDANCE_MANAGE') && <TabsTrigger value="attendance">Attendance</TabsTrigger>}
          {can('ATTENDANCE_MANAGE') && <TabsTrigger value="breaks">Break policies</TabsTrigger>}
          {can('SETTINGS_MANAGE') && <TabsTrigger value="workforce">Roster Builder</TabsTrigger>}
          {can('SETTINGS_MANAGE') && <TabsTrigger value="system">System</TabsTrigger>}
          {can('SETTINGS_MANAGE') && <TabsTrigger value="templates">Email templates</TabsTrigger>}
          {can('ROLE_MANAGE') && <TabsTrigger value="roles">Roles & permissions</TabsTrigger>}
          {can('SETTINGS_MANAGE') && <TabsTrigger value="jobs">Scheduled jobs</TabsTrigger>}
          {can('SETTINGS_MANAGE') && <TabsTrigger value="fields">Custom fields</TabsTrigger>}
          {can('NOTIFICATION_MANAGE') && <TabsTrigger value="rules">Notification rules</TabsTrigger>}
          {can('NOTIFICATION_MANAGE') && <TabsTrigger value="email">Email delivery</TabsTrigger>}
        </TabsList>
        <TabsContent value="attendance"><AttendanceSettingsTab /></TabsContent>
        <TabsContent value="breaks"><BreakPolicies /></TabsContent>
        <TabsContent value="workforce"><RosterBuilderSettings /></TabsContent>
        <TabsContent value="system"><SystemSettings /></TabsContent>
        <TabsContent value="templates"><Templates /></TabsContent>
        <TabsContent value="roles"><Roles /></TabsContent>
        <TabsContent value="jobs"><Jobs /></TabsContent>
        <TabsContent value="fields"><CustomFields /></TabsContent>
        <TabsContent value="rules"><NotificationRules /></TabsContent>
        <TabsContent value="email"><EmailLog /></TabsContent>
      </UrlTabs>
    </>
  );
}

function RosterBuilderSettings() {
  const { can } = useAuth();
  const [settings, setSettings] = useState<WorkforceConfiguration | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  useEffect(() => {
    api.get<WorkforceConfiguration>('/workforce/configuration')
      .then((response) => setSettings(response.data))
      .catch((e: unknown) => setError(errorMessage(e)));
  }, []);

  const save = async () => {
    if (!settings) return;
    setBusy(true);
    setError('');
    try {
      const { data } = await api.put<WorkforceConfiguration>('/workforce/configuration', settings);
      setSettings(data);
      toast.success('Roster Builder configuration saved.');
    } catch (e) {
      setError(errorMessage(e, 'Roster configuration could not be saved.'));
    } finally {
      setBusy(false);
    }
  };
  const update = <K extends keyof WorkforceConfiguration>(key: K, value: WorkforceConfiguration[K]) => {
    setSettings((current) => current ? { ...current, [key]: value } : current);
  };

  return <Card>
    <CardHeader><CardTitle>Roster Builder configuration</CardTitle>
      <CardDescription>Server-enforced planner limits, approval rules, autosave timing and reporting timezone.</CardDescription></CardHeader>
    <CardContent className="space-y-4">
      {error && <p role="alert" className="text-sm text-destructive">{error}</p>}
      {!settings ? <TableSkeleton rows={3} /> : <>
        <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
          <Field label="Default reporting timezone" htmlFor="roster-timezone">
            <Input id="roster-timezone" value={settings.defaultTimezone} onChange={(e) => update('defaultTimezone', e.target.value)} />
          </Field>
          <Field label="Maximum consecutive working days" htmlFor="roster-consecutive">
            <Input id="roster-consecutive" type="number" min={1} max={31} value={settings.maxConsecutiveDays}
              onChange={(e) => update('maxConsecutiveDays', Number(e.target.value))} />
          </Field>
          <Field label="Maximum weekly hours" htmlFor="roster-weekly-hours">
            <Input id="roster-weekly-hours" type="number" min={1} max={168} step={0.5} value={settings.maxWeeklyHours}
              onChange={(e) => update('maxWeeklyHours', Number(e.target.value))} />
          </Field>
          <Field label="Minimum rest between shifts (hours)" htmlFor="roster-rest">
            <Input id="roster-rest" type="number" min={0} max={48} step={0.5} value={settings.minRestHours}
              onChange={(e) => update('minRestHours', Number(e.target.value))} />
          </Field>
          <Field label="Autosave interval (seconds)" htmlFor="roster-autosave">
            <Input id="roster-autosave" type="number" min={1} max={120} value={settings.autosaveSeconds}
              onChange={(e) => update('autosaveSeconds', Number(e.target.value))} />
          </Field>
        </div>
        <div className="grid gap-3 sm:grid-cols-2">
          <label className="flex items-center gap-2 text-sm"><Switch checked={settings.approvalRequired}
            onCheckedChange={(value) => update('approvalRequired', value)} /> Require approval before publication</label>
          <label className="flex items-center gap-2 text-sm"><Switch checked={settings.notificationsEnabled}
            onCheckedChange={(value) => update('notificationsEnabled', value)} /> Notify affected employees</label>
          <label className="flex items-center gap-2 text-sm"><Switch checked={settings.nightRotationEnabled}
            onCheckedChange={(value) => update('nightRotationEnabled', value)} /> Enable night rotation rules</label>
        </div>
        {!can('SETTINGS_MANAGE') && <p className="text-sm text-muted-foreground">Settings are read-only for your account.</p>}
        <Button disabled={!can('SETTINGS_MANAGE') || busy} loading={busy} onClick={save}>Save roster settings</Button>
      </>}
    </CardContent>
  </Card>;
}

const opt = z.preprocess((v) => (v === '' || v == null || Number.isNaN(v) ? undefined : Number(v)), z.number().int().positive().optional());
const req = (min: number, max: number) => z.coerce.number().int().min(min).max(max);
const settingsSchema = z.object({
  defaultWorkHours: z.preprocess((v) => (v === '' || v == null ? undefined : Number(v)), z.number().min(0.5).max(24).optional()),
  idleThresholdMinutes: req(1, 480), heartbeatTimeoutMinutes: req(2, 1440), missingLogoutAfterHours: req(1, 72),
  maxBreakMinutes: opt, maxDailyBreakMinutes: opt, maxBreaksPerDay: opt, breakReminderIntervalMinutes: opt,
  reportingTimezone: z.string().min(1), notifyTeamLeaderOnIdle: z.boolean(), monthlyReportEnabled: z.boolean(),
  monthlyReportHour: req(0, 23), emailMaxAttempts: req(1, 20), emailRetryBackoffMinutes: req(1, 1440), retentionDays: req(30, 3650),
});
type SettingsFormInput = z.input<typeof settingsSchema>;
type SettingsForm = z.output<typeof settingsSchema>;

function AttendanceSettingsTab() {
  const lk = useLookups();
  const [scope, setScope] = useState('');
  const all = useApi<AttendanceSettings[]>('/attendance/settings');
  const current = all.data?.find((s) => (scope ? s.projectId === scope : !s.projectId)) ?? all.data?.find((s) => !s.projectId);
  const isOverride = !!scope && !!all.data?.find((s) => s.projectId === scope);
  const { register, handleSubmit, reset, watch, setValue, formState: { errors, isSubmitting } } = useForm<SettingsFormInput, undefined, SettingsForm>({ resolver: zodResolver(settingsSchema) });
  useEffect(() => { if (current) reset({ ...current, defaultWorkHours: current.defaultWorkHours ?? undefined }); }, [current, reset]);
  const submit = async (v: SettingsForm) => {
    try {
      await api.put(scope ? `/attendance/settings/projects/${scope}` : '/attendance/settings', v);
      toast.success(scope ? 'Project override saved' : 'Organisation attendance settings saved');
      all.reload();
    } catch (e) { toast.error(errorMessage(e)); }
  };
  if (!all.data) return <TableSkeleton />;
  const num = (name: keyof SettingsFormInput, label: string, hint?: string, placeholder?: string) => (
    <Field label={label} htmlFor={`as-${name}`} error={errors[name]?.message as string | undefined} hint={hint}>
      <Input id={`as-${name}`} type="number" placeholder={placeholder} {...register(name)} />
    </Field>
  );
  return (
    <Card>
      <CardHeader className="flex-wrap">
        <div><CardTitle>Attendance & monitoring policy</CardTitle><CardDescription>Break limits are not preset: leave them empty if your company has no limit. A project override replaces the organisation default for that project.</CardDescription></div>
        <div className="flex items-center gap-2">
          <NativeSelect aria-label="Scope" className="w-56 rounded-full" value={scope} onChange={(e) => setScope(e.target.value)}>
            <option value="">Organisation default</option>{lk.projects.map((p) => <option key={p.id} value={p.id}>{p.name}{all.data?.some((s) => s.projectId === p.id) ? ' (override)' : ''}</option>)}
          </NativeSelect>
          {isOverride && <Button variant="outline" size="sm" onClick={async () => { await api.delete(`/attendance/settings/projects/${scope}`); toast.success('Override removed'); all.reload(); }}>Remove override</Button>}
        </div>
      </CardHeader>
      <CardContent>
        {scope && !isOverride && <p className="mb-4 rounded-xl bg-primary/10 px-3 py-2 text-sm text-muted-foreground">This project uses the organisation default. Saving creates a project-specific override.</p>}
        <form onSubmit={handleSubmit(submit)} noValidate className="space-y-4">
          <section className="rounded-2xl bg-muted/40 p-4"><h3 className="mb-3 flex items-center gap-2.5 text-sm font-semibold"><IconTile icon={Clock} tone="sky" className="h-8 w-8 rounded-lg" />Working time</h3>
            <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
              {num('defaultWorkHours', 'Default work hours per day', 'Days below this are flagged as short', 'Not set')}
              <Field label="Reporting timezone" htmlFor="as-tz" hint="Day boundaries and monthly report schedule"><Input id="as-tz" {...register('reportingTimezone')} /></Field>
              {num('missingLogoutAfterHours', 'Close sessions open longer than (hours)')}
              {num('heartbeatTimeoutMinutes', 'Disconnect after no heartbeat for (minutes)', 'Used to detect closed browsers')}
            </div></section>
          <section className="rounded-2xl bg-muted/40 p-4"><h3 className="mb-3 flex items-center gap-2.5 text-sm font-semibold"><IconTile icon={Coffee} tone="amber" className="h-8 w-8 rounded-lg" />Breaks</h3>
            <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
              {num('maxBreakMinutes', 'Maximum minutes per break', undefined, 'No limit')}
              {num('maxDailyBreakMinutes', 'Maximum break minutes per day', undefined, 'No limit')}
              {num('maxBreaksPerDay', 'Maximum breaks per day', undefined, 'No limit')}
              {num('breakReminderIntervalMinutes', 'Remind every (minutes) during a break', undefined, 'No reminders')}
            </div></section>
          <section className="rounded-2xl bg-muted/40 p-4"><h3 className="mb-3 flex items-center gap-2.5 text-sm font-semibold"><IconTile icon={Moon} tone="coral" className="h-8 w-8 rounded-lg" />Inactivity</h3>
            <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
              {num('idleThresholdMinutes', 'Ask for status after inactivity of (minutes)', 'Default 20. In-app activity only.')}
              <label className="flex items-center gap-2 self-end pb-2 text-sm"><Switch checked={!!watch('notifyTeamLeaderOnIdle')} onCheckedChange={(v) => setValue('notifyTeamLeaderOnIdle', v)} /> Notify team leader when someone is inactive</label>
            </div></section>
          <section className="rounded-2xl bg-muted/40 p-4"><h3 className="mb-3 flex items-center gap-2.5 text-sm font-semibold"><IconTile icon={MailIcon} tone="mint" className="h-8 w-8 rounded-lg" />Monthly Project Lead report</h3>
            <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
              <label className="flex items-center gap-2 self-end pb-2 text-sm"><Switch checked={!!watch('monthlyReportEnabled')} onCheckedChange={(v) => setValue('monthlyReportEnabled', v)} /> Send automatically on the 1st</label>
              {num('monthlyReportHour', 'Send at hour (0–23, reporting timezone)')}
              {num('emailMaxAttempts', 'Delivery attempts')}
              {num('emailRetryBackoffMinutes', 'First retry after (minutes)', 'Doubles after each failure')}
              {num('retentionDays', 'Keep attendance history for (days)')}
            </div></section>
          <div className="flex items-center justify-between border-t pt-4">
            <p className="text-xs text-muted-foreground">{current?.updatedAt ? `Last changed ${dateTime(current.updatedAt)}` : ''}</p>
            <Button type="submit" loading={isSubmitting}>Save attendance settings</Button>
          </div>
        </form>
      </CardContent>
    </Card>
  );
}

interface Policy { id: string; name: string; projectId?: string; breakCategory?: string; maxDurationMinutes?: number; maxPerDay?: number; reminderAfterMinutes?: number; active: boolean }

function BreakPolicies() {
  const lk = useLookups();
  const { data, reload } = useApi<Policy[]>('/attendance/policies');
  const cats = useApi<{ code: string; label: string }[]>('/attendance/categories');
  const [edit, setEdit] = useState<Partial<Policy> | null>(null);
  const save = async () => {
    try { if (edit?.id) await api.put(`/attendance/policies/${edit.id}`, edit); else await api.post('/attendance/policies', edit); toast.success('Break policy saved'); setEdit(null); reload(); } catch (e) { toast.error(errorMessage(e)); }
  };
  return (
    <Card>
      <CardHeader><div><CardTitle>Break policies by type</CardTitle><CardDescription>Optional limits for a break type, globally or per project. The most specific matching policy wins.</CardDescription></div>
        <Button size="sm" onClick={() => setEdit({ name: '', active: true })}><Plus /> Add policy</Button></CardHeader>
      <CardContent className="px-0">
        {(data ?? []).length === 0 ? <EmptyState title="No break policies" description="Only the general limits from attendance settings apply." /> : (
          <div className="grid gap-3 px-5 sm:grid-cols-2 xl:grid-cols-3">{data!.map((p) => (
            <div key={p.id} className={`rounded-2xl bg-muted/50 p-4 ${p.active ? '' : 'outline-dashed outline-2 -outline-offset-2 outline-muted-foreground/40 shadow-none'}`}>
              <div className="flex items-start gap-3"><IconTile icon={Coffee} tone="amber" />
                <div className="min-w-0 flex-1"><p className="font-semibold">{p.name}</p><p className="text-xs text-muted-foreground">{lk.projects.find((x) => x.id === p.projectId)?.name ?? 'All projects'} · {p.breakCategory ? titleCase(p.breakCategory) : 'Any type'}</p></div>
                <Badge tone={p.active ? 'green' : 'neutral'}>{p.active ? 'Active' : 'Off'}</Badge></div>
              <div className="mt-3 grid grid-cols-3 gap-2 text-center">
                {([['Max min', p.maxDurationMinutes], ['Per day', p.maxPerDay], ['Remind', p.reminderAfterMinutes]] as [string, number | undefined][]).map(([k, v]) => (
                  <div key={k} className="rounded-xl bg-card py-2"><p className="display-num text-lg">{v ?? '—'}</p><p className="text-[11px] text-muted-foreground">{k}</p></div>))}
              </div>
              <div className="mt-2 flex justify-end"><Button variant="ghost" size="sm" onClick={() => setEdit(p)}>Edit</Button><Button variant="ghost" size="icon" aria-label="Delete policy" onClick={async () => { if (!window.confirm(`Delete the break policy ${p.name}?`)) return; await api.delete(`/attendance/policies/${p.id}`); reload(); }}><Trash2 /></Button></div>
            </div>
          ))}</div>
        )}
      </CardContent>
      <Dialog open={!!edit} onOpenChange={(o) => !o && setEdit(null)} title={edit?.id ? 'Edit break policy' : 'Add break policy'}
        footer={<><Button variant="outline" onClick={() => setEdit(null)}>Cancel</Button><Button disabled={!edit?.name} onClick={save}>Save</Button></>}>
        {edit && <div className="grid gap-3 sm:grid-cols-2">
          <Field label="Name" htmlFor="bp-name" className="sm:col-span-2"><Input id="bp-name" value={edit.name ?? ''} onChange={(e) => setEdit({ ...edit, name: e.target.value })} /></Field>
          <Field label="Project" htmlFor="bp-proj"><NativeSelect id="bp-proj" value={edit.projectId ?? ''} onChange={(e) => setEdit({ ...edit, projectId: e.target.value || undefined })}><option value="">All projects</option>{lk.projects.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}</NativeSelect></Field>
          <Field label="Break type" htmlFor="bp-cat"><NativeSelect id="bp-cat" value={edit.breakCategory ?? ''} onChange={(e) => setEdit({ ...edit, breakCategory: e.target.value || undefined })}><option value="">Any type</option>{(cats.data ?? []).map((c) => <option key={c.code} value={c.code}>{c.label}</option>)}</NativeSelect></Field>
          <Field label="Max minutes per break" htmlFor="bp-max"><Input id="bp-max" type="number" min={1} value={edit.maxDurationMinutes ?? ''} onChange={(e) => setEdit({ ...edit, maxDurationMinutes: e.target.value ? Number(e.target.value) : undefined })} /></Field>
          <Field label="Max per day" htmlFor="bp-day"><Input id="bp-day" type="number" min={1} value={edit.maxPerDay ?? ''} onChange={(e) => setEdit({ ...edit, maxPerDay: e.target.value ? Number(e.target.value) : undefined })} /></Field>
          <Field label="Remind after (minutes)" htmlFor="bp-rem"><Input id="bp-rem" type="number" min={1} value={edit.reminderAfterMinutes ?? ''} onChange={(e) => setEdit({ ...edit, reminderAfterMinutes: e.target.value ? Number(e.target.value) : undefined })} /></Field>
          <label className="flex items-center gap-2 self-end pb-2 text-sm"><Switch checked={!!edit.active} onCheckedChange={(v) => setEdit({ ...edit, active: v })} /> Active</label>
        </div>}
      </Dialog>
    </Card>
  );
}

interface Setting { key: string; value?: string; valueType: string; category: string; description?: string; updatedAt: string }
interface Ref { statuses: { code: string; label: string; color: string }[]; priorities: { code: string; label: string; color: string }[] }
const signInPolicyKeys = new Set(['security.max_failed_logins', 'security.lock_minutes', 'retention.security_log_days',
  'security.new_device_mfa', 'security.device_approval_required', 'security.signin_notifications']);

function SystemSettings() {
  const { data, reload } = useApi<Setting[]>('/settings');
  const ref = useApi<Ref>('/settings/reference');
  const [values, setValues] = useState<Record<string, string>>({});
  useEffect(() => { if (data) setValues(Object.fromEntries(data.map((s) => [s.key, s.value ?? '']))); }, [data]);
  const save = async (key: string) => {
    try { await api.put(`/settings/${key}`, { value: values[key] }); toast.success('Setting saved'); reload(); } catch (e) { toast.error(errorMessage(e)); }
  };
  const visible = (data ?? []).filter((s) => s.key !== 'dashboard.widgets' && !s.key.startsWith('reports.email.'));
  const groups = [...new Set(visible.map((s) => s.category))];
  return (
    <div className="grid gap-4 xl:grid-cols-3">
      <div className="space-y-4 xl:col-span-2">
        <ReportEmailSettingsCard />
        {groups.map((g) => (
          <Card key={g}>
            <CardHeader><div className="flex items-center gap-3"><IconTile icon={SlidersHorizontal} tone="soft" /><CardTitle>{titleCase(g)}</CardTitle></div></CardHeader>
            <CardContent className="space-y-2">
              {visible.filter((s) => s.category === g).map((s) => (
                <div key={s.key} className="grid items-center gap-2 rounded-xl bg-muted/40 p-3 sm:grid-cols-[1fr_14rem_auto]">
                  <div><p className="text-sm font-medium">{s.description}</p><p className="font-mono text-xs text-muted-foreground">{s.key}</p></div>
                  {signInPolicyKeys.has(s.key) ? <>
                    <p className="text-sm">{s.value}</p>
                    <Button size="sm" variant="outline" asChild><Link to="/security?tab=logins">Sign-in policy</Link></Button>
                  </> : <>
                    <Input aria-label={s.description ?? s.key} type={s.valueType === 'NUMBER' ? 'number' : 'text'} value={values[s.key] ?? ''} onChange={(e) => setValues({ ...values, [s.key]: e.target.value })} />
                    <Button size="sm" variant="outline" disabled={values[s.key] === (s.value ?? '')} onClick={() => save(s.key)}>Save</Button>
                  </>}
                </div>
              ))}
            </CardContent>
          </Card>
        ))}
      </div>
      <div className="space-y-4">
        {data && <DashboardWidgets value={(data.find((x) => x.key === 'dashboard.widgets')?.value) ?? ''} onSaved={reload} />}
        {ref.data && (['statuses', 'priorities'] as const).map((k) => (
          <Card key={k}>
            <CardHeader><div><CardTitle>Ticket {k}</CardTitle><CardDescription>Display labels and colours. The lifecycle itself is fixed.</CardDescription></div></CardHeader>
            <CardContent className="space-y-2">
              {ref.data![k].map((s) => <ConfigRow key={s.code} kind={k} item={s} onSaved={ref.reload} />)}
            </CardContent>
          </Card>
        ))}
      </div>
    </div>
  );
}

interface ReportEmailConfig { recipients: string; frequency: string; hourUtc: number; reportType: string }

const SCHEDULED_REPORT_TYPES = [
  ['productivity', 'Employee productivity'],
  ['sla', 'SLA compliance'],
  ['pending', 'Pending tickets'],
  ['ageing', 'Ticket ageing'],
  ['client', 'Client report'],
  ['project', 'Project report'],
  ['team', 'Team report'],
  ['daily', 'Daily analytics'],
  ['weekly', 'Weekly analytics'],
  ['monthly', 'Monthly analytics'],
] as const;

function ReportEmailSettingsCard() {
  const { data, reload } = useApi<ReportEmailConfig>('/settings/report-email');
  const [draft, setDraft] = useState<ReportEmailConfig | null>(null);
  const [saving, setSaving] = useState(false);
  useEffect(() => { if (data) setDraft(data); }, [data]);
  const save = async () => {
    if (!draft) return;
    setSaving(true);
    try {
      const { data: updated } = await api.put<ReportEmailConfig>('/settings/report-email', draft);
      setDraft(updated);
      toast.success('Report email settings saved');
      reload();
    } catch (e) { toast.error(errorMessage(e)); }
    finally { setSaving(false); }
  };
  if (!draft) return <TableSkeleton />;
  const dirty = !data || draft.recipients !== data.recipients || draft.frequency !== data.frequency
    || draft.hourUtc !== data.hourUtc || draft.reportType !== data.reportType;
  return (
    <Card>
      <CardHeader><div><CardTitle>Operational report emails</CardTitle><CardDescription>Choose which team or analytics report to send, its cadence, and default recipients. Scheduled reports cover the previous complete period and run in UTC.</CardDescription></div></CardHeader>
      <CardContent className="space-y-4">
        <Field label="Default recipients" htmlFor="report-email-recipients" hint="Separate addresses with commas or new lines; up to 20 recipients.">
          <Textarea id="report-email-recipients" rows={3} value={draft.recipients} onChange={(e) => setDraft({ ...draft, recipients: e.target.value })}
            placeholder="person@example.com, another@example.com" />
        </Field>
        <div className="grid gap-3 sm:grid-cols-3">
          <Field label="Report to schedule" htmlFor="report-email-type">
            <NativeSelect id="report-email-type" value={draft.reportType} onChange={(e) => setDraft({ ...draft, reportType: e.target.value })}>
              {SCHEDULED_REPORT_TYPES.map(([value, label]) => <option key={value} value={value}>{label}</option>)}
            </NativeSelect>
          </Field>
          <Field label="Automatic schedule" htmlFor="report-email-frequency">
            <NativeSelect id="report-email-frequency" value={draft.frequency} onChange={(e) => setDraft({ ...draft, frequency: e.target.value })}>
              <option value="OFF">Off</option><option value="DAILY">Daily</option><option value="WEEKLY">Weekly</option><option value="MONTHLY">Monthly</option>
            </NativeSelect>
          </Field>
          <Field label="Queue at (UTC hour)" htmlFor="report-email-hour" hint="The scheduler checks hourly; delivery still requires SMTP configuration.">
            <Input id="report-email-hour" type="number" min={0} max={23} value={draft.hourUtc}
              onChange={(e) => setDraft({ ...draft, hourUtc: Number(e.target.value) })} />
          </Field>
        </div>
        <div className="flex items-center justify-between border-t pt-4">
          <p className="text-xs text-muted-foreground">Daily: previous day · Weekly: previous Mon–Sun · Monthly: previous calendar month</p>
          <Button onClick={save} loading={saving} disabled={!dirty}>Save report settings</Button>
        </div>
      </CardContent>
    </Card>
  );
}

function ConfigRow({ kind, item, onSaved }: { kind: 'statuses' | 'priorities'; item: { code: string; label: string; color: string }; onSaved: () => void }) {
  const [label, setLabel] = useState(item.label);
  const [color, setColor] = useState(item.color);
  const dirty = label !== item.label || color !== item.color;
  return (
    <div className="flex items-center gap-2">
      <input type="color" aria-label={`${item.code} colour`} value={color} onChange={(e) => setColor(e.target.value)} className="h-8 w-8 cursor-pointer rounded-lg border-0 bg-transparent" />
      <Input aria-label={`${item.code} label`} className="h-8" value={label} onChange={(e) => setLabel(e.target.value)} />
      <Button size="sm" variant="ghost" disabled={!dirty} onClick={async () => { try { await api.put(`/settings/${kind}/${item.code}`, { label, color }); toast.success('Saved'); onSaved(); } catch (e) { toast.error(errorMessage(e)); } }}>Save</Button>
    </div>
  );
}

function Templates() {
  const { data, reload } = useApi<{ code: string; subject: string; body: string; description?: string }[]>('/settings/email-templates');
  const [edit, setEdit] = useState<{ code: string; subject: string; body: string } | null>(null);
  return (
    <Card>
      <CardHeader><div><CardTitle>Email templates</CardTitle><CardDescription>Subjects and bodies for every automatic email</CardDescription></div></CardHeader>
      <CardContent className="grid gap-3 sm:grid-cols-2 xl:grid-cols-3">
        {(data ?? []).map((t) => (
          <div key={t.code} className="flex flex-col rounded-2xl bg-muted/50 p-4">
            <div className="flex items-start gap-3"><IconTile icon={FileText} tone="sky" /><div className="min-w-0"><p className="font-semibold">{t.description}</p><p className="truncate font-mono text-[11px] text-muted-foreground">{t.code}</p></div></div>
            <p className="mt-3 rounded-xl bg-card px-3 py-2 text-sm"><span className="text-xs text-muted-foreground">Subject · </span>{t.subject}</p>
            <div className="mt-auto flex justify-end pt-2"><Button variant="ghost" size="sm" onClick={() => setEdit({ code: t.code, subject: t.subject, body: t.body.replace(/\\n/g, '\n') })}>Edit</Button></div>
          </div>
        ))}
      </CardContent>
      <Dialog open={!!edit} onOpenChange={(o) => !o && setEdit(null)} title="Edit email template" description="Placeholders like {{name}} are replaced when the email is sent." className="max-w-2xl"
        footer={<><Button variant="outline" onClick={() => setEdit(null)}>Cancel</Button><Button onClick={async () => { try { await api.put(`/settings/email-templates/${edit!.code}`, { subject: edit!.subject, body: edit!.body }); toast.success('Template saved'); setEdit(null); reload(); } catch (e) { toast.error(errorMessage(e)); } }}>Save template</Button></>}>
        {edit && <div className="space-y-3"><Field label="Subject" htmlFor="tpl-s"><Input id="tpl-s" value={edit.subject} onChange={(e) => setEdit({ ...edit, subject: e.target.value })} /></Field>
          <Field label="Body" htmlFor="tpl-b"><Textarea id="tpl-b" rows={10} className="font-mono text-xs" value={edit.body} onChange={(e) => setEdit({ ...edit, body: e.target.value })} /></Field></div>}
      </Dialog>
    </Card>
  );
}

interface Role { code: string; name: string; description?: string; permissions: string[] }
interface Perm { code: string; module: string; description?: string }

const ROLE_CHIP = ['bg-navy text-white', 'bg-primary/10 text-primary', 'bg-sky/15 text-sky', 'bg-ok/10 text-ok', 'bg-warn/15 text-warn', 'bg-idle/15 text-idle'];

function Roles() {
  const roles = useApi<Role[]>('/roles');
  const perms = useApi<Perm[]>('/permissions');
  const [draft, setDraft] = useState<Record<string, Set<string>>>({});
  useEffect(() => { if (roles.data) setDraft(Object.fromEntries(roles.data.map((r) => [r.code, new Set(r.permissions)]))); }, [roles.data]);
  if (!roles.data || !perms.data) return <TableSkeleton />;
  const modules = [...new Set(perms.data.map((p) => p.module))];
  const toggle = (role: string, perm: string) => setDraft((d) => { const s = new Set(d[role]); if (s.has(perm)) s.delete(perm); else s.add(perm); return { ...d, [role]: s }; });
  const dirty = (r: Role) => { const s = draft[r.code]; return !!s && (s.size !== r.permissions.length || r.permissions.some((p) => !s.has(p))); };
  const save = async (r: Role) => {
    try { await api.put(`/roles/${r.code}/permissions`, { permissions: [...draft[r.code]] }); toast.success(`${r.name} permissions saved. Takes effect within a minute.`); roles.reload(); } catch (e) { toast.error(errorMessage(e)); }
  };
  return (
    <Card>
      <CardHeader><div><CardTitle>Role permission matrix</CardTitle><CardDescription>Enforced on the server for every request. Project Lead is a per-project designation, not a role.</CardDescription></div></CardHeader>
      <CardContent className="px-0">
        <div className="overflow-x-auto">
          <table className="w-full text-sm">
            <thead className="sticky top-0 z-10 bg-card"><tr><th className="px-4 py-3 text-left text-xs font-medium text-muted-foreground">Permission</th>
              {roles.data.map((r, i) => <th key={r.code} className="px-2 py-3 text-center text-xs font-medium"><span className={`inline-block rounded-full px-2.5 py-1 font-semibold ${ROLE_CHIP[i % ROLE_CHIP.length]}`}>{r.name}</span>{dirty(r) && <Button size="sm" className="mt-1 h-6 w-full text-[11px]" onClick={() => save(r)}>Save</Button>}</th>)}</tr></thead>
            <tbody>
              {modules.map((m) => (
                <Fragment key={m}>
                  <tr><td colSpan={roles.data!.length + 1} className="px-4 pb-1 pt-4 text-xs font-semibold uppercase tracking-wide text-primary">{titleCase(m)}</td></tr>
                  {perms.data!.filter((p) => p.module === m).map((p) => (
                    <tr key={p.code} className="transition-colors hover:bg-accent/50">
                      <td className="px-4 py-1.5"><p>{p.description}</p><p className="font-mono text-[11px] text-muted-foreground">{p.code}</p></td>
                      {roles.data!.map((r) => <td key={r.code} className="text-center"><label className="inline-grid cursor-pointer place-items-center"><input type="checkbox" className="peer sr-only" aria-label={`${r.name}: ${p.code}`} checked={draft[r.code]?.has(p.code) ?? false} onChange={() => toggle(r.code, p.code)} />
                        <span className="grid h-6 w-6 place-items-center rounded-lg bg-muted text-transparent transition peer-checked:bg-brand peer-checked:text-white peer-checked:shadow-glow peer-focus-visible:ring-2 peer-focus-visible:ring-ring"><Check className="h-3.5 w-3.5" /></span></label></td>)}
                    </tr>
                  ))}
                </Fragment>
              ))}
            </tbody>
          </table>
        </div>
      </CardContent>
    </Card>
  );
}

function Jobs() {
  const { data, reload } = useApi<{ jobName: string; startedAt: string; finishedAt?: string; status: string; itemsProcessed: number; message?: string }[]>('/settings/jobs', undefined, { interval: 30_000 });
  return (
    <Card>
      <CardHeader><div><CardTitle>Scheduled job history</CardTitle><CardDescription>Last 100 runs. Each job holds a database lock so it never runs twice at the same time.</CardDescription></div><Button size="sm" variant="ghost" onClick={reload}><RotateCw /> Refresh</Button></CardHeader>
      <CardContent className="px-0">
        {(data ?? []).length === 0 ? <EmptyState title="No job runs yet" description="Jobs start within a few minutes of server start." /> : (
          <ul className="space-y-0.5 px-2">{data!.map((j, i) => (
            <FeedItem key={i} icon={j.status === 'SUCCESS' ? CheckCircle2 : j.status === 'FAILED' ? XCircle : Loader} tone={j.status === 'SUCCESS' ? 'bg-ok/10 text-ok' : j.status === 'FAILED' ? 'bg-breach/10 text-breach' : 'bg-sky/15 text-sky'}
              title={<span className="flex flex-wrap items-center gap-2"><span className="font-mono text-xs font-semibold">{j.jobName}</span><Badge tone={j.status === 'SUCCESS' ? 'green' : j.status === 'FAILED' ? 'red' : 'blue'}>{titleCase(j.status)}</Badge></span>}
              meta={<>{j.itemsProcessed} items · {j.finishedAt ? `${((new Date(j.finishedAt).getTime() - new Date(j.startedAt).getTime()) / 1000).toFixed(1)}s` : 'running'}{j.message ? ` · ${j.message}` : ''}</>}
              right={<span className="display-num whitespace-nowrap text-xs text-muted-foreground">{dateTime(j.startedAt)}</span>} />
          ))}</ul>
        )}
      </CardContent>
    </Card>
  );
}

interface Mail { id: string; recipient: string; subject: string; status: string; attempts: number; maxAttempts: number; nextAttemptAt: string; lastError?: string; attachmentName?: string; createdAt: string; sentAt?: string }

function EmailLog() {
  const [page, setPage] = useState(0);
  const { data, reload } = useApi<Page<Mail>>('/notifications/email-log', { page, size: 25 });
  return (
    <Card>
      <CardHeader><div><CardTitle>Email delivery</CardTitle><CardDescription>Outgoing email queue with retry status</CardDescription></div></CardHeader>
      <CardContent className="px-0">
        {(data?.content ?? []).length === 0 ? <EmptyState title="No emails queued yet" /> : (
          <>
            <ul className="space-y-0.5 px-2">{data!.content.map((m) => (
              <FeedItem key={m.id} icon={m.status === 'SENT' ? MailCheck : m.status === 'FAILED' ? MailX : MailIcon} tone={m.status === 'SENT' ? 'bg-ok/10 text-ok' : m.status === 'FAILED' ? 'bg-breach/10 text-breach' : 'bg-warn/15 text-warn'}
                title={<><span className="font-semibold">{m.subject}</span>{m.attachmentName && <span className="ml-2 inline-flex items-center gap-1 rounded-full bg-muted px-2 py-0.5 text-[11px]"><Paperclip className="h-3 w-3" />{m.attachmentName}</span>}</>}
                meta={<>{m.recipient} · {dateTime(m.createdAt)} · attempt {m.attempts} of {m.maxAttempts}{m.lastError ? ` · ${m.lastError}` : ''}</>}
                right={<div className="flex items-center gap-2"><Badge tone={m.status === 'SENT' ? 'green' : m.status === 'FAILED' ? 'red' : 'amber'}>{titleCase(m.status)}</Badge>
                  {m.status === 'FAILED' && <Button size="sm" variant="outline" onClick={async () => { await api.post(`/notifications/email-log/${m.id}/retry`); toast.success('Queued for retry'); reload(); }}>Retry</Button>}</div>} />
            ))}</ul>
            <Pagination page={data!.page} totalPages={data!.totalPages} total={data!.totalElements} onPage={setPage} />
          </>
        )}
      </CardContent>
    </Card>
  );
}

const WIDGETS: [string, string][] = [['kpis', 'Headline numbers'], ['trend', 'Ticket flow'], ['priority', 'Priority mix'], ['status', 'Where tickets are'], ['team', 'Team performance'], ['workforce', 'Workforce (who is working now)']];

function DashboardWidgets({ value, onSaved }: { value: string; onSaved: () => void }) {
  const enabled = new Set(value.split(',').map((x) => x.trim()).filter(Boolean));
  const toggle = async (key: string, on: boolean) => {
    const next = WIDGETS.map(([k]) => k).filter((k) => (k === key ? on : enabled.has(k)));
    try { await api.put('/settings/dashboard.widgets', { value: next.join(',') }); toast.success('Dashboard updated for everyone'); onSaved(); } catch (e) { toast.error(errorMessage(e)); }
  };
  return (
    <Card>
      <CardHeader><div className="flex items-center gap-3"><IconTile icon={LayoutGrid} tone="soft" /><div><CardTitle>Dashboard widgets</CardTitle><CardDescription>Tiles shown on everyone's dashboard</CardDescription></div></div></CardHeader>
      <CardContent className="space-y-1">
        {WIDGETS.map(([k, label]) => (
          <label key={k} className="flex cursor-pointer items-center justify-between rounded-xl px-3 py-2 text-sm hover:bg-accent/60">
            <span>{label}</span><Switch checked={enabled.has(k)} onCheckedChange={(on) => toggle(k, on)} aria-label={`Show ${label}`} />
          </label>
        ))}
      </CardContent>
    </Card>
  );
}

interface FieldDef { id: string; fieldKey: string; label: string; fieldType: 'TEXT' | 'NUMBER' | 'DATE' | 'SELECT' | 'BOOLEAN'; options?: string; required: boolean; projectId?: string; active: boolean }
const FIELD_TYPES: [FieldDef['fieldType'], string][] = [['TEXT', 'Text'], ['NUMBER', 'Number'], ['DATE', 'Date'], ['SELECT', 'Choice list'], ['BOOLEAN', 'Yes / no']];

function CustomFields() {
  const lk = useLookups();
  const { data, reload } = useApi<FieldDef[]>('/custom-fields/all');
  const [edit, setEdit] = useState<Partial<FieldDef> | null>(null);
  const [busy, setBusy] = useState(false);
  const save = async () => {
    if (!edit) return;
    setBusy(true);
    try {
      const body = { fieldKey: edit.fieldKey, label: edit.label, fieldType: edit.fieldType, options: edit.options, required: !!edit.required, projectId: edit.projectId || undefined, active: edit.active ?? true };
      if (edit.id) await api.put(`/custom-fields/${edit.id}`, body); else await api.post('/custom-fields', body);
      toast.success('Custom field saved'); setEdit(null); reload();
    } catch (e) { toast.error(errorMessage(e)); } finally { setBusy(false); }
  };
  const deactivate = async (f: FieldDef) => {
    if (!window.confirm(`Stop using the field ${f.label}? Values already on tickets are kept.`)) return;
    try { await api.delete(`/custom-fields/${f.id}`); toast.success('Field deactivated'); reload(); } catch (e) { toast.error(errorMessage(e)); }
  };
  const projectName = (id?: string) => (id ? lk.projects.find((p) => p.id === id)?.name ?? 'One project' : 'All projects');
  return (
    <Card>
      <CardHeader><div className="flex items-center gap-3"><IconTile icon={ListPlus} tone="brand" /><div><CardTitle>Custom ticket fields</CardTitle><CardDescription>Extra fields on the ticket form, for every project or one project. Required fields are enforced when people create or edit tickets; integrations are never blocked.</CardDescription></div></div>
        <Button size="sm" onClick={() => setEdit({ fieldType: 'TEXT', required: false, active: true })}><Plus /> Add field</Button></CardHeader>
      <CardContent>
        {(data ?? []).length === 0 ? <EmptyState title="No custom fields yet" description="Add fields such as asset tag, site or contract number." /> : (
          <div className="grid gap-3 sm:grid-cols-2 xl:grid-cols-3">
            {data!.map((f) => (
              <div key={f.id} className={`flex flex-col rounded-2xl bg-muted/50 p-4 ${f.active ? '' : 'outline-dashed outline-2 -outline-offset-2 outline-muted-foreground/40 shadow-none'}`}>
                <div className="flex items-start justify-between gap-2">
                  <div className="min-w-0"><p className="font-semibold">{f.label}</p><p className="truncate font-mono text-[11px] text-muted-foreground">{f.fieldKey}</p></div>
                  <div className="flex flex-wrap justify-end gap-1">{f.required && <Badge tone="amber">Required</Badge>}{!f.active && <Badge>Inactive</Badge>}</div>
                </div>
                <div className="mt-3 flex flex-wrap gap-1.5 text-xs">
                  <span className="rounded-full bg-primary/10 px-2.5 py-1 font-semibold text-primary">{FIELD_TYPES.find(([t]) => t === f.fieldType)?.[1]}</span>
                  <span className="rounded-full bg-card px-2.5 py-1 shadow-glass">{projectName(f.projectId)}</span>
                </div>
                {f.fieldType === 'SELECT' && f.options && <p className="mt-2 text-xs text-muted-foreground">Choices: {f.options}</p>}
                <div className="mt-auto flex justify-end gap-1 pt-3">
                  <Button variant="ghost" size="sm" onClick={() => setEdit(f)}>Edit</Button>
                  {f.active && <Button variant="ghost" size="sm" onClick={() => deactivate(f)}>Deactivate</Button>}
                </div>
              </div>
            ))}
          </div>
        )}
      </CardContent>
      <Dialog open={!!edit} onOpenChange={(o) => !o && setEdit(null)} title={edit?.id ? 'Edit custom field' : 'Add custom field'}
        footer={<><Button variant="outline" onClick={() => setEdit(null)}>Cancel</Button><Button loading={busy} disabled={!edit?.label || !edit?.fieldKey || (edit.fieldType === 'SELECT' && !edit.options)} onClick={save}>Save field</Button></>}>
        {edit && (
          <div className="grid gap-3 sm:grid-cols-2">
            <Field label="Label" htmlFor="cf-label"><Input id="cf-label" value={edit.label ?? ''} onChange={(e) => setEdit({ ...edit, label: e.target.value, fieldKey: edit.id ? edit.fieldKey : e.target.value.toLowerCase().trim().replace(/[^a-z0-9]+/g, '_').replace(/^_+|_+$/g, '').replace(/^(\d)/, 'f_$1') })} /></Field>
            <Field label="Key" htmlFor="cf-key" hint={edit.id ? 'Fixed once created' : 'Lower-case letters, digits and _'}><Input id="cf-key" className="font-mono" disabled={!!edit.id} spellCheck={false} value={edit.fieldKey ?? ''} onChange={(e) => setEdit({ ...edit, fieldKey: e.target.value })} /></Field>
            <Field label="Type" htmlFor="cf-type"><NativeSelect id="cf-type" value={edit.fieldType} onChange={(e) => setEdit({ ...edit, fieldType: e.target.value as FieldDef['fieldType'] })}>{FIELD_TYPES.map(([t, l]) => <option key={t} value={t}>{l}</option>)}</NativeSelect></Field>
            <Field label="Applies to" htmlFor="cf-proj"><NativeSelect id="cf-proj" value={edit.projectId ?? ''} onChange={(e) => setEdit({ ...edit, projectId: e.target.value || undefined })}><option value="">All projects</option>{lk.projects.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}</NativeSelect></Field>
            {edit.fieldType === 'SELECT' && <Field label="Choices" htmlFor="cf-opts" className="sm:col-span-2" hint="Separate with commas, e.g. Pune, Mumbai, Remote"><Input id="cf-opts" value={edit.options ?? ''} onChange={(e) => setEdit({ ...edit, options: e.target.value })} /></Field>}
            <label className="flex items-center gap-2 text-sm"><Switch checked={!!edit.required} onCheckedChange={(v) => setEdit({ ...edit, required: v })} /> Required</label>
            {edit.id && <label className="flex items-center gap-2 text-sm"><Switch checked={edit.active ?? true} onCheckedChange={(v) => setEdit({ ...edit, active: v })} /> Active</label>}
          </div>
        )}
      </Dialog>
    </Card>
  );
}

interface NRule { id: string; projectId?: string; eventType: string; channel: 'IN_APP' | 'EMAIL' | 'BOTH'; active: boolean }
const RULE_EVENTS: [string, string][] = [['TICKET_ASSIGNED', 'Ticket assigned to someone'], ['SLA_BREACH', 'SLA breached'], ['TICKET_ESCALATED', 'Ticket escalated'], ['CRITICAL_INCIDENT', 'Critical ticket created'], ['APPROVAL_REQUESTED', 'Approval requested']];

function NotificationRules() {
  const lk = useLookups();
  const { data, reload } = useApi<NRule[]>('/notifications/rules');
  const [form, setForm] = useState<{ eventType: string; projectId: string; channel: NRule['channel'] } | null>(null);
  const save = async () => {
    try { await api.post('/notifications/rules', { ...form, projectId: form!.projectId || undefined }); toast.success('Rule added'); setForm(null); reload(); } catch (e) { toast.error(errorMessage(e)); }
  };
  const remove = async (r: NRule) => {
    if (!window.confirm('Delete this notification rule?')) return;
    try { await api.delete(`/notifications/rules/${r.id}`); reload(); } catch (e) { toast.error(errorMessage(e)); }
  };
  const label = (e: string) => RULE_EVENTS.find(([k]) => k === e)?.[1] ?? titleCase(e);
  return (
    <Card>
      <CardHeader><div className="flex items-center gap-3"><IconTile icon={Bell} tone="amber" /><div><CardTitle>Notification rules</CardTitle><CardDescription>In-app notifications are always sent. A rule with Email or Both also emails the people notified, for all projects or one project.</CardDescription></div></div>
        <Button size="sm" onClick={() => setForm({ eventType: 'TICKET_ASSIGNED', projectId: '', channel: 'EMAIL' })}><Plus /> Add rule</Button></CardHeader>
      <CardContent>
        {(data ?? []).length === 0 ? <EmptyState title="No notification rules" description="Without rules, people get in-app notifications only." /> : (
          <ul className="space-y-1">
            {data!.map((r) => (
              <FeedItem key={r.id} icon={r.channel === 'IN_APP' ? Bell : MailIcon} tone={r.channel === 'IN_APP' ? 'bg-primary/10 text-primary' : 'bg-ok/10 text-ok'}
                title={<span className="font-semibold">{label(r.eventType)}</span>}
                meta={<>{r.projectId ? lk.projects.find((p) => p.id === r.projectId)?.name ?? 'One project' : 'All projects'} · {r.channel === 'BOTH' ? 'In-app and email' : r.channel === 'EMAIL' ? 'Email' : 'In-app only'}{r.active ? '' : ' · inactive'}</>}
                right={<Button variant="ghost" size="icon" aria-label={`Delete rule for ${label(r.eventType)}`} onClick={() => remove(r)}><Trash2 /></Button>} />
            ))}
          </ul>
        )}
      </CardContent>
      <Dialog open={!!form} onOpenChange={(o) => !o && setForm(null)} title="Add notification rule"
        footer={<><Button variant="outline" onClick={() => setForm(null)}>Cancel</Button><Button onClick={save}>Add rule</Button></>}>
        {form && (
          <div className="grid gap-3 sm:grid-cols-2">
            <Field label="When" htmlFor="nr-event" className="sm:col-span-2"><NativeSelect id="nr-event" value={form.eventType} onChange={(e) => setForm({ ...form, eventType: e.target.value })}>{RULE_EVENTS.map(([k, l]) => <option key={k} value={k}>{l}</option>)}</NativeSelect></Field>
            <Field label="Project" htmlFor="nr-proj"><NativeSelect id="nr-proj" value={form.projectId} onChange={(e) => setForm({ ...form, projectId: e.target.value })}><option value="">All projects</option>{lk.projects.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}</NativeSelect></Field>
            <Field label="Send" htmlFor="nr-ch"><NativeSelect id="nr-ch" value={form.channel} onChange={(e) => setForm({ ...form, channel: e.target.value as NRule['channel'] })}><option value="EMAIL">Email</option><option value="BOTH">In-app and email</option><option value="IN_APP">In-app only</option></NativeSelect></Field>
          </div>
        )}
      </Dialog>
    </Card>
  );
}
