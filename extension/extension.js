const vscode = require('vscode');
const fs = require('fs');
const path = require('path');

const STATUSES = ['Not Started', 'Partially Implemented', 'Implemented', 'Tested', 'Blocked'];
const ICONS = { 'Not Started': 'circle-outline', 'Partially Implemented': 'warning', 'Implemented': 'check', 'Tested': 'verified', 'Blocked': 'error' };

const GROUPS = [
  ['1. Human Resources (6)', 'c', [
    'Verify employee personal information', 'Verify employment and educational documents', 'Complete background verification',
    'Issue appointment letters', 'Obtain company policy acknowledgements', 'Confirm employee joining dates']],
  ['2. Finance & Payroll (5)', 'c', [
    'Verify employee bank account details', 'Configure employee salary structure', 'Register employees in the payroll system',
    'Approve compensation and project budget allocation', 'OPTIONAL: PF, ESIC and tax registration tasks (Super Admin configurable)']],
  ['3. IT & Infrastructure (6)', 'c', [
    'Create official employee email accounts', 'Allocate laptops or desktops', 'Enable MFA and account security controls',
    'Grant approved application access', 'Record employee IT asset acknowledgements', 'OPTIONAL: VPN and required software configuration']],
  ['4. Administration (4)', 'c', [
    'Generate employee ID cards', 'Allocate employee workstations', 'Configure office access permissions', 'Issue employee welcome kits']],
  ['5. Project Manager & Team Leader (6)', 'c', [
    'Assign clients and projects', 'Assign reporting managers and mentors', 'Configure employee shifts and rosters',
    'Schedule project induction', 'Complete knowledge transfer', 'Approve employee deployment readiness']],
  ['6. Dynamic Checklist Management', 'r', [
    'Create / edit / deactivate / reorder checklist items (no hardcoding)', 'Custom departments and task categories', 'Mandatory vs optional tasks',
    'Individual task owners', 'Deadlines and dependencies', 'Project-specific templates', 'Employment-type-specific templates',
    'Upload supporting documents and completion evidence', 'Comments and internal notes', 'Approve / reject / reopen / reassign',
    'Automatic reminders and escalation rules', 'Overdue tracking by department', 'Full task modification and completion history']],
  ['7. Task Status Management', 'r', [
    'All 10 statuses supported (Not Started ... Reopened)', 'Overall + department-wise completion % computed dynamically', 'Not Applicable excluded from completion calculation']],
  ['8. Completion Rules', 'r', [
    'Block final completion until all mandatory tasks completed and approved', 'Exception approval with documented reason + audit record',
    'Final onboarding summary with role-based access']],
  ['9. Compensation & Budget', 'r', [
    'Register initial CTC in Intelligence Centre', 'Project budget impact from joining date', 'Compensation history maintained',
    'Hike % calculation; previous and revised CTC', 'Full hike and appraisal history', 'Recalculate project budgets when hikes become effective',
    'Prevent duplicate payroll entries']],
  ['10. Security & Verification', 'r', [
    'Backend-enforced permissions for sensitive data', 'Encrypt + mask bank, identity and compensation data',
    'Manual verification/provisioning fallback when integrations unavailable', 'Never falsely report background check / payroll / account success']],
  ['11. Acceptance Criteria', 'r', [
    'All 27 items available', '25 enabled in default template; 2 optional and configurable', 'Progress persists in PostgreSQL',
    'Ownership, status, deadline, history on every task', 'Mandatory tasks block premature completion', 'Integrates with User Management',
    'Integrates with Intelligence Centre and Budget Management', 'Hike history survives future revisions',
    'Project, roster, asset, security integrations work', 'Existing functionality unaffected (regression)', 'Functional, security and regression tests pass']]
,
  ['12. Budget Hike Column (Intelligence Centre)', 'r', [
    'Editable Hike % column added to the EXISTING Budget Management employee table',
    'Enter hike % OR revised CTC; the other value is derived',
    'Auto-calculate hike amount, revised annual CTC, monthly cost, project budget impact',
    'View Hike History action on every employee row',
    'History shows prior revisions, hike %, effective dates, reasons, approval details',
    'Historical compensation records preserved (append-only, never overwritten)',
    'Budget table displays latest EFFECTIVE hike %',
    'Actual project budget updated only when an approved revision becomes effective',
    'Integrated into existing budget table (no separate salary system)',
    'Persisted in PostgreSQL; backend role-based permissions (propose / approve / view history)']]
];

const CONTEXT = `You are working inside my EXISTING application (React + Java Spring Boot + PostgreSQL) on the CURRENT git branch. Do NOT create a separate app. Extend the existing Employee Onboarding module, User Management, Intelligence Centre and Budget Management. First inspect the repo (migration tool, package layout, security config, existing onboarding entities) and follow existing conventions. Do not hardcode the checklist: it must be data-driven in PostgreSQL via migrations. Never fake successful external checks (background verification, payroll registration, account creation) - provide manual verification workflows instead. Keep existing behaviour unbroken and add tests.`;

const PHASES = [
  ['Phase 0 - Recon & plan', 'Do NOT write code yet. Map the existing onboarding module, User Management, Intelligence Centre, Budget Management, roles/permissions, migration tool and test setup. Produce a short plan listing files to add/change and risks.'],
  ['Phase 1 - Database & seed data', 'Create migrations for: departments, task_categories, checklist_templates (project-specific + employment-type-specific), checklist_items (order, mandatory, active, owner, deadline offset, dependencies, reminder/escalation rules), employee_onboarding, onboarding_tasks (status, owner, due date), task_comments, task_evidence (documents), task_history (audit), onboarding_exceptions (reason, approver), compensation_history, salary_hikes, payroll_entries (unique constraint to prevent duplicates). Seed the 27 items and a default template with 25 enabled; PF/ESIC/tax and VPN/software tasks are optional + configurable. Statuses: Not Started, In Progress, Pending Verification, Pending Approval, Completed, Rejected, Overdue, On Hold, Not Applicable, Reopened.'],
  ['Phase 2 - Backend checklist engine', 'Implement entities, repositories, services and REST controllers: CRUD/deactivate/reorder items, departments/categories, templates, assignment of owners, deadlines, dependencies (block start until deps done), status transitions with validation, approve/reject/reopen/reassign, comments, evidence upload, full history on every change. Add dynamic completion % (overall + per department) excluding Not Applicable.'],
  ['Phase 3 - Completion rules, reminders, summary', 'Block final onboarding completion until all mandatory tasks are Completed and approved. Add exception approval requiring documented reason + audit record. Add scheduled job for reminders, escalation and Overdue marking. Build the final onboarding summary endpoint (employee info, completed/pending tasks, department approvals, assets, project assignment, compensation) filtered by role.'],
  ['Phase 4 - Compensation & budget integration', 'On compensation approval: register initial CTC in Intelligence Centre, compute project budget impact from joining date, store compensation history, support hike % calculation with previous and revised CTC, keep full hike/appraisal history, recalculate project budgets when an approved hike becomes effective, and prevent duplicate payroll entries (idempotent + DB unique constraint).'],
  ['Phase 4b - Budget table Hike % column & history', 'Extend the EXISTING Budget Management employee table in the Intelligence Centre (do not build a separate salary system). Backend: add a salary_revisions table (employee_id, previous_ctc, hike_percent, revised_ctc, hike_amount, effective_date, reason, status [Proposed, Pending Approval, Approved, Rejected, Cancelled, Effective], proposed_by, approved_by, approved_at, created_at; append-only, never update or delete history rows) with a DB constraint allowing one Effective revision per employee/effective_date. Use BigDecimal with a fixed scale and HALF_UP rounding. Accept EITHER hike % or revised CTC and derive the other; compute hike amount, revised annual CTC, monthly cost (annual/12) and project budget impact (prorated from the effective date for the remaining budget period). Budget actuals change ONLY when an Approved revision reaches its effective date: apply via an idempotent scheduled job plus an immediate path when approved with a past/current date; recalculating twice must not double count. Endpoints: propose revision, approve/reject, list history per employee, preview calculation (no persistence). Enforce backend permissions separately for propose, approve and view-history; mask CTC and amounts for unauthorised roles; add optimistic locking and audit entries. Frontend: add an editable Hike % column in the existing table showing the latest EFFECTIVE hike %, inline editing for authorised users with live preview of hike amount, revised CTC, monthly cost and budget impact, plus a View Hike History action per row opening a drawer/modal with all revisions (hike %, previous and revised CTC, effective date, reason, approver and approval date, status). Tests: calculation edge cases (0%, negative, rounding, mid-month effective date), history immutability, no budget change before effective date, idempotent application, RBAC denial, regression of the existing budget table.'],
  ['Phase 5 - Security', 'Enforce backend permissions per department/role. Encrypt bank details, identity documents and compensation at rest; mask in API responses unless authorized. Add manual verification/provisioning workflows where integrations are unavailable; never mark external actions successful without real confirmation. Audit sensitive reads.'],
  ['Phase 6 - React UI', 'Add: onboarding dashboard (overall + department progress), per-employee checklist with status, owner, deadline, comments, evidence upload, approve/reject/reopen/reassign; admin screens for checklist/template/department/category management and reminder rules; exception approval dialog; final summary view; compensation/hike history view. Respect role-based visibility. Follow existing UI patterns.'],
  ['Phase 7 - Tests & regression', 'Write unit + integration tests (status transitions, % calculation with Not Applicable, mandatory-task blocking, exception audit, dependency rules, duplicate payroll prevention, hike recalculation, encryption/masking, RBAC denial). Run the full existing test suite and fix regressions.'],
  ['Phase 8 - Requirement report', 'Produce a requirement-by-requirement implementation report (Implemented / Tested / Partially implemented / Blocked) with evidence (files, tests). Be honest: do not claim Tested unless tests actually ran and passed.']
];

function fullPrompt() {
  let t = CONTEXT + '\n\nREQUIREMENTS\n';
  for (const [name, , items] of GROUPS) { t += '\n' + name + '\n' + items.map(i => '- ' + i).join('\n') + '\n'; }
  t += '\nWork phase by phase. After each phase, summarise what changed and what is left.';
  return t;
}

class Provider {
  constructor(ctx) { this.ctx = ctx; this._e = new vscode.EventEmitter(); this.onDidChangeTreeData = this._e.event; }
  refresh() { this._e.fire(); }
  status(id) { return (this.ctx.workspaceState.get('status') || {})[id] || 'Not Started'; }
  getTreeItem(n) { return n; }
  getChildren(el) {
    if (!el) {
      return GROUPS.map((g, gi) => {
        const total = g[2].length;
        const done = g[2].filter((_, i) => ['Implemented', 'Tested'].includes(this.status(gi + '-' + i))).length;
        const n = new vscode.TreeItem(g[0], gi === 0 ? vscode.TreeItemCollapsibleState.Expanded : vscode.TreeItemCollapsibleState.Collapsed);
        n.description = done + '/' + total; n.gi = gi; return n;
      });
    }
    return GROUPS[el.gi][2].map((text, i) => {
      const id = el.gi + '-' + i; const s = this.status(id);
      const n = new vscode.TreeItem(text, vscode.TreeItemCollapsibleState.None);
      n.id = id; n.contextValue = 'req'; n.description = s; n.tooltip = text + ' - ' + s;
      n.iconPath = new vscode.ThemeIcon(ICONS[s]);
      n.command = { command: 'onb.setStatus', title: 'Set Status', arguments: [n] };
      return n;
    });
  }
}

function guideHtml() {
  const phases = PHASES.map(p => '<li><b>' + p[0] + '</b><br>' + p[1] + '</li>').join('');
  return `<!DOCTYPE html><html><body style="font-family:var(--vscode-font-family);padding:16px;line-height:1.5">
<h1>Employee Onboarding Checklist - Implementation Guide</h1>
<h2>How to use this extension</h2>
<ol>
<li>Open your project in VS Code and check you are on the correct git branch (<code>git branch --show-current</code>). Commit or stash unrelated work.</li>
<li>Open an AI coding agent that can edit your repo (Claude Code in the terminal, or Copilot Agent mode).</li>
<li>Run <b>Onboarding: Copy Phase Prompt</b>, pick Phase 0, paste it into the agent and review the plan before any code is written.</li>
<li>Continue phase by phase. After each phase: review the diff, run the build and tests, commit, then mark items in the <b>Requirements Tracker</b> side panel.</li>
<li>Only mark <i>Tested</i> when tests actually ran and passed. Use <i>Partially Implemented</i> or <i>Blocked</i> honestly.</li>
<li>When finished, run <b>Onboarding: Export Implementation Report</b> to create ONBOARDING_IMPLEMENTATION_REPORT.md in your workspace.</li>
</ol>
<h2>Phases</h2><ol>${phases}</ol>
<h2>Key design rules</h2>
<ul><li>Checklist, departments, categories and templates live in PostgreSQL, never in code.</li>
<li>27 items seeded; 25 enabled in default template; PF/ESIC/tax and VPN/software are optional and configurable.</li>
<li>Completion % excludes Not Applicable tasks; final completion blocked until mandatory tasks are completed and approved.</li>
<li>Sensitive data encrypted, masked and protected by backend permissions.</li>
<li>No fake success for external checks: manual verification fallback.</li></ul>
</body></html>`;
}

function activate(ctx) {
  const p = new Provider(ctx);
  ctx.subscriptions.push(vscode.window.registerTreeDataProvider('onbRequirements', p));
  const reg = (id, fn) => ctx.subscriptions.push(vscode.commands.registerCommand(id, fn));

  reg('onb.openGuide', () => {
    const panel = vscode.window.createWebviewPanel('onbGuide', 'Onboarding Guide', vscode.ViewColumn.One, {});
    panel.webview.html = guideHtml();
  });
  reg('onb.copyPhasePrompt', async () => {
    const pick = await vscode.window.showQuickPick(PHASES.map(x => x[0]), { placeHolder: 'Choose a phase' });
    if (!pick) return;
    const ph = PHASES.find(x => x[0] === pick);
    await vscode.env.clipboard.writeText(CONTEXT + '\n\n' + ph[0] + ': ' + ph[1]);
    vscode.window.showInformationMessage(pick + ' prompt copied. Paste it into your AI agent.');
  });
  reg('onb.copyFullPrompt', async () => {
    await vscode.env.clipboard.writeText(fullPrompt());
    vscode.window.showInformationMessage('Full requirements prompt copied.');
  });
  reg('onb.setStatus', async (node) => {
    if (!node || !node.id) return;
    const s = await vscode.window.showQuickPick(STATUSES, { placeHolder: String(node.label) });
    if (!s) return;
    const all = Object.assign({}, ctx.workspaceState.get('status') || {}); all[node.id] = s;
    await ctx.workspaceState.update('status', all); p.refresh();
  });
  reg('onb.reset', async () => { await ctx.workspaceState.update('status', {}); p.refresh(); });
  reg('onb.exportReport', async () => {
    const ws = vscode.workspace.workspaceFolders;
    if (!ws) { vscode.window.showWarningMessage('Open a folder first.'); return; }
    let md = '# Employee Onboarding - Requirement Implementation Report\n\nGenerated: ' + new Date().toISOString() + '\n';
    for (let gi = 0; gi < GROUPS.length; gi++) {
      md += '\n## ' + GROUPS[gi][0] + '\n\n| Requirement | Status |\n|---|---|\n';
      GROUPS[gi][2].forEach((t, i) => { md += '| ' + t.replace(/\|/g, '/') + ' | ' + p.status(gi + '-' + i) + ' |\n'; });
    }
    const file = path.join(ws[0].uri.fsPath, 'ONBOARDING_IMPLEMENTATION_REPORT.md');
    fs.writeFileSync(file, md);
    vscode.window.showTextDocument(await vscode.workspace.openTextDocument(file));
  });
}
function deactivate() {}
module.exports = { activate, deactivate };
