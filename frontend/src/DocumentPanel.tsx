import { useEffect, useRef, useState } from 'react';
import type { FormEvent, ReactNode } from 'react';
import { Download, FileText, History, LockKeyhole, Pencil, Plus, RotateCcw, Trash2, X } from 'lucide-react';
import { dateTime, download, errorMessage, fileTypes, request } from './api';
import type { Account, DocumentDetail, DocumentSummary, Metadata } from './api';
import { Dropdown } from './Dropdown';

const accept = fileTypes.map(type => `.${type}`).join(',');

function Dialog({ title, onClose, side, children }: {
  title: string; onClose: () => void; side?: boolean; children: ReactNode;
}) {
  const ref = useRef<HTMLDialogElement>(null);
  useEffect(() => {
    const dialog = ref.current;
    dialog?.showModal();
    return () => dialog?.close();
  }, []);

  return <dialog ref={ref} className={side ? 'dialog side-panel' : 'dialog'} aria-labelledby="dialog-title"
    onCancel={event => { event.preventDefault(); onClose(); }}>
    <header className="dialog-header"><h2 id="dialog-title">{title}</h2>
      <button className="icon-button" onClick={onClose} aria-label="Close"><X size={20} /></button></header>
    {children}
  </dialog>;
}

function MetadataFields({ initial, allowRestriction = true }: { initial?: Metadata; allowRestriction?: boolean }) {
  return <>
    <label>Title<input name="title" placeholder="e.g. Quarterly report" maxLength={160} defaultValue={initial?.title} required /></label>
    <label>Tags<input name="tags" maxLength={400} placeholder="Separate tags with commas" defaultValue={initial?.tags} /></label>
    <label className="checkbox"><input name="restricted" type="checkbox" defaultChecked={initial?.restricted}
      disabled={!allowRestriction} />Restrict access to invited accounts</label>
  </>;
}

export function UploadDialog({ token, onClose, onCreated }: {
  token: string; onClose: () => void; onCreated: (doc: DocumentSummary) => void;
}) {
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setBusy(true);
    setError('');
    const data = new FormData(event.currentTarget);
    data.set('restricted', String(data.has('restricted')));
    try {
      onCreated(await request<DocumentSummary>('/documents', token, { method: 'POST', body: data }));
    } catch (error) {
      setError(errorMessage(error));
    } finally {
      setBusy(false);
    }
  }

  return <Dialog title="Upload document" onClose={() => { if (!busy) onClose(); }}>
    <form className="stack dialog-content" onSubmit={submit}>
      {error && <p className="error" role="alert">{error}</p>}
      <MetadataFields />
      <label>File<input type="file" name="file" accept={accept} required />
        <small>PDF, DOCX, TXT, MD, CSV, JSON, PNG or JPG up to 10 MB. Files are scanned before storage.</small></label>
      <button className="primary" disabled={busy}><Plus />{busy ? 'Uploading…' : 'Upload'}</button>
    </form>
  </Dialog>;
}

export function DocumentPanel({ token, id, onClose, onChanged, onResolved }: {
  token: string; id: string; onClose: () => void; onChanged: () => void; onResolved?: (document: DocumentSummary) => void;
}) {
  const path = `/documents/${id}`;
  const [detail, setDetail] = useState<DocumentDetail>();
  const [people, setPeople] = useState<Account[]>();
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const [editing, setEditing] = useState(false);
  const [addingVersion, setAddingVersion] = useState(false);
  const [confirmDelete, setConfirmDelete] = useState(false);
  const [tab, setTab] = useState<'history' | 'access'>('history');
  const [grantAccount, setGrantAccount] = useState('');
  const [grantLevel, setGrantLevel] = useState('read');

  useEffect(() => {
    const controller = new AbortController();
    request<DocumentDetail>(path, token, { signal: controller.signal }).then(setDetail)
      .catch(error => { if (!controller.signal.aborted) setError(errorMessage(error)); });
    return () => controller.abort();
  }, [path, token]);

  useEffect(() => {
    if (tab !== 'access' || people || !detail?.document.permissions.manage) return;
    const controller = new AbortController();
    request<Account[]>('/accounts', token, { signal: controller.signal }).then(setPeople)
      .catch(error => { if (!controller.signal.aborted) setError(errorMessage(error)); });
    return () => controller.abort();
  }, [tab, token, people, detail?.document.permissions.manage]);

  async function run(action: () => Promise<void>) {
    setError('');
    setBusy(true);
    try {
      await action();
    } catch (error) {
      setError(errorMessage(error));
    } finally {
      setBusy(false);
    }
  }

  async function change(endpoint: string, options: RequestInit) {
    await request(endpoint, token, options);
    onChanged();
    setDetail(await request<DocumentDetail>(path, token));
  }

  function saveMetadata(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const data = new FormData(event.currentTarget);
    const metadata = {
      title: data.get('title'), tags: data.get('tags'),
      restricted: detail?.document.permissions.manage ? data.has('restricted') : detail?.document.restricted,
    };
    void run(async () => {
      await change(path, { method: 'PATCH', body: JSON.stringify(metadata) });
      setEditing(false);
    });
  }

  function addVersion(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const data = new FormData(event.currentTarget);
    void run(async () => {
      await change(`${path}/versions`, { method: 'POST', body: data });
      setAddingVersion(false);
    });
  }

  function addGrant(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const data = new FormData(event.currentTarget);
    void run(() => change(`${path}/access/${encodeURIComponent(String(data.get('username')))}`, {
      method: 'PUT', body: JSON.stringify({ canEdit: data.get('level') === 'edit' }),
    }));
  }

  const doc = detail?.document;
  useEffect(() => {
    if (doc) onResolved?.(doc);
  }, [doc, onResolved]);
  return <Dialog title="Document details" side onClose={() => { if (!busy) onClose(); }}>
    <div className="dialog-content stack">
      {error && <p className="error" role="alert">{error}</p>}
      {!doc && !error && <p role="status">Loading details…</p>}
      {doc && detail && <>
        <div className="detail-hero"><span className="feature-icon"><FileText size={24} /></span>
          <div><h3>{doc.title}</h3><p>{doc.owner} · {doc.format.toUpperCase()} · {doc.restricted ? 'Restricted' : 'Workspace'}</p></div>
        </div>
        {doc.tags && <div className="tag-list">{doc.tags.split(',').map(tag => tag.trim()).filter(Boolean)
          .map((tag, index) => <span key={`${tag}-${index}`} className="pill">{tag}</span>)}</div>}
        {doc.permissions.edit && <div className="panel-actions">
          <button className="secondary" disabled={busy} onClick={() => { setEditing(!editing); setAddingVersion(false); }}>
            <Pencil />Edit details</button>
          <button className="primary" disabled={busy} onClick={() => { setAddingVersion(!addingVersion); setEditing(false); }}>
            <Plus />New version</button>
        </div>}
        {editing && <form className="stack panel-form" onSubmit={saveMetadata}><MetadataFields initial={doc}
          allowRestriction={doc.permissions.manage} /><button className="primary" disabled={busy}>Save details</button></form>}
        {addingVersion && <form className="stack panel-form" onSubmit={addVersion}>
          <label>Replacement file<input name="file" type="file" required accept={accept} /></label>
          <button className="primary" disabled={busy}>Upload version</button></form>}
        <div className="panel-tabs" aria-label="Document sections">
          <button aria-pressed={tab === 'history'} onClick={() => setTab('history')}><History />Version history</button>
          {doc.permissions.manage && <button aria-pressed={tab === 'access'} onClick={() => setTab('access')}>
            <LockKeyhole />Access</button>}
        </div>
        {tab === 'history' && <ol className="timeline">{detail.revisions.map(revision => <li key={revision.id}>
          <div className="version-heading"><strong>Version {revision.version}</strong>
            {revision.version === doc.currentVersion && <span className="pill">Current</span>}</div>
          <p>{revision.filename}</p><small>{revision.author} · {dateTime(revision.createdAt)} · {Math.ceil(revision.sizeBytes / 1024)} KB</small>
          {revision.restoredFrom !== null && <p className="muted">Restored from version {revision.restoredFrom}</p>}
          <details><summary>SHA-256</summary><code>{revision.sha256}</code></details>
          <div className="panel-actions">
            <button className="plain" disabled={busy} onClick={() => void run(() => download(token, id, revision))}><Download />Download</button>
            {doc.permissions.edit && revision.version !== doc.currentVersion &&
              <button className="plain" disabled={busy} onClick={() => void run(() =>
                change(`${path}/versions/${revision.version}/restore`, { method: 'POST' }))}><RotateCcw />Restore</button>}
          </div>
        </li>)}</ol>}
        {tab === 'access' && doc.permissions.manage && <div className="stack">
          <p className="muted">{doc.restricted ? 'Owners, admins and invited accounts can open this file.' : 'Everyone in the workspace can open this file. Grants apply when access is restricted.'}</p>
          {people && <form onSubmit={addGrant} className="panel-form stack">
            <Dropdown label="Account" name="username" value={grantAccount} onChange={value => {
              setGrantAccount(value); setGrantLevel('read');
            }} options={people.filter(person => person.username !== doc.owner && person.role !== 'ADMIN')
              .map(person => ({ value: person.username, label: `${person.username} (${person.role.toLowerCase()})` }))} />
            <Dropdown label="Permission" name="level" value={grantLevel} onChange={setGrantLevel}
              options={people.find(person => person.username === grantAccount)?.role === 'EDITOR'
                ? [{ value: 'read', label: 'Read' }, { value: 'edit', label: 'Edit' }] : [{ value: 'read', label: 'Read' }]} />
            <button className="primary" disabled={busy || !grantAccount}>Save permission</button>
          </form>}
          {detail.grants.map(grant => <div className="grant" key={grant.username}><span><strong>{grant.username}</strong>
            <small>{grant.canEdit ? 'Edit' : 'Read'}</small></span>
            <button className="plain" disabled={busy} onClick={() => void run(() =>
              change(`${path}/access/${encodeURIComponent(grant.username)}`, { method: 'DELETE' }))}>Revoke</button>
          </div>)}
        </div>}
        {doc.permissions.manage && <div className="panel-delete">
          {confirmDelete ? <div className="stack"><p>Remove this document and its versions from the library?</p><div className="panel-actions">
            <button className="danger" disabled={busy} onClick={() => void run(async () => {
              await request(path, token, { method: 'DELETE' });
              onChanged();
              onClose();
            })}>Delete document</button>
            <button className="secondary" disabled={busy} onClick={() => setConfirmDelete(false)}>Cancel</button>
          </div></div> : <button className="plain danger-text" disabled={busy} onClick={() => setConfirmDelete(true)}><Trash2 />Delete document</button>}
        </div>}
      </>}
    </div>
  </Dialog>;
}
