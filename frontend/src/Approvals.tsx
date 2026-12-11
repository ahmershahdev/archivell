import { useEffect, useState } from 'react';
import { ClipboardCheck, ArrowUpRight } from 'lucide-react';
import { dateTime, errorMessage, request } from './api';
import type { PendingReview, Session } from './api';
import { documentPath, WorkspaceLink } from './routes';

export function Approvals({ session }: { session: Session }) {
  const [entries, setEntries] = useState<PendingReview[]>();
  const [error, setError] = useState('');

  useEffect(() => {
    const controller = new AbortController();
    request<PendingReview[]>('/documents/review-queue', session.token, { signal: controller.signal }).then(setEntries)
      .catch(cause => { if (!controller.signal.aborted) setError(errorMessage(cause)); });
    return () => controller.abort();
  }, [session.token]);

  return <>
    <header className="page-heading"><div><h1>Approvals</h1><p>Review revisions before they appear in the library.</p></div></header>
    <section className="surface" aria-label="Pending review queue">
      {error ? <p role="alert" className="error inset">{error}</p> : entries?.length ? <table className="records">
        <thead><tr><th>Document</th><th>Submitted by</th><th>Submitted</th><th>Status</th></tr></thead>
        <tbody>{entries.map(entry => <tr key={entry.documentId}>
          <td><WorkspaceLink className="document-link" href={documentPath(entry.documentId, entry.title)}>
            <span className="file-icon"><ArrowUpRight size={18} /></span>
            <span><strong>{entry.title}</strong><small>Version {entry.version}</small></span>
          </WorkspaceLink></td>
          <td data-label="Submitted by">{entry.author}</td>
          <td data-label="Submitted">{dateTime(entry.submittedAt)}</td>
          <td data-label="Status"><span className="pill pill-private">
            {entry.author === session.account.username ? 'Needs another admin' : 'Awaiting review'}
          </span></td>
        </tr>)}</tbody>
      </table> : <div className="empty" role="status">
        <span className="feature-icon"><ClipboardCheck size={25} /></span>
        <h2>{entries ? 'All caught up' : 'Loading approvals…'}</h2>
        {entries && <p>Revisions awaiting review will appear here.</p>}
      </div>}
    </section>
  </>;
}
