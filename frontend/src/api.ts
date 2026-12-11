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

const statusMessages: Partial<Record<number, string>> = {
  400: 'Check the information you entered and try again.',
  401: 'Your session has ended. Sign in again to continue.',
  403: 'You do not have permission to do this.',
  404: 'This item is unavailable. Return to the list and refresh it.',
  409: 'This item has changed. Refresh it and try again.',
  413: 'The file exceeds 10 MB. Choose a smaller file.',
  415: 'Choose a supported file type.',
  422: 'This file could not be accepted. Check its contents or choose another file.',
  429: 'Too many requests. Wait a moment before trying again.',
  503: 'This service is temporarily unavailable. Try again shortly.',
};

async function fetchApi(path: string, token: string, options: RequestInit = {}) {
  const headers = new Headers(options.headers);
  if (token) headers.set('Authorization', `Bearer ${token}`);
  if (typeof options.body === 'string') headers.set('Content-Type', 'application/json');

  let response: Response;
  try {
    response = await fetch(`/api${path}`, { ...options, headers, cache: 'no-store', credentials: 'omit' });
  } catch (cause) {
    if (options.signal?.aborted) throw cause;
    throw new Error(navigator.onLine
      ? 'Could not reach Archivell. Try again shortly.'
      : 'You are offline. Reconnect and try again.');
  }
  if (!response.ok) {
    const { status } = response;
    if (status === 401) {
      if (token) window.dispatchEvent(new Event('dms-session-expired'));
      throw new Error(token ? statusMessages[401] : 'Check your username and password and try again.');
    }
    if (status < 500 && status !== 413 && status !== 429) {
      const body = await response.json().catch(() => null);
      const detail = body?.detail ?? body?.message;
      if (typeof detail === 'string' && detail.trim()) throw new Error(detail);
    }
    throw new Error(statusMessages[status] ?? 'Archivell could not complete the request. Try again shortly.');
  }
  return response;
}

export async function request<T>(path: string, token = '', options: RequestInit = {}): Promise<T> {
  const response = await fetchApi(path, token, options);
  if (response.status === 204) return undefined as T;
  return response.json() as Promise<T>;
}

export async function download(token: string, id: string, revision: Revision) {
  const response = await fetchApi(`/documents/${id}/versions/${revision.version}/download`, token);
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
