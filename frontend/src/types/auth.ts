export type Role = 'SUPERADMIN' | 'OPERATOR_SUPERADMIN' | 'ZONE_ADMIN' | 'ADMIN' | 'SCHOOL_ADMIN' | 'OPERATIONS' | 'ACCOUNTANT' | 'TEACHER' | 'VIEWER';

/** Shared platform shell and existing-order workflow scope; panel and mutation permissions remain separate. */
export function isPlatformRole(role: string | null | undefined): boolean {
  return role === 'SUPERADMIN' || role === 'OPERATOR_SUPERADMIN';
}

export interface AuthUser {
  accessToken: string;
  userId: number;
  fullName: string;
  email: string;
  role: Role;
  branchId?: number | null;
  branchName?: string | null;
  zoneId?: number | null;
  zoneName?: string | null;
  roles?: string[];
  permissions?: string[];
  operatorSchools?: number[];
  /** Item-specific operator scopes as `schoolId:CATEGORY`; operatorSchools lists school-wide assignments only. */
  operatorScopes?: string[];
  sessionId?: string | null;
}
