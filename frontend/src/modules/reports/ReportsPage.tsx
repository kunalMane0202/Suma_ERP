import { Building2, Calendar, CalendarClock, CalendarDays, CalendarRange, Clock, Download, FileSpreadsheet, FolderKanban, Hourglass, Mail, Timer, Trophy, UsersRound } from 'lucide-react';
import type { LucideIcon } from 'lucide-react';
import { useState } from 'react';
import { IconTile } from '@/components/layout';
import { useUrlState } from '@/hooks/useUrlState';
import { Link } from 'react-router-dom';
import { Bar, BarChart, CartesianGrid, Legend, ResponsiveContainer, Tooltip as RTooltip, XAxis, YAxis } from 'recharts';
import { toast } from 'sonner';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Button } from '@/components/ui/button';
import { Input, NativeSelect, Textarea } from '@/components/ui/input';
import { Dialog } from '@/components/ui/dialog';
import { Table, TBody, TD, TH, THead, TR } from '@/components/ui/table';
import { TableSkeleton } from '@/components/ui/skeleton';
import { EmptyState, ErrorState, PageHeader } from '@/components/common';
import { useApi } from '@/hooks/useApi';
import { useLookups } from '@/hooks/useLookups';
import { useAuth } from '@/contexts/AuthContext';
import { api, download, errorMessage } from '@/services/api';
import { CHART, SERIES, ageingColors, tooltipStyle } from '@/utils/chart';
import { useTheme } from '@/contexts/ThemeContext';
import { dateTime, isoDate } from '@/utils/format';

const ICONS: Record<string, LucideIcon> = { productivity: Trophy, sla: Timer, pending: Hourglass, ageing: CalendarClock, daily: CalendarDays, weekly: CalendarRange, monthly: Calendar, client: Building2, project: FolderKanban, team: UsersRound };

const TYPES: { key: string; label: string; description: string; chart?: { x: string; bars: [string, string][] } }[] = [
  { key: 'productivity', label: 'Employee productivity', description: 'Assigned, resolved and breached tickets per engineer', chart: { x: 'employee', bars: [['resolved', SERIES.resolved], ['open', SERIES.received], ['breached', SERIES.breached]] } },
  { key: 'sla', label: 'SLA compliance', description: 'Response and resolution compliance by project and priority' },
  { key: 'pending', label: 'Pending tickets', description: 'Every open ticket with its age and due time' },
  { key: 'ageing', label: 'Ticket ageing', description: 'Open tickets bucketed by age', chart: { x: 'project', bars: [['lt24h', 'AGE0'], ['d1to3', 'AGE1'], ['d3to7', 'AGE2'], ['d7to14', 'AGE3'], ['gt14d', 'AGE4']] } },
  { key: 'daily', label: 'Daily report', description: 'Today, ticket movement' },
  { key: 'weekly', label: 'Weekly report', description: 'Last 7 days, by day', chart: { x: 'date', bars: [['received', SERIES.received], ['resolved', SERIES.resolved], ['breached', SERIES.breached]] } },
  { key: 'monthly', label: 'Monthly report', description: 'Last 30 days, by day', chart: { x: 'date', bars: [['received', SERIES.received], ['resolved', SERIES.resolved], ['breached', SERIES.breached]] } },
  { key: 'client', label: 'Client report', description: 'Volumes and breaches per client', chart: { x: 'client', bars: [['received', SERIES.received], ['resolved', SERIES.resolved], ['breached', SERIES.breached]] } },
  { key: 'project', label: 'Project report', description: 'Volumes and breaches per project', chart: { x: 'project', bars: [['received', SERIES.received], ['resolved', SERIES.resolved], ['breached', SERIES.breached]] } },
  { key: 'team', label: 'Team report', description: 'Volumes and breaches per team', chart: { x: 'team', bars: [['received', SERIES.received], ['resolved', SERIES.resolved], ['breached', SERIES.breached]] } },
];

interface Report { type: string; title: string; from: string; to: string; columns: string[]; rows: Record<string, unknown>[] }
interface EmailQueueResult { queued: number; attachmentName: string }
const label = (c: string) => c.replace(/([A-Z])/g, ' $1').replace(/^lt24h$/, '< 24h').replace(/^d(\d+)to(\d+)$/, '$1–$2 days').replace(/^gt14d$/, '> 14 days').replace(/^./, (x) => x.toUpperCase());

export default function ReportsPage() {
  const age = ageingColors(useTheme().theme === 'DARK');
  const { can, user } = useAuth();
  const [emailOpen, setEmailOpen] = useState(false);
  const [emailRecipients, setEmailRecipients] = useState('');
  const [emailSending, setEmailSending] = useState(false);
  const lk = useLookups();
  const [type, setType] = useUrlState('report', 'productivity');
  const [from, setFrom] = useUrlState('from');
  const [to, setTo] = useUrlState('to', isoDate(new Date()));
  const [projectId, setProjectId] = useUrlState('projectId');
  const def = TYPES.find((t) => t.key === type)!;
  const canOps = can('REPORT_VIEW');
  const { data, error, loading, reload } = useApi<Report>(canOps ? `/reports/${type}` : null, { from: from || undefined, to, projectId: projectId || undefined });
  const exp = async (format: string) => {
    try { await download(`/reports/${type}/export`, { format, from: from || undefined, to, projectId: projectId || undefined }); } catch (e) { toast.error(errorMessage(e)); }
  };
  const sendEmail = async () => {
    setEmailSending(true);
    try {
      const { data: result } = await api.post<EmailQueueResult>(`/reports/${type}/email`, {
        recipients: emailRecipients, from: from || null, to: to || null, projectId: projectId || null,
      });
      toast.success(`Report queued for ${result.queued} recipient${result.queued === 1 ? '' : 's'}`);
      setEmailOpen(false);
      setEmailRecipients('');
    } catch (e) { toast.error(errorMessage(e)); }
    finally { setEmailSending(false); }
  };
  const fmt = (v: unknown) => (v == null ? '—' : typeof v === 'string' && /^\d{4}-\d{2}-\d{2}T/.test(v) ? dateTime(v) : typeof v === 'boolean' ? (v ? 'Yes' : 'No') : String(v));

  return (
    <>
      <PageHeader title="Reports & analytics" description="Operational reports computed from live ticket data. Attendance reports live under Team attendance." />
      {(can('ATTENDANCE_REPORT_VIEW') || user?.projectLead) && (
        <Card tone="tint" className="mb-4"><CardContent className="flex flex-wrap items-center justify-between gap-3 py-4">
          <div className="flex items-center gap-3"><IconTile icon={Clock} tone="brand" /><div><p className="font-semibold">Attendance reports</p><p className="text-sm text-muted-foreground">Daily and monthly attendance with Excel, CSV and PDF export, plus Project Lead deliveries.</p></div></div>
          <Button asChild variant="outline"><Link to="/attendance/team">Open attendance reports</Link></Button>
        </CardContent></Card>
      )}
      {canOps && (
        <div className="grid gap-4 lg:grid-cols-[16rem_1fr]">
          <Card className="h-fit p-2">
            <nav aria-label="Report types"><ul className="space-y-0.5">
              {TYPES.map((t) => (
                <li key={t.key}><button onClick={() => setType(t.key)} className={`flex w-full items-center gap-3 rounded-xl px-2 py-2 text-left text-sm transition ${type === t.key ? 'bg-brand text-white shadow-glow' : 'hover:bg-accent'}`}>
                  {(() => { const I = ICONS[t.key] ?? FileSpreadsheet; return <span className={`grid h-8 w-8 shrink-0 place-items-center rounded-lg ${type === t.key ? 'bg-white/20' : 'bg-primary/10 text-primary'}`}><I className="h-4 w-4" /></span>; })()}
                  <span className="font-medium">{t.label}</span></button></li>
              ))}
            </ul></nav>
          </Card>
          <div className="min-w-0 space-y-4">
            <Card>
              <CardHeader className="flex-wrap">
                <div><CardTitle>{def.label}</CardTitle><CardDescription>{def.description}{data ? ` · ${data.from} to ${data.to}` : ''}</CardDescription></div>
                <div className="flex flex-wrap items-center gap-2">
                  <Input type="date" aria-label="From" className="h-9 w-40 rounded-full text-xs" value={from} onChange={(e) => setFrom(e.target.value)} />
                  <Input type="date" aria-label="To" className="h-9 w-40 rounded-full text-xs" value={to} onChange={(e) => setTo(e.target.value)} />
                  {lk.projects.length > 0 && <NativeSelect aria-label="Project" className="h-9 w-44 rounded-full text-xs" value={projectId} onChange={(e) => setProjectId(e.target.value)}><option value="">All projects</option>{lk.projects.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}</NativeSelect>}
                  {can('REPORT_EXPORT') && <><Button size="sm" variant="outline" onClick={() => exp('xlsx')}><FileSpreadsheet /> Excel</Button><Button size="sm" variant="outline" onClick={() => exp('csv')}><Download /> CSV</Button><Button size="sm" variant="outline" onClick={() => setEmailOpen(true)}><Mail /> Email</Button></>}
                </div>
              </CardHeader>
              {data && data.rows.length > 0 && totals(data).length > 0 && (
                <div className="grid grid-cols-2 gap-2 px-5 pb-4 sm:grid-cols-4">
                  {totals(data).slice(0, 4).map(([k, v]) => (
                    <div key={k} className="rounded-2xl bg-muted/60 px-4 py-3"><p className="truncate text-xs text-muted-foreground">Total {label(k).toLowerCase()}</p><p className="display-num text-2xl">{v.toLocaleString()}</p></div>
                  ))}
                </div>
              )}
              {def.chart && data && data.rows.length > 0 && (
                <CardContent className="h-[260px]">
                  <ResponsiveContainer width="100%" height="100%">
                    <BarChart data={data.rows.slice(0, 31).map(({ role: _role, ...r }) => r)} margin={{ left: -16, right: 8 }}>
                      <CartesianGrid stroke={CHART.grid} strokeDasharray="3 3" vertical={false} />
                      <XAxis dataKey={def.chart.x} tick={{ fontSize: 10, fill: CHART.axis }} tickLine={false} axisLine={false} interval="preserveStartEnd" tickFormatter={(v: string) => (v.length > 14 ? v.slice(0, 13) + '…' : v)} />
                      <YAxis allowDecimals={false} tick={{ fontSize: 10, fill: CHART.axis }} tickLine={false} axisLine={false} />
                      <RTooltip {...tooltipStyle} />
                      <Legend wrapperStyle={{ fontSize: 12 }} formatter={(v: string) => <span className="text-muted-foreground">{v}</span>} />
                      {def.chart.bars.map(([k, c]) => <Bar key={k} dataKey={k} name={label(k)} fill={c.startsWith('AGE') ? age[Number(c.slice(3))] : c} radius={type === 'ageing' ? 0 : [6, 6, 0, 0]} maxBarSize={28} stackId={type === 'ageing' ? 'a' : undefined} stroke={type === 'ageing' ? 'hsl(var(--card))' : undefined} strokeWidth={type === 'ageing' ? 2 : 0} />)}
                    </BarChart>
                  </ResponsiveContainer>
                </CardContent>
              )}
            </Card>
            <Card className="pt-2">
              {error && <div className="p-4"><ErrorState message={error} onRetry={reload} /></div>}
              {loading && !data ? <TableSkeleton /> : data && (data.rows.length === 0 ? <EmptyState title="No data for this range" /> : (
                <Table scrollLabel={`${def.label} table`}>
                  <THead><TR>{data.columns.map((c) => <TH key={c}>{label(c)}</TH>)}</TR></THead>
                  <TBody>{data.rows.map((r, i) => <TR key={i}>{data.columns.map((c) => <TD key={c} className={typeof r[c] === 'number' ? 'num' : ''}>{fmt(r[c])}</TD>)}</TR>)}</TBody>
                </Table>
              ))}
            </Card>
          </div>
        </div>
      )}
      <Dialog open={emailOpen} onOpenChange={setEmailOpen} title="Email this report"
        description="The report will be attached as an Excel file. Leave recipients blank to use the defaults saved in Configuration → System."
        footer={<><Button variant="outline" onClick={() => setEmailOpen(false)}>Cancel</Button><Button onClick={sendEmail} loading={emailSending}><Mail /> Queue email</Button></>}>
        <label htmlFor="report-recipients" className="mb-1.5 block text-sm font-medium">Recipients</label>
        <Textarea id="report-recipients" rows={3} value={emailRecipients} onChange={(e) => setEmailRecipients(e.target.value)}
          placeholder="person@example.com, another@example.com" />
        <p className="mt-2 text-xs text-muted-foreground">Separate multiple addresses with commas or new lines. Report dates and project filters are included.</p>
      </Dialog>
    </>
  );
}

function totals(r: Report): [string, number][] {
  return r.columns.filter((c) => !/percent|pct|rate|avg|average|hours|minutes|age/i.test(c) && r.rows.every((x) => typeof x[c] === 'number' || x[c] == null) && r.rows.some((x) => typeof x[c] === 'number'))
    .map((c) => [c, r.rows.reduce((a, x) => a + (Number(x[c]) || 0), 0)]);
}
