import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { vi } from 'vitest';
import { SignInsPanel } from '@/modules/security/SignInsPanel';

const mocks = vi.hoisted(() => ({ useApi: vi.fn(), download: vi.fn(), reload: vi.fn() }));
vi.mock('@/hooks/useApi', () => ({ useApi: mocks.useApi }));
vi.mock('@/contexts/AuthContext', () => ({ useAuth: () => ({ user: { id: 'employee-1', role: 'L1' }, can: () => false }) }));
vi.mock('@/services/api', () => ({ api: {}, download: mocks.download, errorMessage: () => 'Request failed' }));

it('filters personal history, shows verification details, and exports the same filter', async () => {
  const entry = {
    id: 'event-1', userId: 'employee-1', employee: 'Support Employee', employeeCode: 'EMP-001',
    at: '2026-12-15T06:00:00Z', ip: '192.168.0.23', deviceType: 'Desktop', os: 'Windows',
    browser: 'Chrome', browserVersion: '130.0.0.0', method: 'TOTP', outcome: 'FAILED_MFA',
    trusted: false, risk: 'HIGH', reason: 'MFA_REJECTED', projects: 'Support · ON SHIFT',
  };
  mocks.useApi.mockImplementation((url: string) => ({
    data: url.endsWith('summary') ? { attempts: 1, successful: 0, failed: 1, blocked: 0, activeSessions: 0, unrecognizedDevices: 1 }
      : url.endsWith('projects') ? [] : { content: [entry], page: 0, totalElements: 1, totalPages: 1 },
    error: null, loading: false, reload: mocks.reload,
  }));
  mocks.download.mockResolvedValue(undefined);
  const user = userEvent.setup();
  render(<MemoryRouter><SignInsPanel /></MemoryRouter>);
  expect(screen.queryByRole('button', { name: /sign-in policy/i })).toBeNull();
  await user.selectOptions(screen.getByLabelText('Sign-in status'), 'FAILED_MFA');
  await user.click(screen.getByRole('button', { name: 'View' }));
  expect(screen.getByRole('dialog')).toHaveTextContent('130.0.0.0');
  expect(screen.getByRole('dialog')).toHaveTextContent('Support · ON SHIFT');
  await user.click(screen.getByRole('button', { name: 'Close' }));
  await user.click(screen.getByRole('button', { name: 'Excel' }));
  await waitFor(() => expect(mocks.download).toHaveBeenCalledWith('/security/sign-ins/export',
    expect.objectContaining({ format: 'xlsx', status: 'FAILED_MFA' })));
});
