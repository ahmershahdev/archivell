import { useSyncExternalStore } from 'react';
import type { AnchorHTMLAttributes } from 'react';

export const pages = {
  documents: '/workspace/documents',
  audit: '/workspace/audit-log',
  accounts: '/workspace/accounts',
  settings: '/workspace/settings',
  approvals: '/workspace/approvals',
} as const;

const documentPattern = /^\/workspace\/documents\/[a-z0-9-]+--([\da-f]{8}-(?:[\da-f]{4}-){3}[\da-f]{12})$/;

export function documentPath(id: string, title: string) {
  const slug = title.normalize('NFKD').replace(/\p{Mark}/gu, '').toLowerCase()
    .replace(/[^a-z0-9]+/g, '-').slice(0, 65).replace(/^-+|-+$/g, '');
  return `${pages.documents}/${slug || 'document'}--${id}`;
}

function subscribe(update: () => void) {
  window.addEventListener('popstate', update);
  return () => window.removeEventListener('popstate', update);
}

export function useWorkspaceRoute() {
  const path = useSyncExternalStore(subscribe, () => window.location.pathname);
  const id = documentPattern.exec(path)?.[1];
  const view = id || /^\/workspace\/?$/.test(path) ? 'documents'
    : (Object.keys(pages) as (keyof typeof pages)[]).find(key => pages[key] === path) ?? 'missing';
  return { id, path, view };
}

export function navigate(path: string, replace = false) {
  if (window.location.pathname === path) return;
  if (replace) window.history.replaceState(null, '', path);
  else window.history.pushState(null, '', path);
  window.dispatchEvent(new PopStateEvent('popstate'));
}

export function WorkspaceLink({ href, onClick, ...props }: AnchorHTMLAttributes<HTMLAnchorElement> & { href: string }) {
  return <a {...props} href={href} onClick={event => {
    onClick?.(event);
    if (event.defaultPrevented || event.button || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
    event.preventDefault();
    navigate(href);
  }} />;
}
