import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { createRoot } from 'react-dom/client';
import './style.css';

const pages = ['Roster', 'My Roster', 'Notifications', 'Coverage', 'Employees', 'Shifts', 'Requests', 'Leaves', 'Attendance', 'Settings', 'Audit'];
const localDateString = (date = new Date()) => `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}`;
const currentMonth = () => localDateString().slice(0, 7);
const monthBounds = (month) => {
  const [year, value] = month.split('-').map(Number);
  const lastDay = new Date(Date.UTC(year, value, 0)).getUTCDate();
  return { start: `${month}-01`, end: `${month}-${String(lastDay).padStart(2, '0')}` };
};
const dayKey = (date) => new Date(`${date}T00:00:00Z`).toLocaleDateString(undefined, { weekday: 'short', timeZone: 'UTC' });

function App() {
  const [projects, setProjects] = useState([]);
  const [projectId, setProjectId] = useState('');
  const [rosters, setRosters] = useState([]);
  const [rosterId, setRosterId] = useState('');
  const [roster, setRoster] = useState(null);
  const [entries, setEntries] = useState([]);
  const [employees, setEmployees] = useState([]);
  const [shifts, setShifts] = useState([]);
  const [page, setPage] = useState('Roster');
  const [records, setRecords] = useState([]);
  const [validation, setValidation] = useState(null);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [token, setToken] = useState('');
  const [month, setMonth] = useState(currentMonth());
  const [rosterName, setRosterName] = useState('');
  const [startDate, setStartDate] = useState(monthBounds(currentMonth()).start);
  const [endDate, setEndDate] = useState(monthBounds(currentMonth()).end);
  const [timezone, setTimezone] = useState('Asia/Kolkata');
  const [creationMethod, setCreationMethod] = useState('MANUAL');
  const [sourceRosterId, setSourceRosterId] = useState('');
  const [templateId, setTemplateId] = useState('');
  const [templates, setTemplates] = useState([]);
  const [view, setView] = useState('monthly');
  const [focusDate, setFocusDate] = useState(localDateString());
  const [search, setSearch] = useState('');
  const [selectedCells, setSelectedCells] = useState([]);
  const [shiftCode, setShiftCode] = useState('');
  const [copiedShift, setCopiedShift] = useState('');
  const [undoStack, setUndoStack] = useState([]);
  const [redoStack, setRedoStack] = useState([]);
  const [isDragging, setIsDragging] = useState(false);
  const [fullScreen, setFullScreen] = useState(false);
  const [configuration, setConfiguration] = useState(null);
  const [requirements, setRequirements] = useState([]);
  const [importFile, setImportFile] = useState(null);
  const [dirty, setDirty] = useState(false);
  const dragStart = useRef(null);
  const dragged = useRef(false);

  const api = useCallback(async (path, body, method) => {
    const options = { method: method || (body === undefined ? 'GET' : 'POST'), headers: {} };
    if (body instanceof FormData) {
      options.body = body;
    } else if (body !== undefined) {
      options.headers['Content-Type'] = 'application/json';
      options.headers['X-XSRF-TOKEN'] = token;
      options.body = JSON.stringify(body);
    }
    if (options.method !== 'GET' && options.method !== 'HEAD') options.headers['X-XSRF-TOKEN'] = token;
    const response = await fetch(`/api/${path}`, options);
    const text = await response.text();
    let result = null;
    if (text) {
      try { result = JSON.parse(text); } catch { result = text; }
    }
    if (!response.ok) {
      const message = result?.message || result?.detail || (typeof result === 'string' ? result : response.statusText);
      throw new Error(message || `Request failed (${response.status})`);
    }
    return result;
  }, [token]);

  const run = async (action) => {
    setError('');
    setNotice('');
    try { await action(); } catch (e) { setError(e.message); }
  };

  const loadProjects = useCallback(async () => {
    const data = await api('projects');
    setProjects(data);
    if (!projectId && data.length) setProjectId(String(data[0].id));
  }, [api, projectId]);

  const loadRosterData = useCallback(async (id) => {
    if (!id) {
      setRoster(null); setEntries([]); setValidation(null); setSelectedCells([]);
      return;
    }
    const [details, cells] = await Promise.all([api(`rosters/${id}`), api(`rosters/${id}/entries`)]);
    setRoster(details);
    setEntries(cells);
    setValidation(null);
    setSelectedCells([]);
    setDirty(false);
  }, [api]);

  const loadProjectData = useCallback(async (id) => {
    if (!id) { setRosters([]); setEmployees([]); setTemplates([]); return; }
    const [rosterRows, templateRows] = await Promise.all([
      api(`rosters?projectId=${id}`), api(`templates?projectId=${id}`)
    ]);
    setRosters(rosterRows);
    setTemplates(templateRows);
  }, [api]);

  useEffect(() => {
    run(async () => {
      const csrf = await api('csrf');
      setToken(csrf.token);
      const availableProjects = await api('projects');
      setProjects(availableProjects);
      if (availableProjects.length) setProjectId(String(availableProjects[0].id));
      setShifts(await api('shifts'));
    });
  }, []);

  useEffect(() => {
    if (projectId) run(async () => {
      await loadProjectData(projectId);
      setRosterId('');
      setRoster(null);
      setEntries([]);
    });
  }, [projectId]);

  useEffect(() => {
    if (rosterId) run(() => loadRosterData(rosterId));
    else { setRoster(null); setEntries([]); setValidation(null); }
  }, [rosterId]);

  useEffect(() => {
    if (page === 'Employees' && projectId) run(async () => setEmployees(await api(`employees?projectId=${projectId}`)));
  }, [page, projectId, api]);

  useEffect(() => {
    if (page === 'Settings') run(async () => setConfiguration(await api('settings/roster')));
    if (page === 'Coverage' && projectId) run(async () => setRequirements(await api(`projects/${projectId}/requirements`)));
    if (page === 'My Roster') run(async () => setRecords(await api('my/roster')));
    if (page === 'Notifications') run(async () => setRecords(await api('notifications')));
    if (page === 'Requests') run(async () => setRecords(await api(`requests${rosterId ? `?rosterId=${rosterId}` : ''}`)));
    if (page === 'Leaves') run(async () => setRecords(await api(`leaves${projectId ? `?projectId=${projectId}` : ''}`)));
    if (page === 'Audit') run(async () => setRecords(await api(`audit${projectId ? `?projectId=${projectId}` : ''}`)));
    if (page === 'Attendance' && rosterId) run(async () => setRecords(await api(`rosters/${rosterId}/attendance`)));
  }, [page, projectId, rosterId, api]);

  const dates = useMemo(() => {
    if (!roster) return [];
    const all = [];
    for (let date = new Date(`${roster.startDate}T00:00:00Z`), end = new Date(`${roster.endDate}T00:00:00Z`);
      date <= end; date.setUTCDate(date.getUTCDate() + 1)) all.push(date.toISOString().slice(0, 10));
    let from = roster.startDate; let to = roster.endDate;
    if (view === 'daily') from = to = focusDate;
    if (view === 'weekly') {
      const focus = new Date(`${focusDate}T00:00:00Z`);
      const mondayOffset = (focus.getUTCDay() + 6) % 7;
      focus.setUTCDate(focus.getUTCDate() - mondayOffset);
      from = focus.toISOString().slice(0, 10);
      focus.setUTCDate(focus.getUTCDate() + 6);
      to = focus.toISOString().slice(0, 10);
    }
    if (view === 'monthly') {
      from = `${focusDate.slice(0, 7)}-01`;
      to = monthBounds(focusDate.slice(0, 7)).end;
    }
    return all.filter((date) => date >= from && date <= to);
  }, [roster, view, focusDate]);

  const employeesInGrid = useMemo(() => {
    const grouped = new Map();
    entries.forEach((entry) => {
      if (!grouped.has(entry.employeeId)) grouped.set(entry.employeeId, {
        id: entry.employeeId, name: entry.employeeName || '(Unknown employee)',
        designation: entry.designation || '', role: entry.projectRole || '', cells: {}
      });
      grouped.get(entry.employeeId).cells[entry.day] = entry;
    });
    const normalized = [...grouped.values()].sort((a, b) => a.name.localeCompare(b.name));
    return normalized.filter((employee) => `${employee.name} ${employee.id} ${employee.designation} ${employee.role}`
      .toLowerCase().includes(search.toLowerCase()));
  }, [entries, search]);

  const applySelection = async (ids, code, saveUndo = true) => {
    if (!rosterId || !ids.length) return;
    const selected = ids.map((id) => entries.find((entry) => entry.id === id)).filter(Boolean);
    if (!selected.length) return;
    const unique = [...new Map(selected.map((entry) => [entry.id, entry])).values()];
    const changes = unique.map((entry) => ({ entryId: entry.id, expectedVersion: entry.version, shift: code || null }));
    if (saveUndo) {
      setUndoStack((history) => [...history.slice(-49), {
        before: unique.map((entry) => ({ entryId: entry.id, shift: entry.shift })),
        after: unique.map((entry) => ({ entryId: entry.id, shift: code || null }))
      }]);
      setRedoStack([]);
    }
    setDirty(true);
    try {
      await api(`rosters/${rosterId}/cells/bulk`, { cells: changes, reason: 'Interactive roster editor' }, 'PUT');
    } catch (e) {
      setDirty(false);
      throw e;
    }
    await loadRosterData(rosterId);
    setNotice(`Saved ${unique.length} roster cell${unique.length === 1 ? '' : 's'}.`);
  };

  const applyHistory = async (history, direction) => {
    if (!history.length || !rosterId) return;
    const item = history[history.length - 1];
    const values = direction === 'undo' ? item.before : item.after;
    const cells = values.map((value) => entries.find((entry) => entry.id === value.entryId)).filter(Boolean);
    if (!cells.length) return;
    setDirty(true);
    await api(`rosters/${rosterId}/cells/bulk`, {
      cells: cells.map((entry) => ({
        entryId: entry.id, expectedVersion: entry.version,
        shift: values.find((value) => value.entryId === entry.id)?.shift || null
      })),
      reason: `Editor ${direction}`
    }, 'PUT');
    if (direction === 'undo') {
      setUndoStack((items) => items.slice(0, -1));
      setRedoStack((items) => [...items, item]);
    } else {
      setRedoStack((items) => items.slice(0, -1));
      setUndoStack((items) => [...items, item]);
    }
    await loadRosterData(rosterId);
  };

  const undo = () => run(() => applyHistory(undoStack, 'undo'));
  const redo = () => run(() => applyHistory(redoStack, 'redo'));

  useEffect(() => {
    const keyboard = (event) => {
      if (!rosterId || !event.ctrlKey) return;
      if (event.key.toLowerCase() === 'c' && selectedCells.length) {
        event.preventDefault();
        const entry = entries.find((item) => item.id === selectedCells[0]);
        setCopiedShift(entry?.shift || '');
      } else if (event.key.toLowerCase() === 'v' && selectedCells.length) {
        event.preventDefault();
        run(() => applySelection(selectedCells, copiedShift));
      } else if (event.key.toLowerCase() === 'z') {
        event.preventDefault(); undo();
      } else if (event.key.toLowerCase() === 'y') {
        event.preventDefault(); redo();
      }
    };
    window.addEventListener('keydown', keyboard);
    return () => window.removeEventListener('keydown', keyboard);
  }, [rosterId, selectedCells, copiedShift, entries, undoStack, redoStack]);

  const updateProject = (next) => {
    if (dirty && !window.confirm('There are unsaved changes. Switch projects and discard them?')) return;
    setProjectId(next);
  };

  const createRoster = (event) => {
    event.preventDefault();
    run(async () => {
      const created = await api('rosters', {
        projectId: Number(projectId), name: rosterName || `Roster ${month}`,
        startDate, endDate, timezone, creationMethod,
        sourceRosterId: sourceRosterId ? Number(sourceRosterId) : null,
        templateId: templateId ? Number(templateId) : null
      });
      await loadProjectData(projectId);
      setRosterId(String(created.id));
      setPage('Roster');
      setNotice('Roster draft created and project employees populated.');
    });
  };

  const importRoster = (event) => {
    event.preventDefault();
    if (!importFile) return;
    run(async () => {
      const form = new FormData();
      form.append('projectId', projectId);
      form.append('name', rosterName || `Imported roster ${month}`);
      form.append('startDate', startDate);
      form.append('endDate', endDate);
      form.append('timezone', timezone);
      form.append('file', importFile);
      const result = await api('import', form);
      await loadProjectData(projectId);
      setRosterId(String(result.roster.id));
      setValidation(result.validation);
      setPage('Roster');
      setNotice(`${result.importedRows} imported assignments. Review validation before submitting.`);
    });
  };

  const runValidation = () => run(async () => setValidation(await api(`rosters/${rosterId}/validate`)));
  const statusAction = (action, reason) => run(async () => {
    await api(`rosters/${rosterId}/${action}`, { reason: reason || `Roster ${action}` });
    await loadRosterData(rosterId);
    await loadProjectData(projectId);
  });

  const selectCell = (entry, event) => {
    if (event.ctrlKey || event.metaKey) {
      setSelectedCells((selected) => selected.includes(entry.id)
        ? selected.filter((id) => id !== entry.id) : [...selected, entry.id]);
    } else if (event.shiftKey && selectedCells.length) {
      setSelectedCells((selected) => [...new Set([...selected, entry.id])]);
    } else {
      setSelectedCells([entry.id]);
    }
  };

  const updateMonth = (value) => {
    setMonth(value);
    const bounds = monthBounds(value);
    setStartDate(bounds.start);
    setEndDate(bounds.end);
  };

  const handleCreateProject = (event) => {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    run(async () => {
      const created = await api('projects', { name: form.get('name'), timezone: form.get('timezone') });
      setProjects(await api('projects'));
      setProjectId(String(created.id));
    });
  };

  const handleEmployee = (event) => {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    run(async () => {
      await api('employees', {
        id: form.get('id'), name: form.get('name'), email: form.get('email'),
        designation: form.get('designation'), projectRole: form.get('projectRole'),
        active: form.get('active') === 'on', skills: form.get('skills').split(',').map((skill) => skill.trim()).filter(Boolean),
        username: form.get('username') || null, password: form.get('password') || null
      });
      await loadProjectData(projectId);
      setEmployees(await api(`employees?projectId=${projectId}`));
    });
  };

  const handleShift = (event) => {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    run(async () => {
      await api('shifts', {
        code: form.get('code'), name: form.get('name'), startTime: form.get('startTime') || null,
        endTime: form.get('endTime') || null, color: form.get('color'), requiredSkill: form.get('requiredSkill') || null,
        active: form.get('active') === 'on', custom: form.get('custom') === 'on'
      });
      setShifts(await api('shifts'));
    });
  };

  const handleAttendance = (event) => {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    run(async () => {
      await api('attendance', {
        employeeId: form.get('employeeId'), day: form.get('day'),
        checkIn: form.get('checkIn') || null, checkOut: form.get('checkOut') || null
      });
      if (rosterId) setRecords(await api(`rosters/${rosterId}/attendance`));
    });
  };

  const handleConfiguration = (event) => {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    run(async () => {
      const saved = await api('settings/roster', {
        defaultTimezone: form.get('defaultTimezone'), maxConsecutiveDays: Number(form.get('maxConsecutiveDays')),
        maxWeeklyHours: Number(form.get('maxWeeklyHours')), minRestHours: Number(form.get('minRestHours')),
        approvalRequired: form.get('approvalRequired') === 'on', autoSaveSeconds: Number(form.get('autoSaveSeconds')),
        notificationsEnabled: form.get('notificationsEnabled') === 'on',
        nightRotationEnabled: form.get('nightRotationEnabled') === 'on'
      }, 'PUT');
      setConfiguration(saved);
      setNotice('Roster settings saved.');
    });
  };

  const handleRequirement = (event) => {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    run(async () => {
      await api(`projects/${projectId}/requirements`, {
        shiftCode: form.get('shiftCode'), minStaff: Number(form.get('minStaff')),
        requireTeamLeader: form.get('requireTeamLeader') === 'on', requiredSkill: form.get('requiredSkill') || null
      });
      setRequirements(await api(`projects/${projectId}/requirements`));
      event.currentTarget.reset();
    });
  };

  const performGenerate = () => run(async () => {
    const result = await api(`rosters/${rosterId}/generate`);
    setValidation(result.validation);
    await loadRosterData(rosterId);
    setNotice(`Automatic planner assigned ${result.assigned} shifts. Review shortages and warnings.`);
  });

  const swapSelected = () => run(async () => {
    if (selectedCells.length !== 2) throw new Error('Select exactly two shift cells to swap.');
    const [first, second] = selectedCells.map((id) => entries.find((entry) => entry.id === id));
    if (!first || !second) return;
    setDirty(true);
    await api(`rosters/${rosterId}/cells/swap`, {
      firstEntryId: first.id, firstExpectedVersion: first.version,
      secondEntryId: second.id, secondExpectedVersion: second.version,
      reason: 'Planner shift swap'
    }, 'PUT');
    await loadRosterData(rosterId);
  });

  const recordsForPage = page === 'Employees' ? employees : records;
  const readOnly = !roster || !['DRAFT', 'REJECTED'].includes(roster.status);
  const renderRecords = (rows) => rows.length ? (
    <div className="table"><table><thead><tr>{Object.keys(rows[0]).map((key) => <th key={key}>{key}</th>)}</tr></thead>
      <tbody>{rows.map((row, i) => <tr key={row.id || `${i}`}>{Object.values(row).map((value, j) =>
        <td key={j}>{typeof value === 'object' && value !== null ? JSON.stringify(value) : String(value ?? '—')}</td>)}</tr>)}</tbody>
    </table></div>
  ) : <p className="muted">No records to display.</p>;

  return (
    <main className={fullScreen ? 'fullscreen' : ''} onMouseUp={() => { setIsDragging(false); dragStart.current = null; }}>
      <aside>
        <h2>WORKFORCE<span>Intelligence</span></h2>
        <nav>{pages.map((item) => <button className={page === item ? 'active' : ''} onClick={() => setPage(item)} key={item}>{item}</button>)}</nav>
      </aside>
      <article>
        <header>
          <div><small>OPERATIONS / WORKFORCE</small><h1>{page}</h1></div>
          <label className="project-picker">Project
            <select value={projectId} onChange={(event) => updateProject(event.target.value)}>
              <option value="">Select project</option>
              {projects.map((item) => <option key={item.id} value={item.id}>{item.name}</option>)}
            </select>
          </label>
        </header>
        {error && <div className="alert error" role="alert">{error}</div>}
        {notice && <div className="alert success">{notice}</div>}

        {page === 'Roster' && (
          <>
            <section>
              <h3>Create roster</h3>
              <form onSubmit={createRoster}>
                <label>Roster name<input value={rosterName} onChange={(e) => setRosterName(e.target.value)} placeholder={`Roster ${month}`} required /></label>
                <label>Roster month<input type="month" value={month} onChange={(e) => updateMonth(e.target.value)} /></label>
                <label>Start date<input type="date" value={startDate} onChange={(e) => setStartDate(e.target.value)} required /></label>
                <label>End date<input type="date" value={endDate} onChange={(e) => setEndDate(e.target.value)} required /></label>
                <label>Reporting timezone<input value={timezone} onChange={(e) => setTimezone(e.target.value)} required /></label>
                <label>Creation method<select value={creationMethod} onChange={(e) => setCreationMethod(e.target.value)}>
                  {['MANUAL', 'BLANK', 'DUPLICATE', 'RECURRING', 'TEMPLATE', 'AUTO'].map((method) => <option key={method}>{method}</option>)}
                </select></label>
                {['DUPLICATE', 'RECURRING'].includes(creationMethod) && <label>Previous roster
                  <select value={sourceRosterId} onChange={(e) => setSourceRosterId(e.target.value)} required>
                    <option value="">Select roster</option>{rosters.map((item) => <option key={item.id} value={item.id}>{item.name} · {item.period}</option>)}
                  </select></label>}
                {creationMethod === 'TEMPLATE' && <label>Template
                  <select value={templateId} onChange={(e) => setTemplateId(e.target.value)} required>
                    <option value="">Select template</option>{templates.map((item) => <option key={item.id} value={item.id}>{item.name}</option>)}
                  </select></label>}
                <button disabled={!projectId}>Create roster</button>
              </form>
              <details className="import-box"><summary>Import CSV / Excel roster</summary>
                <p>Columns: <code>employee_id,date,shift</code>. Imported rows are validated before submission.</p>
                <form onSubmit={importRoster}>
                  <label>CSV / Excel file<input type="file" accept=".csv,.xlsx,.xls" onChange={(e) => setImportFile(e.target.files[0])} required /></label>
                  <button disabled={!projectId || !importFile}>Import and validate</button>
                </form>
                <a href="/sample.csv" download>Download sample template</a>
              </details>
            </section>
            <section>
              <div className="section-title"><h3>Project rosters</h3>
                <select value={rosterId} onChange={(e) => setRosterId(e.target.value)}>
                  <option value="">Select roster draft or published version</option>
                  {rosters.map((item) => <option key={item.id} value={item.id}>{item.name} · {item.period} · r{item.revision} · {item.status}</option>)}
                </select>
              </div>
              {roster && <div className="roster-toolbar">
                <span className={`status ${roster.status.toLowerCase()}`}>{roster.status}</span>
                <button onClick={runValidation}>Validate</button>
                <button onClick={performGenerate} disabled={readOnly}>Generate</button>
                <button onClick={() => statusAction('submit')} disabled={roster.status !== 'DRAFT'}>Submit for approval</button>
                <button onClick={() => statusAction('approve', window.prompt('Approval reason') || '')} disabled={roster.status !== 'SUBMITTED'}>Approve</button>
                <button onClick={() => statusAction('reject', window.prompt('Rejection reason') || '')} disabled={roster.status !== 'SUBMITTED'}>Reject</button>
                <button onClick={() => statusAction('publish', window.prompt('Publication reason') || '')}
                  disabled={!['APPROVED', 'DRAFT'].includes(roster.status)}>Publish</button>
                <button onClick={() => run(async () => {
                  const name = window.prompt('Template name');
                  if (name) { await api(`rosters/${rosterId}/template`, { name }); setTemplates(await api(`templates?projectId=${projectId}`)); }
                })} disabled={readOnly}>Save template</button>
                <button onClick={() => run(async () => {
                  const report = await api(`rosters/${rosterId}/report`);
                  setRecords([report]); setPage('Coverage');
                })}>Report</button>
                <button onClick={() => window.open(`/api/rosters/${rosterId}/export?format=csv`, '_blank')}>CSV</button>
                <button onClick={() => window.open(`/api/rosters/${rosterId}/export?format=xlsx`, '_blank')}>Excel</button>
                <button onClick={() => window.open(`/api/rosters/${rosterId}/export?format=pdf`, '_blank')}>PDF</button>
                <button onClick={() => setFullScreen(!fullScreen)}>{fullScreen ? 'Exit full screen' : 'Full screen'}</button>
              </div>}
              {roster && <>
                <div className="grid-controls">
                  <label>View<select value={view} onChange={(e) => setView(e.target.value)}>
                    <option value="daily">Daily</option><option value="weekly">Weekly</option>
                    <option value="monthly">Monthly</option><option value="annual">Annual</option>
                  </select></label>
                  <label>Focus date<input type="date" value={focusDate} onChange={(e) => setFocusDate(e.target.value)} /></label>
                  <label>Find employee<input value={search} onChange={(e) => setSearch(e.target.value)} placeholder="Name, ID, role" /></label>
                  <button disabled={!undoStack.length} onClick={undo} title="Ctrl+Z">Undo</button>
                  <button disabled={!redoStack.length} onClick={redo} title="Ctrl+Y">Redo</button>
                  <button disabled={!selectedCells.length} onClick={() => {
                    const entry = entries.find((item) => item.id === selectedCells[0]); setCopiedShift(entry?.shift || '');
                  }}>Copy</button>
                  <button disabled={!selectedCells.length} onClick={() => run(() => applySelection(selectedCells, copiedShift))}>Paste</button>
                  <label>Bulk shift<select value={shiftCode} onChange={(e) => setShiftCode(e.target.value)}>
                    <option value="">Choose shift</option>{shifts.filter((shift) => shift.active).map((shift) =>
                      <option key={shift.code} value={shift.code}>{shift.code} · {shift.name}</option>)}
                  </select></label>
                  <button disabled={!selectedCells.length || !shiftCode || readOnly}
                    onClick={() => run(() => applySelection(selectedCells, shiftCode))}>Assign selected</button>
                  <button disabled={selectedCells.length !== 2 || readOnly} onClick={swapSelected}>Swap selected</button>
                  <button disabled={!selectedCells.length || !shiftCode || readOnly}
                    onClick={() => run(() => applySelection(selectedCells, shiftCode))}>Fill selection</button>
                  <button disabled={!selectedCells.length || readOnly} onClick={() => run(() => applySelection(selectedCells, null))}>Clear selected</button>
                </div>
                {dirty && <span className="autosave">Saved to server · draft version {roster.lockVersion}</span>}
                <div className="roster-grid-wrap">
                  <table className="roster-grid">
                    <thead><tr><th className="employee-frozen employee-heading">Employee</th><th className="id-frozen">ID / role</th>
                      {dates.map((date) => <th className="date-heading" key={date}>{date.slice(8)}<small>{dayKey(date)}</small></th>)}
                    </tr></thead>
                    <tbody>{employeesInGrid.map((employee) => <tr key={employee.id}>
                      <td className="employee-frozen employee-cell"><strong>{employee.name}</strong><small>{employee.designation}</small></td>
                      <td className="id-frozen id-cell">{employee.id}<small>{employee.role}</small></td>
                      {dates.map((date) => {
                        const entry = employee.cells[date];
                        if (!entry) return <td key={`${employee.id}-${date}`} className="empty-cell">—</td>;
                        const selected = selectedCells.includes(entry.id);
                        return <td key={entry.id} className={`shift-cell ${selected ? 'selected' : ''} ${entry.locked || entry.approved ? 'locked' : ''}`}
                          style={{ '--shift-color': entry.color || '#dbeafe' }}
                          onMouseDown={(event) => { setIsDragging(true); dragged.current = false; dragStart.current = entry.id; selectCell(entry, event); }}
                          onMouseEnter={() => { if (isDragging && dragStart.current) { dragged.current = true; setSelectedCells((ids) => ids.includes(entry.id) ? ids : [...ids, entry.id]); } }}
                          onDragOver={(event) => event.preventDefault()}
                          onDrop={(event) => {
                            event.preventDefault();
                            const code = event.dataTransfer.getData('text/plain');
                            if (code && !readOnly) run(() => applySelection([entry.id], code));
                          }}
                          onClick={(event) => {
                            if (readOnly || entry.locked || entry.approved || dragged.current) return;
                            if (!event.ctrlKey && !event.metaKey && selectedCells.length <= 1) {
                              const chosen = window.prompt(`Shift for ${employee.name} on ${date} (code, blank to clear)`, entry.shift || '');
                              if (chosen !== null) run(() => applySelection([entry.id], chosen.trim().toUpperCase() || null));
                            }
                          }}
                          title={`${employee.name} · ${date} · ${entry.shiftName || 'Unassigned'}${entry.locked ? ' · locked' : ''}`}>
                          <span draggable={Boolean(entry.shift) && !readOnly}
                            onDragStart={(event) => { event.stopPropagation(); event.dataTransfer.setData('text/plain', entry.shift); }}
                            title={entry.shift ? 'Drag shift to another date cell' : ''}>{entry.shift || '＋'}</span>
                          {entry.locked && <small>LOCK</small>}
                        </td>;
                      })}
                    </tr>)}</tbody>
                  </table>
                </div>
                <p className="shortcut-help">Ctrl/⌘-click or drag to select · click a cell to edit · Ctrl+C / Ctrl+V · Ctrl+Z / Ctrl+Y · shift codes: {shifts.filter((s) => s.active).map((s) => s.code).join(', ')}</p>
              </>}
              {validation && <div className={`validation-summary ${validation.errors ? 'has-errors' : 'valid'}`}>
                <strong>{validation.errors} errors · {validation.warnings} warnings · {validation.information} info</strong>
                <ul>{validation.messages.map((item, index) => <li key={`${item.code}-${index}`} className={item.severity.toLowerCase()}>
                  <b>{item.severity} · {item.code}</b> {item.message}{item.employeeId ? ` · ${item.employeeId}` : ''}{item.day ? ` · ${item.day}` : ''}
                </li>)}</ul>
              </div>}
            </section>
          </>
        )}

        {page === 'Coverage' && <section>
          <h3>Shift coverage requirements</h3>
          <form onSubmit={handleRequirement}>
            <label>Shift<select name="shiftCode" required>{shifts.filter((s) => s.active).map((s) => <option key={s.code} value={s.code}>{s.code} · {s.name}</option>)}</select></label>
            <label>Minimum employees<input name="minStaff" type="number" min="0" max="500" required /></label>
            <label>Required skill<input name="requiredSkill" /></label>
            <label className="check"><input name="requireTeamLeader" type="checkbox" /> Team leader required</label>
            <button disabled={!projectId}>Save requirement</button>
          </form>
          {renderRecords(requirements)}
        </section>}

        {page === 'Employees' && <>
          <section><h3>Employee directory</h3>{renderRecords(recordsForPage)}</section>
          <section><h3>Create or update employee</h3>
            <form onSubmit={handleEmployee}>
              <label>Employee ID<input name="id" required /></label><label>Name<input name="name" required /></label>
              <label>Email<input name="email" type="email" required /></label><label>Designation<input name="designation" /></label>
              <label>Project role<input name="projectRole" defaultValue="MEMBER" /></label>
              <label>Skills (comma-separated)<input name="skills" /></label><label>Login username<input name="username" /></label>
              <label>Initial password (12+ chars)<input name="password" type="password" minLength="12" /></label>
              <label className="check"><input name="active" type="checkbox" defaultChecked /> Active</label><button>Save employee</button>
            </form>
          </section>
          <section><h3>Assign employee to selected project</h3><form onSubmit={(event) => {
            event.preventDefault(); const data = new FormData(event.currentTarget);
            run(async () => {
              await api(`projects/${projectId}/employees/${encodeURIComponent(data.get('employeeId'))}`, {
                startDate: data.get('startDate') || null, endDate: data.get('endDate') || null
              });
              await loadProjectData(projectId);
            });
          }}>
            <label>Employee ID<input name="employeeId" required /></label><label>Start date<input name="startDate" type="date" /></label>
            <label>End date<input name="endDate" type="date" /></label><button disabled={!projectId}>Assign</button>
          </form></section>
          <section><h3>Create project</h3><form onSubmit={handleCreateProject}>
            <label>Project name<input name="name" required /></label><label>Reporting timezone<input name="timezone" defaultValue="Asia/Kolkata" /></label>
            <button>Create project</button>
          </form></section>
        </>}

        {page === 'Shifts' && <>
          <section><h3>Shift codes</h3>{renderRecords(shifts)}</section>
          <section><h3>Create or update shift</h3><form onSubmit={handleShift}>
            <label>Code<input name="code" required /></label><label>Name<input name="name" required /></label>
            <label>Start time<input name="startTime" type="time" /></label><label>End time<input name="endTime" type="time" /></label>
            <label>Color<input name="color" type="color" defaultValue="#64748b" required /></label>
            <label>Required skill<input name="requiredSkill" /></label>
            <label className="check"><input name="custom" type="checkbox" /> Custom shift</label>
            <label className="check"><input name="active" type="checkbox" defaultChecked /> Active</label><button>Save shift</button>
          </form></section>
        </>}

        {page === 'My Roster' && <section><h3>My published shifts</h3>{renderRecords(records)}
          <form onSubmit={(event) => {
            event.preventDefault(); const data = new FormData(event.currentTarget);
            run(async () => {
              await api(`rosters/${data.get('rosterId')}/requests`, {
                requestType: data.get('requestType'), reason: data.get('reason'),
                entryId: data.get('entryId') ? Number(data.get('entryId')) : null,
                requestedDate: data.get('requestedDate') || null,
                requestedShift: data.get('requestedShift') || null,
                targetEmployeeId: data.get('targetEmployeeId') || null
              });
              setNotice('Request submitted for approval.');
            });
          }}>
            <label>Roster<select name="rosterId" required>{[...new Map(records.map((row) => [row.rosterId, row])).values()].map((row) =>
              <option key={row.rosterId} value={row.rosterId}>Roster #{row.rosterId}</option>)}</select></label>
            <label>Request type<select name="requestType"><option>SWAP</option><option>AVAILABILITY</option><option>CORRECTION</option></select></label>
            <label>Entry ID<input name="entryId" type="number" /></label><label>Target employee ID<input name="targetEmployeeId" /></label>
            <label>Requested date<input name="requestedDate" type="date" /></label><label>Requested shift<input name="requestedShift" /></label>
            <label>Reason<input name="reason" required /></label><button>Submit roster request</button>
          </form>
          <form onSubmit={(event) => {
            event.preventDefault(); const data = new FormData(event.currentTarget);
            run(async () => {
              await api('leaves', { employeeId: data.get('employeeId'), startDate: data.get('startDate'),
                endDate: data.get('endDate'), leaveType: data.get('leaveType'), reason: data.get('reason') });
              setNotice('Leave request submitted.');
            });
          }}>
            <label>Employee ID<input name="employeeId" required /></label><label>Leave type<select name="leaveType"><option>PLANNED</option><option>SICK</option><option>HOLIDAY</option><option>OTHER</option></select></label>
            <label>From<input name="startDate" type="date" required /></label><label>To<input name="endDate" type="date" required /></label>
            <label>Reason<input name="reason" required /></label><button>Request leave</button>
          </form>
          <form onSubmit={(event) => {
            event.preventDefault(); const data = new FormData(event.currentTarget);
            run(async () => {
              const employeeId = data.get('employeeId');
              await api(`employees/${encodeURIComponent(employeeId)}/availability`, {
                employeeId, dayOfWeek: Number(data.get('dayOfWeek')), available: data.get('available') === 'on',
                availableFrom: data.get('availableFrom') || null, availableUntil: data.get('availableUntil') || null,
                preferredShift: data.get('preferredShift') || null
              }, 'PUT');
              setNotice('Availability preference saved.');
            });
          }}>
            <label>Employee ID<input name="employeeId" required /></label>
            <label>Weekday<select name="dayOfWeek"><option value="1">Monday</option><option value="2">Tuesday</option><option value="3">Wednesday</option>
              <option value="4">Thursday</option><option value="5">Friday</option><option value="6">Saturday</option><option value="7">Sunday</option></select></label>
            <label>Available from<input name="availableFrom" type="time" /></label><label>Available until<input name="availableUntil" type="time" /></label>
            <label>Preferred shift<select name="preferredShift"><option value="">No preference</option>{shifts.filter((s) => s.active).map((s) =>
              <option key={s.code} value={s.code}>{s.code} · {s.name}</option>)}</select></label>
            <label className="check"><input name="available" type="checkbox" defaultChecked /> Available</label><button>Save availability</button>
          </form>
        </section>}

        {page === 'Requests' && <section><h3>Roster requests</h3>{renderRecords(records)}
          {records.filter((row) => row.status === 'PENDING').map((request) => <div className="request-actions" key={request.id}>
            <span>Request #{request.id} · {request.requestType} · {request.employeeId}</span>
            <button onClick={() => run(async () => {
              await api(`requests/${request.id}/approve`, { reason: window.prompt('Approval reason') || 'Approved' });
              setRecords(await api(`requests?rosterId=${rosterId || request.rosterId}`));
            })}>Approve</button>
            <button className="danger" onClick={() => run(async () => {
              await api(`requests/${request.id}/reject`, { reason: window.prompt('Rejection reason') || 'Rejected' });
              setRecords(await api(`requests?rosterId=${rosterId || request.rosterId}`));
            })}>Reject</button>
          </div>)}
        </section>}

        {page === 'Notifications' && <section><h3>Roster notifications</h3>{records.map((item) =>
          <div className={`request-actions ${item.read ? 'muted' : ''}`} key={item.id}>
            <span>{item.message}<small>{item.createdAt}</small></span>
            {!item.read && <button onClick={() => run(async () => {
              await api(`notifications/${item.id}/read`, {}, 'PUT');
              setRecords(await api('notifications'));
            })}>Mark read</button>}
          </div>)}
          {!records.length && <p className="muted">No notifications.</p>}
        </section>}

        {page === 'Leaves' && <section><h3>Leave requests</h3>{renderRecords(records)}
          {records.filter((row) => row.status === 'PENDING').map((leave) => <div className="request-actions" key={leave.id}>
            <span>Leave #{leave.id} · {leave.employee_id} · {leave.start_date}–{leave.end_date}</span>
            <button onClick={() => run(async () => { await api(`leaves/${leave.id}/approve`, { reason: 'Approved' }); setRecords(await api('leaves')); })}>Approve</button>
            <button className="danger" onClick={() => run(async () => { await api(`leaves/${leave.id}/reject`, { reason: 'Rejected' }); setRecords(await api('leaves')); })}>Reject</button>
          </div>)}
        </section>}

        {page === 'Attendance' && <section><h3>Attendance records and schedule reconciliation</h3>
          <form onSubmit={handleAttendance}><label>Employee ID<input name="employeeId" required /></label>
            <label>Date<input name="day" type="date" required /></label><label>Check in<input name="checkIn" type="datetime-local" /></label>
            <label>Check out<input name="checkOut" type="datetime-local" /></label><button>Save verified attendance</button></form>
          {renderRecords(records)}
        </section>}

        {page === 'Settings' && configuration && <>
          <section><h3>Super Admin roster configuration</h3>
          <form onSubmit={handleConfiguration}><label>Reporting timezone<input name="defaultTimezone" defaultValue={configuration.defaultTimezone} required /></label>
            <label>Maximum consecutive days<input name="maxConsecutiveDays" type="number" defaultValue={configuration.maxConsecutiveDays} /></label>
            <label>Maximum weekly hours<input name="maxWeeklyHours" type="number" step="0.5" defaultValue={configuration.maxWeeklyHours} /></label>
            <label>Minimum rest hours<input name="minRestHours" type="number" step="0.5" defaultValue={configuration.minRestHours} /></label>
            <label>Auto-save seconds<input name="autoSaveSeconds" type="number" defaultValue={configuration.autoSaveSeconds} /></label>
            <label className="check"><input name="approvalRequired" type="checkbox" defaultChecked={configuration.approvalRequired} /> Approval required</label>
            <label className="check"><input name="notificationsEnabled" type="checkbox" defaultChecked={configuration.notificationsEnabled} /> Notifications enabled</label>
            <label className="check"><input name="nightRotationEnabled" type="checkbox" defaultChecked={configuration.nightRotationEnabled} /> Night rotation enabled</label>
            <button>Save configuration</button></form>
          </section>
          <section><h3>Account access</h3><form onSubmit={(event) => {
            event.preventDefault(); const data = new FormData(event.currentTarget);
            run(async () => {
              await api('users', {
                username: data.get('username'), password: data.get('password') || null,
                role: data.get('role'), employeeId: data.get('employeeId') || null,
                active: data.get('active') === 'on'
              });
              setNotice('Account access saved.');
            });
          }}>
            <label>Username<input name="username" required /></label><label>Password (leave blank to keep current)<input name="password" type="password" minLength="12" /></label>
            <label>Role<select name="role"><option>PLANNER</option><option>APPROVER</option><option>EMPLOYEE</option><option>ADMIN</option></select></label>
            <label>Linked employee ID<input name="employeeId" /></label>
            <label className="check"><input name="active" type="checkbox" defaultChecked /> Account active</label><button>Save access</button>
          </form></section>
        </>}
        {page === 'Audit' && <section><h3>Roster audit events</h3>{renderRecords(records)}</section>}
      </article>
    </main>
  );
}

createRoot(document.getElementById('root')).render(<App />);
