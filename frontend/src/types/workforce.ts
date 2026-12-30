export interface WorkforceProject { id: string; code: string; name: string; timezone?: string }

export interface WorkforceRoster {
  id: string;
  projectId: string;
  period: string;
  status: 'DRAFT' | 'SUBMITTED' | 'APPROVED' | 'PUBLISHED' | 'REJECTED' | 'ARCHIVED';
  createdAt: string;
  publishedAt?: string;
  name: string;
  startDate: string;
  endDate: string;
  timezone: string;
  creationMethod: string;
  lockVersion: number;
  revision: number;
  parentRosterId?: string;
  rejectedReason?: string;
}

export interface WorkforceEntry {
  id: string;
  rosterId: string;
  employeeCode: string;
  employeeName?: string;
  designation?: string;
  projectRole?: string;
  day: string;
  shift: string | null;
  shiftName?: string;
  color?: string;
  startTime?: string;
  endTime?: string;
  version: number;
  locked: boolean;
  approved: boolean;
}

export interface WorkforceValidationRow extends Pick<WorkforceEntry, 'id' | 'employeeCode' | 'employeeName' | 'day' | 'shift'> {
  result: string;
  severity: 'OK' | 'WARNING' | 'ERROR';
}

export interface WorkforceAttendanceRow extends Omit<WorkforceEntry, 'id'> {
  actualCheckIn?: string;
  actualCheckOut?: string;
  result: string;
}

export interface WorkforceShiftType {
  code: string;
  name: string;
  startTime?: string;
  endTime?: string;
  color: string;
  requiredSkill?: string;
  active: boolean;
  custom: boolean;
}

export interface WorkforceImportResult { id: string; issues: WorkforceValidationRow[] }
export interface WorkforceRosterEmployee {
  employeeCode: string;
  fullName: string;
  designation?: string;
  projectRole?: string;
}
export interface WorkforceGenerationResult { assigned: number; shortages: string[]; warningAssignments: number }
export interface WorkforceRequirement {
  shiftCode: string;
  minStaff: number;
  requireTeamLeader: boolean;
  requiredSkill?: string;
}
export interface WorkforceConfiguration {
  defaultTimezone: string;
  maxConsecutiveDays: number;
  maxWeeklyHours: number;
  minRestHours: number;
  approvalRequired: boolean;
  autosaveSeconds: number;
  notificationsEnabled: boolean;
  nightRotationEnabled: boolean;
}
export interface WorkforceSelfEntry {
  rosterId: string;
  projectName: string;
  rosterName: string;
  entry: WorkforceEntry;
}
export interface WorkforceRosterRequest {
  id: string;
  rosterId: string;
  requestType: 'SWAP' | 'AVAILABILITY' | 'CORRECTION';
  status: 'PENDING' | 'APPROVED' | 'REJECTED';
  reason: string;
  requestedDate?: string;
  requestedShift?: string;
  targetUserId?: string;
  createdAt: string;
}
