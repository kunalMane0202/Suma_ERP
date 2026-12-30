import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import IntelligencePage from '@/modules/intelligence/IntelligencePage';

const { apiGet, apiPost } = vi.hoisted(() => ({ apiGet: vi.fn(), apiPost: vi.fn() }));

vi.mock('@/contexts/AuthContext', () => ({
  useAuth: () => ({ user: { permissions: ['PROJECT_READ', 'PROJECT_WRITE'], projects: [] } }),
}));

vi.mock('@/hooks/useApi', () => ({
  useApi: () => ({
    data: { content: [
      { id: 'project-1', code: 'PRJ-1', name: 'Portal project' },
      { id: 'project-2', code: 'PRJ-2', name: 'Second project' },
    ] },
    error: null,
    loading: false,
  }),
}));

vi.mock('@/services/api', () => ({
  api: { get: apiGet, post: apiPost },
  errorMessage: () => 'Request failed',
}));

const budgetFor = (revenue: number) => ({
  lines: [
    { id: 'line-1', label: 'Engineering', quantity: 1, rate: 100, actual: 90, included: true },
    { id: 'line-2', label: 'Travel', quantity: 1, rate: 50, actual: 30, included: false },
  ],
  revenue,
  months: 12,
  reserve: 5,
  awards: [60000, 5000, 7500, 15000, 5000],
});

const version = (versionNumber: number, revenue: number) => ({
  version: versionNumber,
  budget: budgetFor(revenue),
  createdAt: '2025-01-01T10:00:00Z',
  createdByName: 'Project owner',
});

beforeEach(() => {
  apiGet.mockClear();
  apiPost.mockClear();
  apiGet.mockImplementation((path: string) => {
    if (path.endsWith('/versions/1')) return Promise.resolve({ data: version(1, 120000) });
    const projectId = path.split('/')[2];
    const current = projectId === 'project-1' ? version(1, 120000) : version(1, 350000);
    return Promise.resolve({
      data: {
        current,
        history: [{ version: current.version, createdAt: current.createdAt, createdByName: current.createdByName }],
      },
    });
  });
  apiPost.mockImplementation((_path: string, budget: ReturnType<typeof budgetFor>) => Promise.resolve({
    data: { ...version(2, budget.revenue), budget },
  }));
});

describe('ERP Intelligence Center', () => {
  it('loads the selected project’s own saved budget when switching projects', async () => {
    const user = userEvent.setup();
    render(<IntelligencePage />);

    const projectPicker = screen.getByLabelText('Portal project');
    expect(projectPicker).toHaveValue('');
    await user.selectOptions(projectPicker, 'project-1');
    await waitFor(() => expect(screen.getByLabelText('Monthly revenue (INR)')).toHaveValue(120000));
    expect(apiGet).toHaveBeenCalledWith('/projects/project-1/intelligence/budget');

    await user.selectOptions(projectPicker, 'project-2');
    await waitFor(() => expect(screen.getByLabelText('Monthly revenue (INR)')).toHaveValue(350000));
    expect(projectPicker).toHaveValue('project-2');
    expect(apiGet).toHaveBeenCalledWith('/projects/project-2/intelligence/budget');
    expect(screen.getByText(/Budget data is scoped to PRJ-2/)).toBeInTheDocument();
  });

  it('saves a new immutable version and can load an older version', async () => {
    const user = userEvent.setup();
    render(<IntelligencePage />);
    await user.selectOptions(screen.getByLabelText('Portal project'), 'project-1');
    await waitFor(() => expect(screen.getByLabelText('Monthly revenue (INR)')).toHaveValue(120000));

    fireEvent.change(screen.getByLabelText('Monthly revenue (INR)'), { target: { value: '123000' } });
    await user.click(screen.getByRole('button', { name: 'Save new version' }));
    await waitFor(() => expect(screen.getByText('v2')).toBeInTheDocument());
    expect(apiPost).toHaveBeenCalledWith('/projects/project-1/intelligence/budget', expect.objectContaining({ revenue: 123000 }));

    await user.click(screen.getByRole('button', { name: 'Load v1' }));
    await waitFor(() => expect(screen.getByLabelText('Monthly revenue (INR)')).toHaveValue(120000));
    expect(screen.getByText('Viewing v1')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Save new version' })).toBeEnabled();
  });

  it('allows saving the initial example budget as a project snapshot', async () => {
    apiGet.mockResolvedValueOnce({ data: { current: null, history: [] } });
    apiPost.mockResolvedValueOnce({ data: version(1, 450000) });
    const user = userEvent.setup();
    render(<IntelligencePage />);
    await user.selectOptions(screen.getByLabelText('Portal project'), 'project-1');
    await waitFor(() => expect(screen.getByRole('button', { name: 'Save project budget' })).toBeEnabled());

    await user.click(screen.getByRole('button', { name: 'Save project budget' }));
    await waitFor(() => expect(screen.getByText('v1')).toBeInTheDocument());
    expect(apiPost).toHaveBeenCalledWith('/projects/project-1/intelligence/budget', expect.objectContaining({ revenue: 450000 }));
  });

  it('prevents switching projects while budget edits are unsaved', async () => {
    const user = userEvent.setup();
    render(<IntelligencePage />);
    const projectPicker = screen.getByLabelText('Portal project');
    await user.selectOptions(projectPicker, 'project-1');
    await waitFor(() => {
      expect(screen.getByLabelText('Monthly revenue (INR)')).toHaveValue(120000);
      expect(screen.getByLabelText('Monthly revenue (INR)')).toBeEnabled();
    });

    fireEvent.change(screen.getByLabelText('Monthly revenue (INR)'), { target: { value: '125000' } });
    await waitFor(() => expect(screen.getByRole('button', { name: 'Save new version' })).toBeEnabled());
    await user.selectOptions(projectPicker, 'project-2');
    expect(projectPicker).toHaveValue('project-1');
    expect(apiGet.mock.calls.map(([path]) => path)).not.toContain('/projects/project-2/intelligence/budget');
  });

  it('includes actual costs from excluded budget lines', async () => {
    const user = userEvent.setup();
    render(<IntelligencePage />);
    await user.selectOptions(screen.getByLabelText('Portal project'), 'project-1');
    await waitFor(() => expect(screen.getByLabelText('Monthly revenue (INR)')).toHaveValue(120000));

    expect(screen.getByText('₹120.00')).toBeInTheDocument();
    fireEvent.change(screen.getByLabelText('Travel actual monthly cost'), { target: { value: '1000' } });
    expect(screen.getByText('₹1,090.00')).toBeInTheDocument();
  });

  it('requires 30 days, quality and SLA thresholds before recommending candidates', async () => {
    const user = userEvent.setup();
    render(<IntelligencePage />);
    await user.click(screen.getByRole('tab', { name: 'Recognition' }));

    for (let i = 0; i < 3; i++) await user.click(screen.getByRole('button', { name: 'Add candidate' }));
    const names = screen.getAllByLabelText('Employee ID or name');
    const days = screen.getAllByLabelText('Eligible days');
    const metricNames = ['Productivity', 'Quality', 'SLA', 'CSAT', 'First response', 'Knowledge', 'Innovation', 'Collaboration'];
    const scores = [
      { name: 'eligible', days: 30, quality: 85, sla: 90 },
      { name: 'quality-fail', days: 30, quality: 84, sla: 90 },
      { name: 'days-fail', days: 29, quality: 85, sla: 90 },
    ];

    scores.forEach((candidate, index) => {
      fireEvent.change(names[index], { target: { value: candidate.name } });
      fireEvent.change(days[index], { target: { value: String(candidate.days) } });
      metricNames.forEach((metric, metricIndex) => {
        const score = metric === 'Quality' ? candidate.quality : metric === 'SLA' ? candidate.sla : metricIndex < 3 ? 90 : 80;
        fireEvent.change(screen.getAllByLabelText(`${metric} (%)`)[index], { target: { value: String(score) } });
      });
    });

    expect(screen.getByText('eligible: 85.25')).toBeInTheDocument();
    expect(screen.queryByText(/quality-fail:/)).not.toBeInTheDocument();
    expect(screen.queryByText(/days-fail:/)).not.toBeInTheDocument();
  });
});
