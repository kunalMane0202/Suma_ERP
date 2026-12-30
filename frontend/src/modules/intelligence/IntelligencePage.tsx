import { useCallback, useEffect, useId, useMemo, useState } from 'react';
import { Download, Plus, Trash2 } from 'lucide-react';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { Input, NativeSelect } from '@/components/ui/input';
import { Field } from '@/components/ui/label';
import { PageHeader } from '@/components/common';
import { useAuth } from '@/contexts/AuthContext';
import { useApi } from '@/hooks/useApi';
import { api, errorMessage } from '@/services/api';
import { toast } from 'sonner';
import { TBody, TD, TH, THead, TR, Table } from '@/components/ui/table';
import type { Page, Project } from '@/types/api';

type Tab = 'Budget' | 'Recognition' | 'Intelligence';
type Period = 'Quarter' | 'HalfYear' | 'Annual';
type BudgetLine = { id: string; label: string; quantity: number; rate: number; actual: number; included: boolean };
type Candidate = { id: number; name: string; days: number; scores: string[] };
type BudgetState = { lines: BudgetLine[]; revenue: number; months: number; reserve: number; awards: number[] };
type BudgetVersionSummary = { version: number; createdAt: string; createdByName: string };
type BudgetVersion = BudgetVersionSummary & { budget: BudgetState };
type BudgetWorkspace = { current: BudgetVersion | null; history: BudgetVersionSummary[] };

const metricNames = ['Productivity', 'Quality', 'SLA', 'CSAT', 'First response', 'Knowledge', 'Innovation', 'Collaboration'];
const initialLines: BudgetLine[] = [
  { id: 'line-1', label: 'L1 engineers', quantity: 6, rate: 28000, actual: 168000, included: true },
  { id: 'line-2', label: 'Team leader', quantity: 1, rate: 45000, actual: 45000, included: true },
  { id: 'line-3', label: 'Benefits', quantity: 1, rate: 25000, actual: 24000, included: true },
  { id: 'line-4', label: 'Software', quantity: 7, rate: 2000, actual: 14000, included: true },
  { id: 'line-5', label: 'Infrastructure', quantity: 1, rate: 15000, actual: 16000, included: true },
  { id: 'line-6', label: 'Utilities', quantity: 1, rate: 8000, actual: 8500, included: true },
  { id: 'line-7', label: 'Office', quantity: 1, rate: 20000, actual: 21000, included: true },
  { id: 'line-8', label: 'Training', quantity: 1, rate: 5000, actual: 4000, included: true },
  { id: 'line-9', label: 'R&R', quantity: 1, rate: 5000, actual: 5000, included: true },
  { id: 'line-10', label: 'Allowances', quantity: 1, rate: 12000, actual: 12000, included: true },
  { id: 'line-11', label: 'Travel', quantity: 1, rate: 10000, actual: 0, included: false },
];

const money = (value: number) => new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR', maximumFractionDigits: 2 }).format(value);
const clamp = (value: number, max = 1_000_000_000) => Number.isFinite(value) ? Math.max(0, Math.min(max, value)) : 0;
const createInitialBudget = (): BudgetState => ({
  lines: initialLines.map((line) => ({ ...line })),
  revenue: 450000,
  months: 12,
  reserve: 5,
  awards: [60000, 5000, 7500, 15000, 5000],
});
const newLineId = () => globalThis.crypto?.randomUUID?.() ?? `line-${Date.now()}-${Math.random()}`;

function NumberField({ label, value, onChange, max, step = 1, disabled = false }: { label: string; value: number; onChange: (value: number) => void; max?: number; step?: number; disabled?: boolean }) {
  const id = useId();
  return <Field label={label} htmlFor={id}><Input id={id} type="number" min={0} max={max} step={step} value={value} disabled={disabled} onChange={(e) => onChange(clamp(Number(e.target.value), max))} /></Field>;
}

export default function IntelligencePage() {
  const { user } = useAuth();
  const canReadProjects = user?.permissions.includes('PROJECT_READ') ?? false;
  const canWriteProjects = user?.permissions.includes('PROJECT_WRITE') ?? false;
  const { data: projectPage, error: projectError, loading: projectsLoading } = useApi<Page<Project>>(
    canReadProjects ? '/projects' : null,
    { size: 200 },
  );
  const projects = canReadProjects ? projectPage?.content ?? [] : [];
  const [selectedProjectId, setSelectedProjectId] = useState('');
  const [tab, setTab] = useState<Tab>('Budget');
  const [lines, setLines] = useState(() => createInitialBudget().lines);
  const [revenue, setRevenue] = useState(450000);
  const [months, setMonths] = useState(12);
  const [reserve, setReserve] = useState(5);
  const [weights, setWeights] = useState([20, 25, 20, 15, 5, 5, 5, 5]);
  const [period, setPeriod] = useState<Period>('Quarter');
  const [candidates, setCandidates] = useState<Record<Period, Candidate[]>>({ Quarter: [], HalfYear: [], Annual: [] });
  const [health, setHealth] = useState([90, 75, 85, 80, 95]);
  const [staff, setStaff] = useState(6);
  const [volume, setVolume] = useState(100);
  const [handlingMinutes, setHandlingMinutes] = useState(20);
  const [risks, setRisks] = useState([0, 0, 0]);
  const [awards, setAwards] = useState([60000, 5000, 7500, 15000, 5000]);
  const [savedBudget, setSavedBudget] = useState<BudgetState>(createInitialBudget);
  const [budgetHistory, setBudgetHistory] = useState<BudgetVersionSummary[]>([]);
  const [currentVersion, setCurrentVersion] = useState<number | null>(null);
  const [viewingVersion, setViewingVersion] = useState<number | null>(null);
  const [workspaceLoading, setWorkspaceLoading] = useState(false);
  const [savingBudget, setSavingBudget] = useState(false);
  const [loadingVersion, setLoadingVersion] = useState<number | null>(null);
  const [workspaceError, setWorkspaceError] = useState('');

  const applyBudget = useCallback((budget: BudgetState) => {
    setLines(budget.lines);
    setRevenue(budget.revenue);
    setMonths(budget.months);
    setReserve(budget.reserve);
    setAwards(budget.awards);
  }, []);
  const budgetState: BudgetState = { lines, revenue, months, reserve, awards };
  const isBudgetDirty = JSON.stringify(budgetState) !== JSON.stringify(savedBudget);
  const canSaveBudget = currentVersion === null || isBudgetDirty;
  const canEditBudget = !!selectedProjectId && canWriteProjects && !workspaceLoading
    && !savingBudget && loadingVersion === null && !workspaceError;
  const selectedProject = projects.find((project) => project.id === selectedProjectId);

  useEffect(() => {
    let active = true;
    if (!selectedProjectId) {
      const defaults = createInitialBudget();
      applyBudget(defaults);
      setSavedBudget(defaults);
      setBudgetHistory([]);
      setCurrentVersion(null);
      setViewingVersion(null);
      setWorkspaceError('');
      setWorkspaceLoading(false);
      return () => { active = false; };
    }

    setWorkspaceLoading(true);
    setWorkspaceError('');
    api.get<BudgetWorkspace>(`/projects/${selectedProjectId}/intelligence/budget`)
      .then(({ data }) => {
        if (!active) return;
        const loadedBudget = data.current?.budget ?? createInitialBudget();
        applyBudget(loadedBudget);
        setSavedBudget(loadedBudget);
        setBudgetHistory(data.history);
        setCurrentVersion(data.current?.version ?? null);
        setViewingVersion(null);
      })
      .catch((error: unknown) => {
        if (!active) return;
        setWorkspaceError(errorMessage(error));
        const defaults = createInitialBudget();
        applyBudget(defaults);
        setSavedBudget(defaults);
        setBudgetHistory([]);
        setCurrentVersion(null);
        setViewingVersion(null);
      })
      .finally(() => { if (active) setWorkspaceLoading(false); });
    return () => { active = false; };
  }, [selectedProjectId, applyBudget]);

  const planned = lines.reduce((sum, line) => sum + (line.included ? line.quantity * line.rate : 0), 0);
  const actual = lines.reduce((sum, line) => sum + line.actual, 0);
  const allocation = planned * (1 + reserve / 100);
  const weightTotal = weights.reduce((sum, weight) => sum + weight, 0);
  const currentCandidates = candidates[period];
  const ranked = useMemo(() => currentCandidates
    .filter((candidate) => candidate.name.trim() && candidate.days >= 30
      && candidate.scores.length === metricNames.length
      && candidate.scores.every((score) => score !== '' && Number(score) >= 0 && Number(score) <= 100)
      && Number(candidate.scores[1]) >= 85 && Number(candidate.scores[2]) >= 90)
    .map((candidate) => ({
      ...candidate,
      score: candidate.scores.reduce((sum, score, i) => sum + Number(score) * weights[i], 0) / 100,
    }))
    .filter((candidate) => candidate.score >= 80)
    .sort((a, b) => b.score - a.score || Number(b.scores[1]) - Number(a.scores[1])),
  [currentCandidates, weights]);

  const updateLine = (id: string, patch: Partial<BudgetLine>) => setLines((old) => old.map((line) => line.id === id ? { ...line, ...patch } : line));
  const updateCandidate = (id: number, patch: Partial<Candidate>) => setCandidates((old) => ({
    ...old,
    [period]: old[period].map((candidate) => candidate.id === id ? { ...candidate, ...patch } : candidate),
  }));
  const addCandidate = () => setCandidates((old) => ({
    ...old,
    [period]: [...old[period], { id: Date.now() + Math.random(), name: '', days: 0, scores: Array(metricNames.length).fill('') }],
  }));
  const handleProjectChange = (projectId: string) => {
    if (isBudgetDirty) {
      toast.warning('Save or discard this project budget before switching projects.');
      return;
    }
    setWorkspaceLoading(!!projectId);
    setSelectedProjectId(projectId);
  };
  const discardBudgetChanges = () => {
    applyBudget(savedBudget);
    setViewingVersion(null);
  };
  const saveBudget = async () => {
    if (!selectedProjectId || !canWriteProjects || !canSaveBudget || workspaceLoading || workspaceError) return;
    setSavingBudget(true);
    setWorkspaceError('');
    try {
      const response = await api.post<BudgetVersion>(`/projects/${selectedProjectId}/intelligence/budget`, budgetState);
      const saved = response.data;
      applyBudget(saved.budget);
      setSavedBudget(saved.budget);
      setCurrentVersion(saved.version);
      setViewingVersion(null);
      setBudgetHistory((old) => [
        { version: saved.version, createdAt: saved.createdAt, createdByName: saved.createdByName },
        ...old.filter((item) => item.version !== saved.version),
      ].slice(0, 20));
      toast.success(`Saved budget version ${saved.version}`);
    } catch (error) {
      const message = errorMessage(error);
      toast.error(message);
    } finally {
      setSavingBudget(false);
    }
  };
  const loadBudgetVersion = async (version: number) => {
    if (!selectedProjectId || isBudgetDirty || workspaceLoading || loadingVersion !== null) {
      toast.warning('Save or discard current changes before loading a previous version.');
      return;
    }
    setLoadingVersion(version);
    try {
      const response = await api.get<BudgetVersion>(`/projects/${selectedProjectId}/intelligence/budget/versions/${version}`);
      applyBudget(response.data.budget);
      setViewingVersion(response.data.version);
    } catch (error) {
      const message = errorMessage(error);
      toast.error(message);
    } finally {
      setLoadingVersion(null);
    }
  };
  const exportJson = () => {
    const blob = new Blob([JSON.stringify({
      project: selectedProject ? { id: selectedProject.id, code: selectedProject.code, name: selectedProject.name } : null,
      latestSavedBudgetVersion: currentVersion,
      viewedBudgetVersion: viewingVersion,
      lines, revenue, months, reserve, weights, candidates, health, awards, staff, volume, handlingMinutes, risks,
    }, null, 2)], { type: 'application/json' });
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = 'erp-planning.json';
    link.click();
    window.setTimeout(() => URL.revokeObjectURL(url), 1000);
  };

  return (
    <>
      <PageHeader title="ERP Intelligence Center" description="Save versioned budget plans per project. Recognition and intelligence inputs remain temporary." actions={<Button variant="outline" onClick={exportJson}><Download /> Export JSON</Button>} />
      <Card className="mb-5">
        <CardContent className="grid gap-3 pt-5 md:grid-cols-[minmax(16rem,1fr)_2fr] md:items-end">
          <Field label="Portal project" htmlFor="intelligence-project">
            <NativeSelect id="intelligence-project" value={selectedProjectId}
              disabled={!canReadProjects || projectsLoading || workspaceLoading || savingBudget || loadingVersion !== null || projects.length === 0}
              onChange={(event) => handleProjectChange(event.target.value)}>
              <option value="">{projectsLoading ? 'Loading projects…' : 'Select a project'}</option>
              {projects.map((project) => <option key={project.id} value={project.id}>{project.code} — {project.name}</option>)}
            </NativeSelect>
          </Field>
          <p className="text-sm text-muted-foreground">
            {selectedProject ? `Budget data is scoped to ${selectedProject.code} — ${selectedProject.name}.` : 'Select a project to load or save its budget.'}
            {' '}Recognition, health, capacity, and risk data are not saved.
          </p>
          {projectError && <p role="alert" className="text-sm text-destructive md:col-span-2">Could not load portal projects: {projectError}</p>}
          {!canReadProjects && (
            <p role="status" className="text-sm text-muted-foreground md:col-span-2">Project read permission is required to load project-scoped budgets.</p>
          )}
          {canReadProjects && !projectsLoading && projects.length === 0 && !projectError && (
            <p role="status" className="text-sm text-muted-foreground md:col-span-2">No portal projects are available for this account.</p>
          )}
        </CardContent>
      </Card>
      <div className="mb-5 flex flex-wrap gap-2" role="tablist" aria-label="Intelligence tools">
        {(['Budget', 'Recognition', 'Intelligence'] as const).map((item) => (
          <Button key={item} role="tab" aria-selected={tab === item} variant={tab === item ? 'default' : 'outline'} onClick={() => setTab(item)}>{item}</Button>
        ))}
      </div>

      {tab === 'Budget' && (
        <div className="space-y-4">
          <Card>
            <CardHeader><CardTitle>{selectedProject ? `Saved budget — ${selectedProject.name}` : 'Project budget versions'}</CardTitle></CardHeader>
            <CardContent className="space-y-4">
              {!selectedProjectId && <p role="status" className="text-sm text-muted-foreground">Select a project to load its saved budget. Example values are shown until then.</p>}
              {selectedProjectId && workspaceLoading && <p role="status" className="text-sm text-muted-foreground">Loading this project’s budget…</p>}
              {selectedProjectId && workspaceError && <p role="alert" className="text-sm text-destructive">Could not load or save this project’s budget: {workspaceError}</p>}
              {selectedProjectId && !workspaceLoading && !workspaceError && (
                <>
                  <div className="flex flex-wrap items-center gap-2 text-sm">
                    <span>Latest saved version:</span>
                    {currentVersion === null ? <Badge tone="neutral">Not saved</Badge> : <Badge tone="blue">v{currentVersion}</Badge>}
                    {viewingVersion !== null && <Badge tone="amber">Viewing v{viewingVersion}</Badge>}
                    {isBudgetDirty && <Badge tone="amber">Unsaved changes</Badge>}
                  </div>
                  {currentVersion === null && <p className="text-sm text-muted-foreground">No budget has been saved for this project. Review the example values and save when ready.</p>}
                  <div className="flex flex-wrap gap-2">
                    {canWriteProjects ? (
                      <>
                        <Button onClick={saveBudget} disabled={!canSaveBudget || savingBudget || !canEditBudget}>
                          {savingBudget ? 'Saving…' : currentVersion === null ? 'Save project budget' : 'Save new version'}
                        </Button>
                        {isBudgetDirty && <Button variant="outline" onClick={discardBudgetChanges} disabled={savingBudget}>Discard changes</Button>}
                      </>
                    ) : <p role="status" className="text-sm text-muted-foreground">You have read-only access. Project budget changes cannot be saved.</p>}
                  </div>
                  {budgetHistory.length > 0 && (
                    <div className="space-y-2 border-t pt-4">
                      <h3 className="font-medium">Version history</h3>
                      <ul className="space-y-2">
                        {budgetHistory.map((version) => (
                          <li key={version.version} className="flex flex-wrap items-center justify-between gap-2 text-sm">
                            <span>v{version.version} · {new Date(version.createdAt).toLocaleString()} · {version.createdByName}</span>
                            <Button variant="outline" size="sm" onClick={() => loadBudgetVersion(version.version)}
                              disabled={isBudgetDirty || loadingVersion !== null || workspaceLoading}>
                              {loadingVersion === version.version ? 'Loading…' : `Load v${version.version}`}
                            </Button>
                          </li>
                        ))}
                      </ul>
                    </div>
                  )}
                </>
              )}
            </CardContent>
          </Card>
          <Card>
            <CardHeader><CardTitle>Monthly financial planner</CardTitle></CardHeader>
            <CardContent className="space-y-4">
              <p className="text-sm text-muted-foreground">Actual cost includes excluded expenses; planned allocation includes only selected lines. {canEditBudget ? 'Changes are saved only when you choose Save.' : 'Select a project with write access to edit its saved budget.'}</p>
              <div className="grid gap-3 sm:grid-cols-3">
                <NumberField label="Monthly revenue (INR)" value={revenue} onChange={setRevenue} step={1000} disabled={!canEditBudget} />
                <NumberField label="Projection months" value={months} onChange={setMonths} max={120} disabled={!canEditBudget} />
                <NumberField label="Reserve %" value={reserve} onChange={setReserve} max={100} step={0.1} disabled={!canEditBudget} />
              </div>
              <div className="overflow-x-auto">
                <Table>
                  <THead><TR><TH>Expense</TH><TH>Quantity</TH><TH>Monthly rate</TH><TH>Actual cost</TH><TH>Include</TH><TH>Planned</TH><TH aria-label="Remove line" /></TR></THead>
                  <TBody>{lines.map((line) => (
                    <TR key={line.id}>
                      <TD><Input aria-label={`${line.label} expense name`} value={line.label} disabled={!canEditBudget} onChange={(e) => updateLine(line.id, { label: e.target.value })} /></TD>
                      <TD><Input aria-label={`${line.label} quantity`} type="number" min={0} value={line.quantity} disabled={!canEditBudget} onChange={(e) => updateLine(line.id, { quantity: clamp(Number(e.target.value)) })} /></TD>
                      <TD><Input aria-label={`${line.label} monthly rate`} type="number" min={0} value={line.rate} disabled={!canEditBudget} onChange={(e) => updateLine(line.id, { rate: clamp(Number(e.target.value)) })} /></TD>
                      <TD><Input aria-label={`${line.label} actual monthly cost`} type="number" min={0} value={line.actual} disabled={!canEditBudget} onChange={(e) => updateLine(line.id, { actual: clamp(Number(e.target.value)) })} /></TD>
                      <TD><input aria-label={`Include ${line.label} in budget`} type="checkbox" checked={line.included} disabled={!canEditBudget} onChange={(e) => updateLine(line.id, { included: e.target.checked })} /></TD>
                      <TD className="num">{money(line.included ? line.quantity * line.rate : 0)}</TD>
                      <TD><Button variant="ghost" size="icon" aria-label={`Remove ${line.label}`} disabled={!canEditBudget} onClick={() => setLines((old) => old.filter((item) => item.id !== line.id))}><Trash2 /></Button></TD>
                    </TR>
                  ))}</TBody>
                </Table>
              </div>
              <Button variant="outline" disabled={!canEditBudget} onClick={() => setLines((old) => [...old, { id: newLineId(), label: 'New expense', quantity: 1, rate: 0, actual: 0, included: true }])}><Plus /> Add expense</Button>
              <div className="grid gap-3 sm:grid-cols-2 xl:grid-cols-4">
                <Metric label="Monthly allocation" value={money(allocation)} />
                <Metric label="Actual cost (all items)" value={money(actual)} />
                <Metric label="Remaining allocation" value={money(allocation - actual)} />
                <Metric label="Actual operating profit" value={money(revenue - actual)} />
                <Metric label="Actual margin" value={revenue ? `${((revenue - actual) / revenue * 100).toFixed(2)}%` : 'N/A'} />
                <Metric label="Full project allocation" value={money(allocation * months)} />
                <Metric label="Projected surplus after reserve" value={money((revenue - allocation) * months)} />
                <Metric label="Utilization" value={allocation ? `${(actual / allocation * 100).toFixed(1)}%` : 'N/A'} />
              </div>
              <p role="status" className="text-sm font-medium">{actual > allocation ? 'Critical: budget exceeded' : allocation && actual / allocation >= 0.9 ? 'Warning: utilization above 90%' : 'Within allocation'}</p>
            </CardContent>
          </Card>
          <Card>
            <CardHeader><CardTitle>R&R annual budget</CardTitle></CardHeader>
            <CardContent>
              <div className="grid gap-3 sm:grid-cols-2 xl:grid-cols-5">
                {['Allocation', 'Quarterly prize', 'Half-year prize', 'Annual prize', 'Other awards'].map((label, index) => (
                  <NumberField key={label} label={`${label} (INR)`} value={awards[index]} onChange={(value) => setAwards((old) => old.map((item, i) => i === index ? value : item))} disabled={!canEditBudget} />
                ))}
              </div>
              <div className="mt-4 grid gap-3 sm:grid-cols-2">
                <Metric label="Annual award costs" value={money(awards[1] * 4 + awards[2] * 2 + awards[3] + awards[4])} />
                <Metric label="Remaining" value={money(awards[0] - awards[1] * 4 - awards[2] * 2 - awards[3] - awards[4])} />
              </div>
            </CardContent>
          </Card>
        </div>
      )}

      {tab === 'Recognition' && (
        <div className="space-y-4">
          <Card>
            <CardHeader><CardTitle>Recognition calculator</CardTitle></CardHeader>
            <CardContent className="space-y-4">
              <p className="text-sm text-muted-foreground">Use verified, normalized metrics for comparable roles. Recommendations require human review; no award is approved automatically.</p>
              <div className="grid gap-3 sm:grid-cols-2">
                <Field label="Evaluation period" htmlFor="recognition-period"><NativeSelect id="recognition-period" value={period} onChange={(e) => setPeriod(e.target.value as Period)}>{(['Quarter', 'HalfYear', 'Annual'] as const).map((item) => <option key={item} value={item}>{item === 'HalfYear' ? 'Half-year' : item}</option>)}</NativeSelect></Field>
                <div className="flex items-end"><Button onClick={addCandidate}><Plus /> Add candidate</Button></div>
              </div>
              <div className="grid gap-3 sm:grid-cols-2 xl:grid-cols-4">
                {metricNames.map((name, index) => (
                  <NumberField key={name} label={`${name} weight (%)`} value={weights[index]} max={100}
                    onChange={(value) => setWeights((old) => old.map((item, i) => i === index ? value : item))} />
                ))}
              </div>
              <p className={weightTotal === 100 ? 'text-sm' : 'text-sm text-destructive'}>Weight total: {weightTotal}%{weightTotal !== 100 ? ' — weights must total 100%.' : ''}</p>
              {currentCandidates.map((candidate) => (
                <Card key={candidate.id} className="bg-muted/30">
                  <CardContent className="space-y-3 pt-5">
                    <div className="grid gap-3 sm:grid-cols-2">
                      <Field label="Employee ID or name" htmlFor={`candidate-${candidate.id}-name`}><Input id={`candidate-${candidate.id}-name`} value={candidate.name} onChange={(e) => updateCandidate(candidate.id, { name: e.target.value })} /></Field>
                      <NumberField label="Eligible days" value={candidate.days} onChange={(value) => updateCandidate(candidate.id, { days: value })} />
                    </div>
                    <div className="grid gap-3 sm:grid-cols-2 xl:grid-cols-4">
                      {metricNames.map((metric, index) => (
                        <Field key={metric} label={`${metric} (%)`} htmlFor={`candidate-${candidate.id}-metric-${index}`}>
                          <Input id={`candidate-${candidate.id}-metric-${index}`} type="number" min={0} max={100} value={candidate.scores[index]}
                            onChange={(e) => updateCandidate(candidate.id, { scores: candidate.scores.map((value, i) => i === index ? e.target.value : value) })} />
                        </Field>
                      ))}
                    </div>
                  </CardContent>
                </Card>
              ))}
              {weightTotal === 100 && (
                <div>
                  <h3 className="mb-2 font-semibold">Eligible recommendations — pending review</h3>
                  {ranked.length === 0 ? <p className="text-sm text-muted-foreground">No eligible candidates.</p> : ranked.map((candidate, index) => {
                    const tied = ranked.some((other, otherIndex) => otherIndex !== index && other.score === candidate.score);
                    return <p key={candidate.id} className="flex flex-wrap items-center gap-2 py-1 text-sm">
                      <span>{candidate.name}: {candidate.score.toFixed(2)}</span>
                      {tied && <Badge tone="amber">Tie — review required</Badge>}
                      {!tied && <Badge tone="neutral">Pending human review</Badge>}
                    </p>;
                  })}
                </div>
              )}
            </CardContent>
          </Card>
        </div>
      )}

      {tab === 'Intelligence' && (
        <div className="space-y-4">
          <Card>
            <CardHeader><CardTitle>Project health score</CardTitle></CardHeader>
            <CardContent>
              <div className="grid gap-3 sm:grid-cols-2 xl:grid-cols-5">
                {['SLA', 'Backlog health', 'Availability', 'Deadlines', 'Quality'].map((label, index) => (
                  <NumberField key={label} label={`${label} (%)`} value={health[index]} max={100}
                    onChange={(value) => setHealth((old) => old.map((item, i) => i === index ? value : item))} />
                ))}
              </div>
              <div className="mt-4"><Metric label="Weighted health score" value={`${health.reduce((sum, value, index) => sum + value * [0.3, 0.25, 0.2, 0.15, 0.1][index], 0).toFixed(1)} / 100`} /></div>
            </CardContent>
          </Card>
          <Card>
            <CardHeader><CardTitle>Capacity simulation</CardTitle></CardHeader>
            <CardContent>
              <div className="grid gap-3 sm:grid-cols-3">
                <NumberField label="Available staff" value={staff} onChange={setStaff} />
                <NumberField label="Daily tickets" value={volume} onChange={setVolume} />
                <NumberField label="Handling minutes per ticket" value={handlingMinutes} onChange={setHandlingMinutes} />
              </div>
              <div className="mt-4 grid gap-3 sm:grid-cols-2">
                <Metric label="Estimated daily capacity" value={handlingMinutes ? String(Math.floor(staff * 360 / handlingMinutes)) : 'N/A'} />
                <Metric label="Estimated backlog" value={handlingMinutes ? String(Math.max(0, volume - Math.floor(staff * 360 / handlingMinutes))) : 'N/A'} />
              </div>
              <p className="mt-2 text-xs text-muted-foreground">Uses a fixed six productive hours per staff member; validate local work schedules before relying on this estimate.</p>
            </CardContent>
          </Card>
          <Card>
            <CardHeader><CardTitle>Risk radar</CardTitle></CardHeader>
            <CardContent>
              <div className="grid gap-3 sm:grid-cols-3">
                {['Unassigned critical tickets', 'Overdue commitments', 'Missing handovers'].map((label, index) => (
                  <NumberField key={label} label={label} value={risks[index]}
                    onChange={(value) => setRisks((old) => old.map((item, i) => i === index ? value : item))} />
                ))}
              </div>
              <p className="mt-4 text-sm" role="status">{risks.some(Boolean) ? `Operational review required: ${risks.reduce((sum, value) => sum + value, 0)} flagged items.` : 'No risks entered.'}</p>
            </CardContent>
          </Card>
        </div>
      )}
    </>
  );
}

function Metric({ label, value }: { label: string; value: string }) {
  return <Card><CardContent className="px-5 py-4"><p className="text-[13px] font-medium text-muted-foreground">{label}</p><p className="display-num mt-2 break-words text-xl font-semibold text-primary">{value}</p></CardContent></Card>;
}
