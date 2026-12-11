export type Role = 'ADMIN' | 'EDITOR' | 'VIEWER';
export type Account = { username: string; role: Role; expiresAt: string | null };
export type Session = { token: string; account: Account };
export type Permissions = { read: boolean; edit: boolean; manage: boolean };
export type Metadata = { title: string; tags: string; restricted: boolean; requiresApproval?: boolean };
export type DocumentSummary = Metadata & {
  id: string;
  owner: string;
  format: string;
  currentVersion: number;
  requiresApproval: boolean;
  updatedAt: string;
  permissions: Permissions;
};
export type Revision = {
  id: string;
  version: number;
  filename: string;
  format: string;
  sizeBytes: number;
  sha256: string;
  author: string;
  createdAt: string;
  restoredFrom: number | null;
  status: 'PUBLISHED' | 'PENDING' | 'CHANGES_REQUESTED';
  reviewedBy: string | null;
  reviewedAt: string | null;
  reviewNote: string | null;
};
export type PendingReview = { documentId: string; title: string; version: number; author: string; submittedAt: string };
export type Grant = { username: string; canEdit: boolean };
export type DocumentDetail = { document: DocumentSummary; revisions: Revision[]; grants: Grant[] };
export type DocumentPage = { items: DocumentSummary[]; hasMore: boolean };
export type AuditEntry = {
  id: number;
  action: string;
  actor: string;
  documentId: string | null;
  detail: string;
  occurredAt: string;
};

class ApiError extends Error {
  constructor(readonly status: number, message: string) {
    super(message);
  }
}

export async function request<T>(path: string, token = '', options: RequestInit = {}): Promise<T> {
  const headers = new Headers(options.headers);
  if (token) headers.set('Authorization', `Bearer ${token}`);
  if (typeof options.body === 'string') headers.set('Content-Type', 'application/json');
  const response = await fetch(`/api${path}`, { ...options, headers, cache: 'no-store', credentials: 'omit' });
  if (!response.ok) {
    const body = await response.json().catch(() => ({}));
    if (response.status === 401 && token) window.dispatchEvent(new Event('dms-session-expired'));
    const fallback = response.status === 413 ? 'The file exceeds 10 MB.'
      : response.status === 429 ? 'Too many requests. Try again shortly.'
      : response.statusText;
    throw new ApiError(response.status, body.message || body.detail || fallback || 'Request failed.');
  }
  if (response.status === 204) return undefined as T;
  return response.json() as Promise<T>;
}

export async function download(token: string, id: string, revision: Revision) {
  const response = await fetch(`/api/documents/${id}/versions/${revision.version}/download`, {
    headers: { Authorization: `Bearer ${token}` }, credentials: 'omit',
  });
  if (response.status === 401) window.dispatchEvent(new Event('dms-session-expired'));
  if (!response.ok) throw new Error('Download failed.');
  const url = URL.createObjectURL(await response.blob());
  const link = document.createElement('a');
  link.href = url;
  link.download = revision.filename;
  link.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

export const errorMessage = (error: unknown) => error instanceof Error ? error.message : 'The request failed.';
export const dateTime = (value: string) => new Intl.DateTimeFormat(undefined, {
  dateStyle: 'medium', timeStyle: 'short',
}).format(new Date(value));
export const fileTypes = ['pdf', 'docx', 'txt', 'md', 'csv', 'json', 'png', 'jpg', 'jpeg'];
