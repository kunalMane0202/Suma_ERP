import { useEffect, useMemo, useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { CalendarClock, CheckCircle2, Download, Plus, Trash2, Upload, WandSparkles } from 'lucide-react';
import { toast } from 'sonner';
import { isAxiosError } from 'axios';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Input, NativeSelect } from '@/components/ui/input';
import { Table, TBody, TD, TH, THead, TR } from '@/components/ui/table';
import { EmptyState, ErrorState, PageHeader } from '@/components/common';
import { useAuth } from '@/contexts/AuthContext';
import { api, errorMessage } from '@/services/api';
import type {
  WorkforceAttendanceRow, WorkforceConfiguration, WorkforceEntry, WorkforceGenerationResult,
  WorkforceImportResult, WorkforceProject, WorkforceRoster, WorkforceRosterEmployee, WorkforceShiftType,
  WorkforceRequirement, WorkforceRosterRequest, WorkforceSelfEntry, WorkforceValidationRow,
} from '@/types/workforce';

type View = 'roster' | 'validation' | 'attendance' | 'shifts' | 'my-roster';

function currentPeriod() {
  const now = new Date();
  return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}`;
}

function endOfMonth(period: string) {
  const [year, month] = period.split('-').map(Number);
  return `${year}-${String(month).padStart(2, '0')}-${String(new Date(year, month, 0).getDate()).padStart(2, '0')}`;
}

function resultTone(result: string): 'green' | 'amber' | 'red' | 'neutral' {
  if (result === 'VERIFIED' || result === 'MATCHED' || result === 'OFF') return 'green';
  if (result === 'LATE' || result === 'EARLY_EXIT' || result === 'UNSCHEDULED') return 'amber';
  if (result === 'MISSING') return 'red';
  return result === 'DRAFT' ? 'neutral' : 'red';
}

function exportCsv<T extends object>(fileName: string, rows: T[]) {
  if (!rows.length) return;
  const headers = Object.keys(rows[0]);
  const cell = (value: unknown) => {
    let text = String(value ?? '');
    if (/^[\s]*[=+\-@]/.test(text)) text = `'${text}`;
    return `"${text.replace(/"/g, '""')}"`;
  };
  const content = [headers.map(cell).join(','), ...rows.map((row) => Object.values(row).map(cell).join(','))].join('\r\n');
  const href = URL.createObjectURL(new Blob([content], { type: 'text/csv;charset=utf-8' }));
  const anchor = document.createElement('a');
  anchor.href = href;
  anchor.download = fileName;
  document.body.appendChild(anchor);
  anchor.click();
  anchor.remove();
  window.setTimeout(() => URL.revokeObjectURL(href), 1000);
}

export default function WorkforcePage() {
  const { can } = useAuth();
  const canWrite = can('PROJECT_WRITE');
  const canViewAttendance = can('ATTENDANCE_REPORT_VIEW');
  const isAdmin = can('SETTINGS_MANAGE');
  const [projects, setProjects] = useState<WorkforceProject[]>([]);
  const [projectId, setProjectId] = useState('');
  const [period, setPeriod] = useState(currentPeriod);
  const [rosterName, setRosterName] = useState('');
  const [rosterTimezone, setRosterTimezone] = useState('Asia/Kolkata');
  const [startDate, setStartDate] = useState(`${currentPeriod()}-01`);
  const [endDate, setEndDate] = useState(() => endOfMonth(currentPeriod()));
  const [creationMethod, setCreationMethod] = useState('MANUAL');
  const [sourceRosterId, setSourceRosterId] = useState('');
  const [rosters, setRosters] = useState<WorkforceRoster[]>([]);
  const [rosterId, setRosterId] = useState('');
  const [selectedRoster, setSelectedRoster] = useState<WorkforceRoster | null>(null);
  const [view, setView] = useState<View>('roster');
  const [gridView, setGridView] = useState<'day' | 'week' | 'month' | 'year'>('month');
  const [gridDate, setGridDate] = useState(`${currentPeriod()}-01`);
  const [employeeSearch, setEmployeeSearch] = useState('');
  const [selectedCells, setSelectedCells] = useState<Set<string>>(new Set());
  const [bulkShift, setBulkShift] = useState('');
  const [employees, setEmployees] = useState<WorkforceRosterEmployee[]>([]);
  const [requirements, setRequirements] = useState<WorkforceRequirement[]>([]);
  const [requirementShift, setRequirementShift] = useState('');
  const [requirementMin, setRequirementMin] = useState(1);
  const [requirementLead, setRequirementLead] = useState(false);
  const [requirementSkill, setRequirementSkill] = useState('');
  const [entries, setEntries] = useState<WorkforceEntry[]>([]);
  const [myEntries, setMyEntries] = useState<WorkforceSelfEntry[]>([]);
  const [myRequests, setMyRequests] = useState<WorkforceRosterRequest[]>([]);
  const [validation, setValidation] = useState<WorkforceValidationRow[]>([]);
  const validationErrors = validation.filter((row) => row.result !== 'VERIFIED' && row.severity !== 'WARNING');
  const validationWarnings = validation.filter((row) => row.severity === 'WARNING');
  const validationIssues = [...validationErrors, ...validationWarnings];
  const [attendance, setAttendance] = useState<WorkforceAttendanceRow[]>([]);
  const [shiftTypes, setShiftTypes] = useState<WorkforceShiftType[]>([]);
  const [file, setFile] = useState<File | null>(null);
  const [editingShift, setEditingShift] = useState<WorkforceShiftType | null>(null);
  const [shiftCode, setShiftCode] = useState('');
  const [shiftName, setShiftName] = useState('');
  const [shiftColor, setShiftColor] = useState('#64748b');
  const [shiftSkill, setShiftSkill] = useState('');
  const [shiftStart, setShiftStart] = useState('');
  const [shiftEnd, setShiftEnd] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [configuration, setConfiguration] = useState<WorkforceConfiguration | null>(null);
  const [lastGeneration, setLastGeneration] = useState<{ rosterId: string; result: WorkforceGenerationResult } | null>(null);
  const generation = lastGeneration?.rosterId === rosterId ? lastGeneration.result : null;

  useEffect(() => {
    let active = true;
    Promise.all([
      api.get<WorkforceProject[]>('/workforce/projects'),
      api.get<WorkforceShiftType[]>('/workforce/shift-types'),
    ]).then(([projectResponse, shiftResponse]) => {
      if (!active) return;
      setProjects(projectResponse.data);
      setShiftTypes(shiftResponse.data);
      if (projectResponse.data.length) {
        setProjectId(projectResponse.data[0].id);
      }
      if (isAdmin) {
        api.get<WorkforceConfiguration>('/workforce/configuration')
          .then((response) => {
            if (active) {
              setConfiguration(response.data);
              setRosterTimezone(response.data.defaultTimezone);
            }
          })
          .catch((e: unknown) => { if (active) setError(errorMessage(e)); });
      }
    }).catch((e: unknown) => {
      if (active) setError(errorMessage(e));
    });
    return () => { active = false; };
  }, [isAdmin]);

  useEffect(() => {
    let active = true;
    setRosterId('');
    setEntries([]);
    setValidation([]);
    setAttendance([]);
    setSelectedRoster(null);
    setEmployees([]);
    if (!projectId) {
      setRosters([]);
      return () => { active = false; };
    }
    Promise.all([
      api.get<WorkforceRoster[]>(`/workforce/projects/${projectId}/rosters`),
      api.get<WorkforceRosterEmployee[]>(`/workforce/projects/${projectId}/employees`),
      api.get<WorkforceRequirement[]>(`/workforce/projects/${projectId}/requirements`),
    ])
      .then(([rosterResponse, employeeResponse, requirementResponse]) => {
        if (active) {
          setRosters(rosterResponse.data);
          setEmployees(employeeResponse.data);
          setRequirements(requirementResponse.data);
        }
      })
      .catch((e: unknown) => { if (active) setError(errorMessage(e)); });
    return () => { active = false; };
  }, [projectId]);

  useEffect(() => {
    let active = true;
    if (view === 'my-roster') {
      Promise.all([
        api.get<WorkforceSelfEntry[]>('/workforce/my-roster'),
        api.get<WorkforceRosterRequest[]>('/workforce/requests/me'),
      ]).then(([rosterResponse, requestResponse]) => {
        if (active) {
          setMyEntries(rosterResponse.data);
          setMyRequests(requestResponse.data);
        }
      }).catch((e: unknown) => { if (active) setError(errorMessage(e)); });
      return () => { active = false; };
    }
    if (!rosterId) return () => { active = false; };
    const requests: Promise<unknown>[] = [
      api.get<WorkforceRoster>(`/workforce/rosters/${rosterId}`).then((r) => { if (active) setSelectedRoster(r.data); }),
    ];
    if (view === 'roster') requests.push(
      api.get<WorkforceEntry[]>(`/workforce/rosters/${rosterId}/entries`).then((r) => { if (active) setEntries(r.data); }),
    );
    if (view === 'validation') requests.push(
      api.get<WorkforceValidationRow[]>(`/workforce/rosters/${rosterId}/validation`).then((r) => { if (active) setValidation(r.data); }),
    );
    if (view === 'attendance' && canViewAttendance) requests.push(
      api.get<WorkforceAttendanceRow[]>(`/workforce/rosters/${rosterId}/attendance`).then((r) => { if (active) setAttendance(r.data); }),
    );
    Promise.all(requests).catch((e: unknown) => { if (active) setError(errorMessage(e)); });
    return () => { active = false; };
  }, [rosterId, view, canViewAttendance]);

  const loadRosters = async () => {
    if (!projectId) return;
    const response = await api.get<WorkforceRoster[]>(`/workforce/projects/${projectId}/rosters`);
    setRosters(response.data);
    setSelectedRoster(response.data.find((roster) => roster.id === rosterId) ?? null);
  };

  const loadEntries = async () => {
    if (!rosterId) return;
    const response = await api.get<WorkforceEntry[]>(`/workforce/rosters/${rosterId}/entries`);
    setEntries(response.data);
  };

  const runGeneration = async (targetRosterId: string) => {
    const { data } = await api.post<WorkforceGenerationResult>(`/workforce/rosters/${targetRosterId}/generate`);
    setLastGeneration({ rosterId: targetRosterId, result: data });
    if (data.shortages.length || data.warningAssignments > 0) {
      toast.warning(`Added ${data.assigned} shifts. Review the generation summary.`);
    } else {
      toast.success(`Added ${data.assigned} shifts.`);
    }
  };

  const createRoster = async () => {
    if (!projectId) return;
    setBusy(true);
    setError('');
    try {
      const { data } = await api.post<WorkforceRoster>('/workforce/rosters', {
        projectId, name: rosterName.trim() || `Roster ${period}`, startDate, endDate,
        timezone: rosterTimezone,
        creationMethod, sourceRosterId: sourceRosterId || undefined,
      });
      await loadRosters();
      if (creationMethod === 'AUTO') {
        try {
          await runGeneration(data.id);
        } catch (e) {
          toast.error(`Draft created. ${errorMessage(e, 'Roster generation failed.')}`);
        }
      } else {
        toast.success('Draft roster created and populated from active project employees.');
      }
      setRosterId(data.id);
      setGridDate(data.startDate);
      setView('roster');
      setSelectedCells(new Set());
    } catch (e) {
      setError(errorMessage(e, 'Roster could not be created.'));
    } finally {
      setBusy(false);
    }
  };

  const importRoster = async () => {
    if (!projectId || !file) return;
    setBusy(true);
    setError('');
    try {
      const body = new FormData();
      body.append('file', file);
      const response = await api.post<WorkforceImportResult>('/workforce/rosters/import', body, {
        params: { projectId, period },
      });
      await loadRosters();
      setRosterId(response.data.id);
      setValidation(response.data.issues);
      setView('validation');
      toast.success('Roster imported. Review validation before publishing.');
    } catch (e) {
      setError(errorMessage(e, 'Roster import failed.'));
    } finally {
      setBusy(false);
    }
  };

  const deleteRoster = async (roster: WorkforceRoster) => {
    const created = new Date(roster.createdAt).toLocaleString();
    if (!window.confirm(`Permanently delete “${roster.name}” (${roster.period}, saved ${created}) and all of its roster entries?`)) return;
    setBusy(true);
    setError('');
    try {
      await api.delete(`/workforce/rosters/${roster.id}`);
      setRosters((current) => current.filter((version) => version.id !== roster.id));
      setRosterId('');
      setSelectedRoster(null);
      setEntries([]);
      setValidation([]);
      setAttendance([]);
      setSelectedCells(new Set());
      setLastGeneration((current) => current?.rosterId === roster.id ? null : current);
      toast.success('Roster version deleted.');
    } catch (e) {
      toast.error(errorMessage(e, 'Roster version could not be deleted.'));
    } finally {
      setBusy(false);
    }
  };

  const reportRosterActionFailure = async (error: unknown, fallback: string) => {
    const message = errorMessage(error, fallback);
    if (!isAxiosError(error) || error.response?.status !== 409) {
      toast.error(message);
      return;
    }
    setError(message);
    if (view !== 'validation') {
      setValidation([]);
      setView('validation');
      return;
    }
    try {
      const { data } = await api.get<WorkforceValidationRow[]>(`/workforce/rosters/${rosterId}/validation`);
      setValidation(data);
    } catch (refreshError) {
      toast.error(errorMessage(refreshError, 'Validation results could not be refreshed.'));
    }
  };

  const publishRoster = async () => {
    if (!rosterId || !window.confirm('Publish this approved roster? The current published roster for this project and month will be archived.')) return;
    setBusy(true);
    setError('');
    try {
      await api.post(`/workforce/rosters/${rosterId}/publish`);
      await loadRosters();
      toast.success('Roster published.');
    } catch (e) {
      await reportRosterActionFailure(e, 'Roster could not be published.');
    } finally {
      setBusy(false);
    }
  };

  const saveCell = async (entry: WorkforceEntry, shift: string) => {
    if (!rosterId || busy) return;
    setBusy(true);
    setError('');
    try {
      const { data } = await api.put<WorkforceEntry>(`/workforce/rosters/${rosterId}/cells`, {
        entryId: entry.id, expectedVersion: entry.version, shift: shift || null,
      });
      setEntries((current) => current.map((item) => item.id === data.id ? data : item));
    } catch (e) {
      setError(errorMessage(e, 'Roster cell could not be saved.'));
      if (isAxiosError(e) && e.response?.status === 409) {
        await loadEntries().catch(() => {
          // Keep the original save error if refreshing the roster also fails.
        });
      }
    } finally {
      setBusy(false);
    }
  };

  const selectCells = (ids: string[], selected: boolean) => {
    setSelectedCells((current) => {
      const next = new Set(current);
      for (const id of ids) {
        if (selected) next.add(id);
        else next.delete(id);
      }
      return next;
    });
  };

  const applyBulkShift = async (targetShift: string) => {
    const cells = entries.filter((entry) => selectedCells.has(entry.id));
    if (!rosterId || !cells.length || !targetShift) return;
    const shift = targetShift === '__CLEAR__' ? null : targetShift;
    setBusy(true);
    setError('');
    try {
      const { data } = await api.put<WorkforceEntry[]>(`/workforce/rosters/${rosterId}/cells/bulk`, {
        cells: cells.map((entry) => ({ entryId: entry.id, expectedVersion: entry.version, shift })),
        reason: 'Bulk roster assignment',
      });
      setEntries(data);
      setSelectedCells(new Set());
      toast.success(`${cells.length} cells updated.`);
    } catch (e) {
      setError(errorMessage(e, 'Bulk assignment failed.'));
      await loadEntries();
    } finally {
      setBusy(false);
    }
  };

  const generateRoster = async () => {
    if (!rosterId) return;
    setBusy(true);
    setError('');
    try {
      await runGeneration(rosterId);
      await loadEntries();
    } catch (e) {
      toast.error(errorMessage(e, 'Roster generation failed.'));
    } finally {
      setBusy(false);
    }
  };

  const submitRoster = async () => {
    if (!rosterId) return;
    setBusy(true);
    setError('');
    try {
      await api.post(`/workforce/rosters/${rosterId}/submit`);
      await loadRosters();
      toast.success('Roster submitted for approval.');
    } catch (e) {
      await reportRosterActionFailure(e, 'Roster could not be submitted.');
    } finally {
      setBusy(false);
    }
  };

  const approveRoster = async (approved: boolean) => {
    if (!rosterId) return;
    const reason = window.prompt(approved ? 'Approval note (required):' : 'Reason for rejection:');
    if (!reason?.trim()) return;
    setBusy(true);
    setError('');
    try {
      await api.post(`/workforce/rosters/${rosterId}/${approved ? 'approve' : 'reject'}`, { reason: reason.trim() });
      await loadRosters();
      toast.success(approved ? 'Roster approved.' : 'Roster rejected.');
    } catch (e) {
      setError(errorMessage(e, 'Roster review failed.'));
    } finally {
      setBusy(false);
    }
  };

  const requestCorrection = async (selfEntry: WorkforceSelfEntry) => {
    const requestedShift = window.prompt(`Requested shift code (${shiftTypes.map((shift) => shift.code).join(', ')}):`);
    if (!requestedShift?.trim()) return;
    const reason = window.prompt('Reason for this roster correction:');
    if (!reason?.trim()) return;
    setBusy(true);
    setError('');
    try {
      const { data } = await api.post<WorkforceRosterRequest>('/workforce/requests', {
        rosterId: selfEntry.rosterId, entryId: selfEntry.entry.id,
        requestType: 'CORRECTION', requestedShift: requestedShift.trim(), reason: reason.trim(),
      });
      setMyRequests((current) => [data, ...current]);
      toast.success('Correction request submitted for approval.');
    } catch (e) {
      setError(errorMessage(e, 'Correction request could not be submitted.'));
    } finally {
      setBusy(false);
    }
  };

  const selectShiftType = (shift?: WorkforceShiftType) => {
    setEditingShift(shift ?? null);
    setShiftCode(shift?.code ?? '');
    setShiftName(shift?.name ?? '');
    setShiftColor(shift?.color ?? '#64748b');
    setShiftSkill(shift?.requiredSkill ?? '');
    setShiftStart(shift?.startTime ?? '');
    setShiftEnd(shift?.endTime ?? '');
  };

  const saveShiftType = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    const code = shiftCode.trim().toUpperCase();
    if (code !== editingShift?.code && shiftTypes.some((shift) => shift.code === code)) {
      setError('This shift code already exists.');
      return;
    }
    setBusy(true);
    setError('');
    try {
      const originalCode = editingShift?.code;
      const endpoint = originalCode && originalCode !== code
        ? `/workforce/shift-types/${encodeURIComponent(originalCode)}`
        : '/workforce/shift-types';
      const response = await api.put<WorkforceShiftType>(endpoint, {
        code,
        name: shiftName.trim() || code,
        color: shiftColor,
        requiredSkill: shiftSkill || null,
        startTime: shiftStart || null,
        endTime: shiftEnd || null,
        custom: editingShift?.custom ?? true,
        active: editingShift?.active ?? true,
      });
      setShiftTypes((current) => [
        ...current.filter((item) => item.code !== originalCode && item.code !== response.data.code),
        response.data,
      ].sort((a, b) => a.code.localeCompare(b.code)));
      if (originalCode && originalCode !== response.data.code) {
        setRequirements((current) => current.map((item) =>
          item.shiftCode === originalCode ? { ...item, shiftCode: response.data.code } : item));
        setRequirementShift((current) => current === originalCode ? response.data.code : current);
        setBulkShift((current) => current === originalCode ? response.data.code : current);
      }
      selectShiftType(editingShift ? response.data : undefined);
      toast.success('Shift type saved.');
    } catch (e) {
      setError(errorMessage(e, 'Shift type could not be saved.'));
    } finally {
      setBusy(false);
    }
  };

  const deleteShiftType = async () => {
    if (!editingShift || !window.confirm(`Delete shift code ${editingShift.code}?`)) return;
    setBusy(true);
    setError('');
    try {
      await api.delete(`/workforce/shift-types/${encodeURIComponent(editingShift.code)}`);
      setShiftTypes((current) => current.filter((shift) => shift.code !== editingShift.code));
      setRequirementShift((current) => current === editingShift.code ? '' : current);
      setBulkShift((current) => current === editingShift.code ? '' : current);
      selectShiftType();
      toast.success('Shift code deleted.');
    } catch (e) {
      setError(errorMessage(e, 'Shift code could not be deleted.'));
    } finally {
      setBusy(false);
    }
  };

  const saveRequirement = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (!projectId || !requirementShift) return;
    setBusy(true);
    setError('');
    try {
      const { data } = await api.put<WorkforceRequirement>(`/workforce/projects/${projectId}/requirements`, {
        shiftCode: requirementShift, minStaff: requirementMin,
        requireTeamLeader: requirementLead, requiredSkill: requirementSkill || null,
      });
      setRequirements((current) => [...current.filter((item) => item.shiftCode !== data.shiftCode), data]
        .sort((a, b) => a.shiftCode.localeCompare(b.shiftCode)));
      toast.success('Staffing requirement saved.');
    } catch (e) {
      setError(errorMessage(e, 'Staffing requirement could not be saved.'));
    } finally {
      setBusy(false);
    }
  };

  const tabs: { value: View; label: string }[] = [
    { value: 'roster', label: 'Roster' },
    { value: 'validation', label: 'Validation' },
    ...(canViewAttendance ? [{ value: 'attendance' as const, label: 'Attendance reconciliation' }] : []),
    { value: 'shifts', label: 'Shift types' },
    ...(can('ATTENDANCE_SELF') ? [{ value: 'my-roster' as const, label: 'My roster' }] : []),
  ];

  const canEditGrid = canWrite && !!selectedRoster && ['DRAFT', 'REJECTED'].includes(selectedRoster.status);

  useEffect(() => {
    setSelectedCells(new Set());
  }, [rosterId]);

  const visibleDates = useMemo(() => {
    if (!selectedRoster) return [];
    const anchor = new Date(`${gridDate}T12:00:00`);
    let first = new Date(anchor);
    let last = new Date(anchor);
    if (gridView === 'day') {
      // Keep the selected date.
    } else if (gridView === 'week') {
      const offset = (anchor.getDay() + 6) % 7;
      first.setDate(anchor.getDate() - offset);
      last = new Date(first);
      last.setDate(first.getDate() + 6);
    } else if (gridView === 'month') {
      first = new Date(anchor.getFullYear(), anchor.getMonth(), 1);
      last = new Date(anchor.getFullYear(), anchor.getMonth() + 1, 0);
    } else {
      first = new Date(anchor.getFullYear(), 0, 1);
      last = new Date(anchor.getFullYear(), 11, 31);
    }
    const rosterStart = new Date(`${selectedRoster.startDate}T12:00:00`);
    const rosterEnd = new Date(`${selectedRoster.endDate}T12:00:00`);
    if (first < rosterStart) first = rosterStart;
    if (last > rosterEnd) last = rosterEnd;
    const dates: string[] = [];
    for (const date = new Date(first); date <= last; date.setDate(date.getDate() + 1)) {
      dates.push(`${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}`);
    }
    return dates;
  }, [selectedRoster, gridDate, gridView]);

  const employeeRows = useMemo(() => {
    const byCode = new Map<string, { employeeCode: string; employeeName?: string; designation?: string; projectRole?: string; cells: Map<string, WorkforceEntry> }>();
    entries.forEach((entry) => {
      const row = byCode.get(entry.employeeCode) ?? {
        employeeCode: entry.employeeCode,
        employeeName: entry.employeeName,
        designation: entry.designation,
        projectRole: entry.projectRole,
        cells: new Map<string, WorkforceEntry>(),
      };
      row.cells.set(entry.day, entry);
      byCode.set(entry.employeeCode, row);
    });
    const search = employeeSearch.trim().toLowerCase();
    return [...byCode.values()].filter((row) => !search
      || row.employeeCode.toLowerCase().includes(search)
      || (row.employeeName ?? '').toLowerCase().includes(search)
      || (row.designation ?? '').toLowerCase().includes(search));
  }, [entries, employeeSearch]);

  const changeProject = (nextProjectId: string) => {
    if (nextProjectId !== projectId && rosterId && selectedRoster?.status === 'DRAFT'
      && !window.confirm('Your cell edits are auto-saved. Switch projects and leave this draft?')) return;
    setRosterTimezone(configuration?.defaultTimezone || 'Asia/Kolkata');
    setProjectId(nextProjectId);
  };

  return (
    <div className="space-y-4">
      <PageHeader title="Workforce planning" description="Import, validate and publish project rosters using ERP employees, projects and attendance records."
        actions={<div className="flex gap-2"><Button variant="outline" size="sm" asChild><Link to="/projects">Projects</Link></Button><Button variant="outline" size="sm" asChild><Link to="/people">People</Link></Button></div>} />
      {error && (view === 'validation'
        ? <p role="alert" className="rounded-lg bg-breach/10 p-3 text-sm text-breach">{error}</p>
        : <ErrorState message={error} />)}
      <Card>
        <CardContent className="flex flex-wrap items-end gap-3 pt-5">
          <label className="min-w-60 flex-1 text-xs font-medium text-muted-foreground">Project
            <NativeSelect className="mt-1" value={projectId} disabled={busy} onChange={(e) => changeProject(e.target.value)}>
              <option value="">Select a project</option>
              {projects.map((project) => <option key={project.id} value={project.id}>{project.code} · {project.name}</option>)}
            </NativeSelect>
          </label>
          {rosters.length > 0 && <label className="min-w-56 flex-1 text-xs font-medium text-muted-foreground">Roster version
            <NativeSelect className="mt-1" value={rosterId} disabled={busy} onChange={(e) => setRosterId(e.target.value)}>
              <option value="">Select a version</option>
              {rosters.map((roster) => <option key={roster.id} value={roster.id}>{roster.name} · {roster.period} · {roster.status} · {new Date(roster.createdAt).toLocaleString()}</option>)}
            </NativeSelect>
          </label>}
          {rosterId && selectedRoster && ['DRAFT', 'REJECTED'].includes(selectedRoster.status) && <Button variant="outline" disabled={!canWrite || busy} onClick={submitRoster}>
            <CheckCircle2 /> Submit for approval
          </Button>}
          {rosterId && selectedRoster?.status === 'SUBMITTED' && isAdmin && <>
            <Button variant="outline" disabled={busy} onClick={() => approveRoster(true)}>Approve</Button>
            <Button variant="outline" disabled={busy} onClick={() => approveRoster(false)}>Reject</Button>
          </>}
          {rosterId && selectedRoster?.status === 'APPROVED' && <Button variant="outline" disabled={!canWrite || busy} onClick={publishRoster}>
            <CheckCircle2 /> Publish approved roster
          </Button>}
          {rosterId && selectedRoster?.status === 'DRAFT' && configuration?.approvalRequired === false && <Button variant="outline" disabled={!canWrite || busy} onClick={publishRoster}>
            <CheckCircle2 /> Publish roster
          </Button>}
          {canEditGrid && selectedRoster?.id === rosterId && <Button variant="outline" disabled={busy} onClick={() => void deleteRoster(selectedRoster)}>
            <Trash2 /> Delete version
          </Button>}
        </CardContent>
      </Card>
      <div className="flex flex-wrap gap-2" role="group" aria-label="Workforce planning sections">
        {tabs.map((tab) => <Button key={tab.value} aria-pressed={view === tab.value}
          variant={view === tab.value ? 'secondary' : 'ghost'} size="sm" onClick={() => setView(tab.value)}>{tab.label}</Button>)}
      </div>

      {view === 'roster' && (
        <div className="space-y-4">
          {canWrite && <Card>
            <CardHeader><CardTitle>Create roster</CardTitle><CardDescription>Active employees assigned to this project are populated automatically for the selected date range.</CardDescription></CardHeader>
            <CardContent className="flex flex-wrap items-end gap-3">
              <label className="min-w-56 flex-1 text-xs font-medium text-muted-foreground">Roster name
                <Input className="mt-1" maxLength={160} value={rosterName} placeholder={`Roster ${period}`} onChange={(e) => setRosterName(e.target.value)} />
              </label>
              <label className="text-xs font-medium text-muted-foreground">Month
                <Input className="mt-1" type="month" value={period} onChange={(e) => {
                  setPeriod(e.target.value);
                  if (e.target.value) {
                    setStartDate(`${e.target.value}-01`);
                    setEndDate(endOfMonth(e.target.value));
                  }
                }} />
              </label>
              <label className="text-xs font-medium text-muted-foreground">Start date<Input className="mt-1" type="date" value={startDate} onChange={(e) => setStartDate(e.target.value)} /></label>
              <label className="text-xs font-medium text-muted-foreground">End date<Input className="mt-1" type="date" value={endDate} onChange={(e) => setEndDate(e.target.value)} /></label>
              <label className="text-xs font-medium text-muted-foreground">Reporting timezone
                <Input className="mt-1 w-48" value={rosterTimezone} onChange={(e) => setRosterTimezone(e.target.value)} placeholder="Asia/Kolkata" />
              </label>
              <label className="text-xs font-medium text-muted-foreground">Creation method
                <NativeSelect className="mt-1" value={creationMethod} onChange={(e) => setCreationMethod(e.target.value)}>
                  <option value="MANUAL">Manual draft</option><option value="BLANK">Blank roster</option>
                  <option value="DUPLICATE">Duplicate a previous roster</option><option value="AUTO">Automatic generation</option>
                </NativeSelect>
              </label>
              {creationMethod === 'DUPLICATE' && <label className="min-w-52 text-xs font-medium text-muted-foreground">Source roster
                <NativeSelect className="mt-1" value={sourceRosterId} onChange={(e) => setSourceRosterId(e.target.value)}>
                  <option value="">Select a source</option>
                  {rosters.map((roster) => <option key={roster.id} value={roster.id}>{roster.name || roster.period} · {roster.status}</option>)}
                </NativeSelect>
              </label>}
              <Button disabled={!projectId || !startDate || !endDate || !canWrite || busy || (creationMethod === 'DUPLICATE' && !sourceRosterId)}
                loading={busy} onClick={createRoster}><Plus /> Create roster</Button>
              <span className="w-full text-xs text-muted-foreground">{employees.length} active employees will be populated automatically.</span>
            </CardContent>
          </Card>}
          {canWrite && <Card>
            <CardHeader><CardTitle>Import roster</CardTitle><CardDescription>CSV or Excel, first sheet; columns: employee_id, date (YYYY-MM-DD), shift.</CardDescription></CardHeader>
            <CardContent className="flex flex-wrap items-end gap-3">
              <label className="text-xs font-medium text-muted-foreground">Roster month<Input className="mt-1" type="month" value={period} onChange={(e) => setPeriod(e.target.value)} /></label>
              <label className="min-w-64 flex-1 text-xs font-medium text-muted-foreground">Roster file<Input className="mt-1" type="file" accept=".csv,.xlsx,.xls" onChange={(e) => setFile(e.target.files?.[0] ?? null)} /></label>
              <Button disabled={!projectId || !file || !period || busy} loading={busy} onClick={importRoster}><Upload /> Import & validate</Button>
              <a className="text-sm text-primary hover:underline" href="/workforce-roster-sample.csv" download>Sample CSV</a>
            </CardContent>
          </Card>}
          <Card>
            <CardHeader>
              <CardTitle>Interactive roster editor</CardTitle>
              <CardDescription>{selectedRoster ? `${selectedRoster.name} · ${selectedRoster.startDate} – ${selectedRoster.endDate} · ${selectedRoster.timezone} · ${selectedRoster.status}` : 'Employee records and project allocations are managed in ERP.'}</CardDescription>
            </CardHeader>
            <CardContent>
              {generation && (generation.shortages.length > 0 || generation.warningAssignments > 0) &&
                <div className="mb-4 space-y-2 rounded-lg border p-3 text-sm" role="status">
                  <p className="font-medium">Last generation added {generation.assigned} shifts</p>
                  {generation.warningAssignments > 0 &&
                    <div className="flex flex-wrap items-center gap-2">
                      <p>{generation.warningAssignments} assignments need conflict review.</p>
                      <Button size="sm" variant="outline" onClick={() => setView('validation')}>Review validation</Button>
                    </div>}
                  {generation.shortages.length > 0 && <details open>
                    <summary className="cursor-pointer">Staffing details ({generation.shortages.length})</summary>
                    <ul className="mt-2 max-h-48 list-inside list-disc overflow-auto">
                      {generation.shortages.map((shortage) => <li key={shortage}>{shortage}</li>)}
                    </ul>
                  </details>}
                </div>}
              {!projectId ? <EmptyState title="Select a project" /> : !rosterId ? <EmptyState title="Select or create a roster" /> : entries.length === 0 ? <EmptyState title="No roster entries" /> : (
                <>
                  <div className="mb-3 flex flex-wrap items-end gap-3">
                    <label className="text-xs font-medium text-muted-foreground">View
                      <NativeSelect className="mt-1 w-32" value={gridView} onChange={(e) => setGridView(e.target.value as typeof gridView)}>
                        <option value="day">Daily</option><option value="week">Weekly</option><option value="month">Monthly</option><option value="year">Annual</option>
                      </NativeSelect>
                    </label>
                    <label className="text-xs font-medium text-muted-foreground">Date
                      <Input className="mt-1 w-40" type="date" value={gridDate} onChange={(e) => setGridDate(e.target.value)} />
                    </label>
                    <label className="min-w-48 flex-1 text-xs font-medium text-muted-foreground">Find employee
                      <Input className="mt-1" value={employeeSearch} onChange={(e) => setEmployeeSearch(e.target.value)} placeholder="Name, ID or designation" />
                    </label>
                    {canEditGrid &&
                      <Button size="sm" variant="outline" disabled={busy} onClick={generateRoster}><WandSparkles /> Generate</Button>}
                    <Button size="sm" variant="outline" onClick={() => exportCsv('roster.csv', entries)}><Download /> Export CSV</Button>
                  </div>
                  {canEditGrid && <div className="mb-3 flex flex-wrap items-end gap-2">
                    <label className="text-xs font-medium text-muted-foreground">Bulk assign
                      <NativeSelect className="mt-1 w-44" value={bulkShift} onChange={(e) => setBulkShift(e.target.value)}>
                        <option value="">Select a shift</option><option value="__CLEAR__">Clear assignment</option>
                        {shiftTypes.filter((shift) => shift.active).map((shift) => <option key={shift.code} value={shift.code}>{shift.name?.trim() || shift.code}</option>)}
                      </NativeSelect>
                    </label>
                    <Button size="sm" disabled={!selectedCells.size || !bulkShift || busy} loading={busy}
                      onClick={() => void applyBulkShift(bulkShift)}>Apply to {selectedCells.size} cells</Button>
                    <span className="text-xs text-muted-foreground">Use an employee checkbox to select all editable cells in the current date view.</span>
                  </div>}
                  <div className="max-h-[70vh] overflow-auto rounded-lg border">
                    <table className="min-w-max border-collapse text-sm" aria-label="Interactive roster grid">
                      <thead className="sticky top-0 z-20 bg-card">
                        <tr>
                          <th className="sticky left-0 z-30 min-w-56 border-b bg-card px-3 py-2 text-left">Employee / role</th>
                          {visibleDates.map((date) => <th key={date} className="min-w-28 border-b px-2 py-2 text-center">{date.slice(5)}<br /><span className="text-xs text-muted-foreground">{new Date(`${date}T12:00:00`).toLocaleDateString(undefined, { weekday: 'short' })}</span></th>)}
                        </tr>
                      </thead>
                      <tbody>
                        {employeeRows.map((employee) => {
                          const rowIds = visibleDates.flatMap((date) => {
                            const entry = employee.cells.get(date);
                            return entry && !entry.locked && !entry.approved ? [entry.id] : [];
                          });
                          const selectedCount = rowIds.filter((id) => selectedCells.has(id)).length;
                          return <tr key={employee.employeeCode} className="border-b last:border-0">
                            <th className="sticky left-0 z-10 bg-card px-3 py-2 text-left">
                              <div className="flex items-center gap-2">
                                {canEditGrid && <input type="checkbox"
                                  aria-label={`Select row for ${employee.employeeName || employee.employeeCode} in the current date view`}
                                  title="Select all editable cells in this row"
                                  disabled={busy || rowIds.length === 0}
                                  checked={rowIds.length > 0 && selectedCount === rowIds.length}
                                  ref={(input) => { if (input) input.indeterminate = selectedCount > 0 && selectedCount < rowIds.length; }}
                                  onChange={(event) => selectCells(rowIds, event.target.checked)} />}
                                <div>
                                  <span className="block font-medium">{employee.employeeName || employee.employeeCode}</span>
                                  <span className="block text-xs text-muted-foreground">{employee.employeeCode} · {employee.designation || employee.projectRole || 'Employee'}</span>
                                </div>
                              </div>
                            </th>
                            {visibleDates.map((date) => {
                              const entry = employee.cells.get(date);
                              const editable = !!entry && canEditGrid && !entry.locked && !entry.approved;
                              const shift = shiftTypes.find((item) => item.code === entry?.shift);
                              const shiftTime = shift?.startTime && shift.endTime
                                ? `${shift.startTime.slice(0, 5)}–${shift.endTime.slice(0, 5)}`
                                : null;
                              return <td key={date} className="border-l px-1 py-1 text-center">
                                {!entry ? <span className="text-muted-foreground">—</span> : editable ? <div className="flex min-w-24 items-center gap-1">
                                  <input aria-label={`Select ${employee.employeeCode} ${date}`} type="checkbox" checked={selectedCells.has(entry.id)}
                                    disabled={busy} onChange={(e) => selectCells([entry.id], e.target.checked)} />
                                  <NativeSelect aria-label={`Shift ${employee.employeeCode} ${date}`} className="h-8 min-w-20 px-1 text-xs"
                                    style={shift ? { backgroundColor: shift.color, color: '#fff' } : undefined}
                                    value={entry.shift ?? ''} disabled={busy} onChange={(e) => void saveCell(entry, e.target.value)}>
                                    <option value="">Unassigned</option>
                                    {entry.shift && !shift?.active && <option value={entry.shift} disabled>{shift?.name?.trim() || entry.shiftName?.trim() || entry.shift}</option>}
                                    {shiftTypes.filter((item) => item.active).map((item) => <option key={item.code} value={item.code}>{item.name?.trim() || item.code}</option>)}
                                  </NativeSelect>
                                </div> : <span className="inline-flex items-center gap-1 rounded px-2 py-1 text-xs" style={shift ? { backgroundColor: shift.color, color: '#fff' } : undefined}>
                                  {shift?.name?.trim() || entry.shiftName?.trim() || entry.shift || 'Unassigned'}{entry.locked || entry.approved ? ' · locked' : ''}
                                </span>}
                                {shiftTime && <span className="mt-0.5 block whitespace-nowrap text-xs text-muted-foreground">{shiftTime}</span>}
                              </td>;
                            })}
                          </tr>;
                        })}
                      </tbody>
                    </table>
                  </div>
                </>
              )}
            </CardContent>
          </Card>
        </div>
      )}

      {view === 'validation' && <Card>
        <CardHeader><CardTitle>Roster validation</CardTitle><CardDescription>Fix errors before submitting. You can submit a roster with warnings.</CardDescription></CardHeader>
        <CardContent>
          {!rosterId ? <EmptyState title="Select a roster version" /> : validation.length === 0 ? <EmptyState title="No validation results" /> : (
            <>
              <div className="mb-3 flex flex-wrap items-center justify-between gap-3">
                <p role="status" className="text-sm">
                  {validationIssues.length === 0 ? 'All roster entries verified.' :
                    `${validationErrors.length} blocking ${validationErrors.length === 1 ? 'error' : 'errors'} · ${validationWarnings.length} ${validationWarnings.length === 1 ? 'warning' : 'warnings'}`}
                </p>
                <div className="flex gap-2">
                  {validationIssues.length > 0 && <Button size="sm" variant="outline" onClick={() => setView('roster')}>Edit roster</Button>}
                  <Button size="sm" variant="outline" onClick={() => exportCsv('roster-validation.csv', validation)}><Download /> Export CSV</Button>
                </div>
              </div>
              {validationErrors.some((row) => row.result === 'UNASSIGNED') &&
                <p className="mb-3 text-sm text-muted-foreground">Assign a shift or a non-working code to each unassigned cell.</p>}
              <Table scrollLabel="Roster validation results"><THead><TR><TH>Employee ID</TH><TH>Employee</TH><TH>Date</TH><TH>Shift</TH><TH>Result</TH></TR></THead>
                <TBody>{(validationIssues.length ? validationIssues : validation).map((row) => (
                  <TR key={row.id}>
                    <TD>{row.employeeCode}</TD><TD>{row.employeeName ?? '—'}</TD><TD>{row.day}</TD>
                    <TD>{shiftTypes.find((shift) => shift.code === row.shift)?.name?.trim() || row.shift || '—'}</TD>
                    <TD><Badge tone={row.severity === 'WARNING' ? 'amber' : resultTone(row.result)}>
                      {row.severity === 'WARNING' && 'Warning · '}{row.result.replaceAll('_', ' ')}
                    </Badge></TD>
                  </TR>
                ))}</TBody>
              </Table>
            </>
          )}
        </CardContent>
      </Card>}

      {view === 'my-roster' && can('ATTENDANCE_SELF') && <div className="space-y-4">
        <Card><CardHeader><CardTitle>My published roster</CardTitle>
          <CardDescription>Published shifts from your ERP project assignments. Request a correction for approval; verified attendance remains separate.</CardDescription></CardHeader>
          <CardContent>{myEntries.length === 0 ? <EmptyState title="No published shifts found" /> : <Table scrollLabel="My published roster">
            <THead><TR><TH>Date</TH><TH>Project</TH><TH>Shift</TH><TH>Hours</TH><TH>Request</TH></TR></THead>
            <TBody>{myEntries.map((item) => <TR key={`${item.rosterId}-${item.entry.id}`}>
              <TD>{item.entry.day}</TD><TD>{item.projectName}</TD>
              <TD>{item.entry.shiftName?.trim() || item.entry.shift || '—'}</TD>
              <TD>{item.entry.startTime && item.entry.endTime ? `${item.entry.startTime}–${item.entry.endTime}` : '—'}</TD>
              <TD><Button size="sm" variant="outline" disabled={busy} onClick={() => void requestCorrection(item)}>Request correction</Button></TD>
            </TR>)}</TBody>
          </Table>}</CardContent>
        </Card>
        <Card><CardHeader><CardTitle>My roster requests</CardTitle></CardHeader>
          <CardContent>{myRequests.length === 0 ? <EmptyState title="No roster requests" /> : <Table scrollLabel="My roster requests">
            <THead><TR><TH>Submitted</TH><TH>Type</TH><TH>Shift</TH><TH>Reason</TH><TH>Status</TH></TR></THead>
            <TBody>{myRequests.map((request) => <TR key={request.id}><TD>{new Date(request.createdAt).toLocaleString()}</TD>
              <TD>{request.requestType}</TD><TD>{request.requestedShift || '—'}</TD><TD>{request.reason}</TD>
              <TD><Badge tone={request.status === 'APPROVED' ? 'green' : request.status === 'PENDING' ? 'amber' : 'red'}>{request.status}</Badge></TD>
            </TR>)}</TBody>
          </Table>}</CardContent>
        </Card>
      </div>}

      {view === 'attendance' && canViewAttendance && <Card>
        <CardHeader><CardTitle>Attendance reconciliation</CardTitle><CardDescription>Compares published roster shifts with existing ERP attendance sessions. This view does not edit attendance.</CardDescription></CardHeader>
        <CardContent>
          {!rosterId ? <EmptyState title="Select a roster version" /> : attendance.length === 0 ? <EmptyState title="No reconciliation rows" /> : (
            <>
              <div className="mb-3 flex justify-end"><Button size="sm" variant="outline" onClick={() => exportCsv('attendance-reconciliation.csv', attendance)}><Download /> Export CSV</Button></div>
              <Table scrollLabel="Attendance reconciliation"><THead><TR><TH>Employee ID</TH><TH>Employee</TH><TH>Date</TH><TH>Shift</TH><TH>Check in</TH><TH>Check out</TH><TH>Result</TH></TR></THead>
                <TBody>{attendance.map((row, i) => <TR key={`${row.employeeCode}-${row.day}-${i}`}><TD>{row.employeeCode}</TD><TD>{row.employeeName ?? '—'}</TD><TD>{row.day}</TD><TD>{row.shift}</TD><TD>{row.actualCheckIn ? new Date(row.actualCheckIn).toLocaleTimeString() : '—'}</TD><TD>{row.actualCheckOut ? new Date(row.actualCheckOut).toLocaleTimeString() : '—'}</TD><TD><Badge tone={resultTone(row.result)}>{row.result}</Badge></TD></TR>)}</TBody>
              </Table>
            </>
          )}
        </CardContent>
      </Card>}

      {view === 'shifts' && <div className="space-y-4">
        {canWrite && <Card>
          <CardHeader><CardTitle>Project shift coverage</CardTitle>
            <CardDescription>Minimum daily staffing and team-leader/skill requirements are used by automatic generation and validation.</CardDescription></CardHeader>
          <CardContent>
            <form className="mb-4 flex flex-wrap items-end gap-3" onSubmit={saveRequirement}>
              <label className="text-xs font-medium text-muted-foreground">Shift
                <NativeSelect className="mt-1 w-36" required value={requirementShift} onChange={(e) => setRequirementShift(e.target.value)}>
                  <option value="">Select shift</option>
                  {shiftTypes.filter((shift) => shift.active && shift.startTime).map((shift) => <option key={shift.code} value={shift.code}>{shift.code} · {shift.name}</option>)}
                </NativeSelect>
              </label>
              <label className="text-xs font-medium text-muted-foreground">Minimum staff
                <Input className="mt-1 w-28" type="number" min={0} max={500} value={requirementMin}
                  onChange={(e) => setRequirementMin(Number(e.target.value))} />
              </label>
              <label className="flex items-center gap-2 pb-2 text-sm"><input type="checkbox" checked={requirementLead}
                onChange={(e) => setRequirementLead(e.target.checked)} /> Team leader required</label>
              <label className="text-xs font-medium text-muted-foreground">Required skill
                <Input className="mt-1 w-40" maxLength={100} value={requirementSkill} onChange={(e) => setRequirementSkill(e.target.value)} />
              </label>
              <Button type="submit" disabled={!projectId || busy} loading={busy}>Save coverage rule</Button>
            </form>
            {requirements.length > 0 && <Table scrollLabel="Project shift coverage requirements">
              <THead><TR><TH>Shift</TH><TH>Minimum staff</TH><TH>Team leader</TH><TH>Required skill</TH></TR></THead>
              <TBody>{requirements.map((item) => <TR key={item.shiftCode}><TD>{item.shiftCode}</TD><TD>{item.minStaff}</TD>
                <TD>{item.requireTeamLeader ? 'Required' : 'Not required'}</TD><TD>{item.requiredSkill || '—'}</TD></TR>)}</TBody>
            </Table>}
          </CardContent>
        </Card>}
        {canWrite && <Card>
          <CardHeader>
            <CardTitle>Shift times and colors</CardTitle>
            <CardDescription>Changes apply to every roster using this shift code. Leave both times blank for a non-working shift. An end time before the start time ends the shift the next day.</CardDescription>
          </CardHeader>
          <CardContent><form className="flex flex-wrap items-end gap-3" onSubmit={saveShiftType}>
            <label className="text-xs font-medium text-muted-foreground">Shift type
              <NativeSelect className="mt-1 w-56" value={editingShift?.code ?? ''} disabled={busy}
                onChange={(e) => selectShiftType(shiftTypes.find((shift) => shift.code === e.target.value))}>
                <option value="">Add a shift type</option>
                {shiftTypes.map((shift) => <option key={shift.code} value={shift.code}>{shift.code} · {shift.name}</option>)}
              </NativeSelect>
            </label>
            <label className="text-xs font-medium text-muted-foreground">Code
              <Input className="mt-1 w-32" required maxLength={20} value={shiftCode}
                onChange={(e) => setShiftCode(e.target.value.toUpperCase())} />
            </label>
            <label className="text-xs font-medium text-muted-foreground">Name<Input className="mt-1 w-40" maxLength={100} value={shiftName} onChange={(e) => setShiftName(e.target.value)} /></label>
            <label className="text-xs font-medium text-muted-foreground">Block color<Input className="mt-1 h-10 w-16 p-1" type="color" value={shiftColor} onChange={(e) => setShiftColor(e.target.value)} /></label>
            <label className="text-xs font-medium text-muted-foreground">Required skill<Input className="mt-1 w-40" maxLength={100} value={shiftSkill} onChange={(e) => setShiftSkill(e.target.value)} /></label>
            <label className="text-xs font-medium text-muted-foreground">Start<Input className="mt-1 w-36" type="time" step="any" value={shiftStart} onChange={(e) => setShiftStart(e.target.value)} /></label>
            <label className="text-xs font-medium text-muted-foreground">End<Input className="mt-1 w-36" type="time" step="any" value={shiftEnd} onChange={(e) => setShiftEnd(e.target.value)} /></label>
            <Button type="submit" disabled={busy} loading={busy}>{editingShift ? 'Save changes' : 'Add shift type'}</Button>
            {editingShift && <Button type="button" variant="destructive" disabled={busy} onClick={() => void deleteShiftType()}>
              Delete code
            </Button>}
          </form></CardContent>
        </Card>}
        <Card>
          <CardHeader><CardTitle>Shift types</CardTitle><CardDescription>Codes available to roster imports.</CardDescription></CardHeader>
          <CardContent>{shiftTypes.length === 0 ? <EmptyState title="No shift types configured" /> : (
            <>
              <div className="mb-3 flex justify-end"><Button size="sm" variant="outline" onClick={() => exportCsv('shift-types.csv', shiftTypes)}><Download /> Export CSV</Button></div>
              <Table scrollLabel="Workforce shift types"><THead><TR><TH>Code</TH><TH>Name</TH><TH>Start</TH><TH>End</TH><TH>Color</TH><TH>Status</TH></TR></THead>
                <TBody>{shiftTypes.map((shift) => <TR key={shift.code}><TD>{shift.code}</TD><TD>{shift.name}</TD><TD>{shift.startTime ?? '—'}</TD><TD>{shift.endTime ?? '—'}</TD><TD><span className="inline-block size-4 rounded-full align-middle" style={{ backgroundColor: shift.color }} /> {shift.color}</TD><TD><Badge tone={shift.active ? 'green' : 'neutral'}>{shift.active ? 'Active' : 'Inactive'}</Badge></TD></TR>)}</TBody>
              </Table>
            </>
          )}</CardContent>
        </Card>
      </div>}
      {!projects.length && <Card><CardContent className="pt-6"><div className="flex items-center gap-2 text-sm text-muted-foreground"><CalendarClock className="size-4" />No active projects are available in your project scope.</div></CardContent></Card>}
    </div>
  );
}
