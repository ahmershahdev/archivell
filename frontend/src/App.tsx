import { useEffect, useState } from 'react';
import type { FormEvent } from 'react';
import { ArrowUpRight, ChevronLeft, ChevronRight, ClipboardCheck, FileText, FolderClosed, History,
  LockKeyhole, LogOut, Moon, Plus, Search, ShieldCheck, SlidersHorizontal, Sun, Users } from 'lucide-react';
import { dateTime, errorMessage, fileTypes, request } from './api';
import type { Account, AuditEntry, DocumentPage, Role, Session } from './api';
import { DocumentPanel, UploadDialog } from './DocumentPanel';
import { Dropdown } from './Dropdown';
import { Approvals } from './Approvals';
import { AccountSettings, DeactivateAccount, PasswordInput } from './AccountSettings';
import { documentPath, navigate, pages, useWorkspaceRoute, WorkspaceLink } from './routes';

const initialFilters = { tag: '', author: '', format: '', from: '', to: '' };

function Brand() {
  return <a className="brand" href="/"><img className="brand-icon" src="/archivell.svg" alt="" width="40" height="40" />
    <strong>Archivell</strong></a>;
}

function SignIn({ onLogin, notice }: { onLogin: (session: Session) => void; notice: string }) {
  const [error, setError] = useState('');
  const [pending, setPending] = useState(false);
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setPending(true);
    setError('');
    const data = new FormData(event.currentTarget);
    try {
      onLogin(await request<Session>('/auth/login', '', {
        method: 'POST', body: JSON.stringify(Object.fromEntries(data)),
      }));
    } catch (error) {
      setError(errorMessage(error));
    } finally {
      setPending(false);
    }
  }
  return <main className="sign-in">
    <section className="sign-in-aside">
      <Brand />
      <div className="sign-in-copy">
        <p>Document workspace</p>
        <h1>Every version<br />accounted for.</h1>
        <span>Search, share and restore documents from one workspace.</span>
      </div>
      <div className="sign-in-security"><ShieldCheck size={17} />Access controls and activity history</div>
    </section>
    <form className="sign-in-card stack" onSubmit={submit}>
      <span className="feature-icon"><LockKeyhole size={23} /></span>
      <header><h2>Sign in</h2><p>Use your Archivell workspace account.</p></header>
      {error && <p className="error" role="alert">{error}</p>}
      {!error && notice && <p className="panel-form" role="status">{notice}</p>}
      <label>Username<input name="username" placeholder="Enter your username" autoComplete="username" required autoFocus /></label>
      <PasswordInput autoComplete="current-password" placeholder="Enter your password" />
      <button className="primary" disabled={pending}>{pending ? 'Signing in…' : 'Sign in'}</button>
    </form>
  </main>;
}

function Documents({ session, documentId }: { session: Session; documentId?: string }) {
  const [query, setQuery] = useState('');
  const [filters, setFilters] = useState(initialFilters);
  const [filterOpen, setFilterOpen] = useState(false);
  const [page, setPage] = useState(0);
  const [result, setResult] = useState<DocumentPage>();
  const [upload, setUpload] = useState(false);
  const [reload, setReload] = useState(0);
  const [error, setError] = useState('');
  const [loading, setLoading] = useState(true);
  const hasFilters = Object.values(filters).some(Boolean);
  useEffect(() => {
    const controller = new AbortController();
    const timer = window.setTimeout(() => {
      const params = new URLSearchParams({ q: query, page: String(page) });
      Object.entries(filters).forEach(([key, value]) => { if (value) params.set(key, value); });
      request<DocumentPage>(`/documents?${params}`, session.token, { signal: controller.signal })
        .then(data => { setResult(data); setError(''); })
        .catch(error => { if (!controller.signal.aborted) setError(errorMessage(error)); })
        .finally(() => { if (!controller.signal.aborted) setLoading(false); });
    }, 180);
    return () => { window.clearTimeout(timer); controller.abort(); };
  }, [query, filters, page, reload, session.token]);

  function refresh() {
    setLoading(true);
    setReload(value => value + 1);
  }

  return <>
    <header className="page-heading">
      <div><h1>Documents</h1><p>Browse workspace files and track their revisions.</p></div>
      {session.account.role !== 'VIEWER' && <button className="primary" onClick={() => setUpload(true)}><Plus />Upload document</button>}
    </header>
    <section className="surface" aria-label="Document library">
      <div className="toolbar">
        <label className="search"><Search size={19} /><input aria-label="Search documents" type="search"
          placeholder="Search titles, tags, or file contents…" value={query}
          onChange={event => { setQuery(event.target.value); setPage(0); setLoading(true); }} /></label>
        <button className={filterOpen || hasFilters ? 'secondary active' : 'secondary'} aria-expanded={filterOpen}
          onClick={() => setFilterOpen(!filterOpen)}><SlidersHorizontal />Filters{hasFilters && <span className="status-dot" />}</button>
      </div>
      {filterOpen && <div className="filters">
        {(['tag', 'author', 'from', 'to'] as const).map(name => <label key={name}>
          {{ tag: 'Tag', author: 'Owner', from: 'Uploaded from', to: 'Uploaded to' }[name]}
          <input type={name === 'from' || name === 'to' ? 'date' : 'text'} value={filters[name]}
            placeholder={name === 'tag' ? 'e.g. finance' : name === 'author' ? 'e.g. editor' : undefined}
            onChange={event => { setFilters({ ...filters, [name]: event.target.value }); setPage(0); setLoading(true); }} />
        </label>)}
        <Dropdown label="Format" value={filters.format} options={[{ value: '', label: 'All formats' },
          ...fileTypes.map(type => ({ value: type, label: type.toUpperCase() }))]} onChange={format => {
          setFilters({ ...filters, format }); setPage(0); setLoading(true);
        }} />
        <button className="plain" onClick={() => { setFilters(initialFilters); setPage(0); setLoading(true); setReload(value => value + 1); }}>Reset</button>
      </div>}
      {error ? <p role="alert" className="error inset">{error}</p> : <>
        {result?.items.length ? <div className="table-scroll" aria-busy={loading}><table className="records">
          <thead><tr><th>Document</th><th>Owner</th><th>Version</th><th>Updated</th><th>Access</th></tr></thead>
          <tbody>{result.items.map(doc => <tr key={doc.id}>
            <td><WorkspaceLink className="document-link" href={documentPath(doc.id, doc.title)}>
              <span className="file-icon"><FileText size={19} /></span>
              <span><strong>{doc.title}</strong><small>{[doc.format.toUpperCase(), doc.tags].filter(Boolean).join(' · ')}</small></span>
            </WorkspaceLink></td>
            <td data-label="Owner">{doc.owner}</td><td data-label="Version"><span className="pill">v{doc.currentVersion}</span></td>
            <td data-label="Updated">{dateTime(doc.updatedAt)}</td>
            <td data-label="Access">{doc.restricted
              ? <span className="pill pill-private"><LockKeyhole size={12} />Restricted</span> : <span className="pill">Workspace</span>}</td>
          </tr>)}</tbody>
        </table></div> : <div className="empty" role="status">
          <span className="feature-icon"><FolderClosed size={25} /></span>
          <h2>{loading ? 'Loading documents…' : query || hasFilters ? 'No matching documents' : 'Your document library is empty'}</h2>
          {!loading && <p>{query || hasFilters ? 'Try a different search or adjust the filters.' : 'Uploaded files will appear here.'}</p>}
        </div>}
        <footer className="table-footer"><span>{result?.items.length ? `Page ${page + 1}` : ''}</span>
          <div><button className="icon-button" aria-label="Previous page" disabled={!page || loading} onClick={() => {
            setPage(page - 1); setLoading(true);
          }}><ChevronLeft size={18} /></button>
          <button className="icon-button" aria-label="Next page" disabled={!result?.hasMore || loading} onClick={() => {
            setPage(page + 1); setLoading(true);
          }}><ChevronRight size={18} /></button></div>
        </footer>
      </>}
    </section>
    {upload && <UploadDialog token={session.token} onClose={() => setUpload(false)} onCreated={doc => {
      setUpload(false); navigate(documentPath(doc.id, doc.title)); refresh();
    }} />}
    {documentId && <DocumentPanel key={documentId} token={session.token} id={documentId}
      account={session.account}
      onClose={() => navigate(pages.documents)} onChanged={refresh}
      onResolved={doc => navigate(documentPath(doc.id, doc.title), true)} />}
  </>;
}

function Audit({ token }: { token: string }) {
  const [entries, setEntries] = useState<AuditEntry[]>();
  const [error, setError] = useState('');
  useEffect(() => {
    const controller = new AbortController();
    request<AuditEntry[]>('/audit', token, { signal: controller.signal }).then(setEntries)
      .catch(error => { if (!controller.signal.aborted) setError(errorMessage(error)); });
    return () => controller.abort();
  }, [token]);
  return <><header className="page-heading"><div><h1>Audit log</h1><p>Review the 200 most recent workspace events.</p></div></header>
    <section className="surface">
      {error ? <p className="error inset" role="alert">{error}</p> : entries?.length
        ? <div className="table-scroll"><table className="records"><thead><tr><th>Action</th><th>Account</th><th>Details</th><th>Time</th></tr></thead>
          <tbody>{entries.map(entry => <tr key={entry.id}><td><span className="pill action">{entry.action.toLowerCase().replaceAll('_', ' ')}</span></td>
            <td data-label="Account">{entry.actor}</td><td data-label="Details">{entry.detail || '—'}
              {entry.documentId && <details className="audit-id"><summary>Document ID</summary>{entry.documentId}</details>}</td>
            <td data-label="Time">{dateTime(entry.occurredAt)}</td></tr>)}</tbody></table></div>
        : <p className="inset" role="status">{entries ? 'No activity yet.' : 'Loading activity…'}</p>}
    </section></>;
}

function Accounts({ session }: { session: Session }) {
  const { token } = session;
  const [accounts, setAccounts] = useState<Account[]>();
  const [error, setError] = useState('');
  const [pending, setPending] = useState(false);
  const [role, setRole] = useState<Role>('VIEWER');
  const [selected, setSelected] = useState<string>();
  const [notice, setNotice] = useState('');
  const [username, setUsername] = useState('');
  const [check, setCheck] = useState<{ name: string; available?: boolean }>();
  const normalized = username.trim().toLowerCase();
  const validUsername = /^[a-z0-9][a-z0-9_.-]{2,79}$/.test(normalized);
  const availability = check?.name === normalized ? check : undefined;
  useEffect(() => {
    if (!validUsername) return;
    const controller = new AbortController();
    const timeout = window.setTimeout(() => {
      request<{ available: boolean }>(`/accounts/availability?username=${encodeURIComponent(normalized)}`,
        token, { signal: controller.signal })
        .then(result => setCheck({ name: normalized, available: result.available }))
        .catch(() => { if (!controller.signal.aborted) setCheck({ name: normalized }); });
    }, 350);
    return () => {
      window.clearTimeout(timeout);
      controller.abort();
    };
  }, [normalized, token, validUsername]);
  useEffect(() => {
    const controller = new AbortController();
    request<Account[]>('/accounts', token, { signal: controller.signal }).then(setAccounts)
      .catch(error => { if (!controller.signal.aborted) setError(errorMessage(error)); });
    return () => controller.abort();
  }, [token]);

  async function create(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = event.currentTarget;
    const data = Object.fromEntries(new FormData(form));
    setError('');
    setPending(true);
    try {
      if (data.expiresAt) data.expiresAt = new Date(String(data.expiresAt)).toISOString();
      else delete data.expiresAt;
      const account = await request<Account>('/accounts', token, { method: 'POST', body: JSON.stringify(data) });
      setAccounts(previous => [...(previous ?? []), account].sort((a, b) => a.username.localeCompare(b.username)));
      form.reset();
      setUsername('');
      setCheck(undefined);
      setRole('VIEWER');
      setNotice(`${account.username} was created.`);
    } catch (error) {
      setError(errorMessage(error));
    } finally {
      setPending(false);
    }
  }

  return <><header className="page-heading"><div><h1>Accounts</h1><p>Create workspace users and assign their roles.</p></div></header>
    <section className="surface account-card"><form onSubmit={create} aria-labelledby="add-account-title">
      <h2 id="add-account-title">Add an account</h2>
      {error && <p className="error" role="alert">{error}</p>}
      <div className="account-form">
        <label>Username<input name="username" placeholder="Choose a username" minLength={3} maxLength={80}
          value={username} onChange={event => setUsername(event.target.value)}
          aria-describedby="username-availability" autoComplete="off" required />
          <small id="username-availability" role="status">{!username || !validUsername
            ? 'Use 3–80 letters, numbers, dots, dashes or underscores.'
            : !availability ? 'Checking username…'
            : availability.available === true ? 'Username available.'
            : availability.available === false ? 'Username already in use or reserved.'
            : 'Will check availability when you submit.'}</small></label>
        <PasswordInput minLength={10} maxLength={72} autoComplete="new-password" placeholder="At least 10 characters" />
        <Dropdown label="Role" name="role" value={role} onChange={value => setRole(value as Role)}
          options={[{ value: 'VIEWER', label: 'Viewer' }, { value: 'EDITOR', label: 'Editor' }, { value: 'ADMIN', label: 'Admin' }]} />
        {role === 'ADMIN' ? <div className="account-expiry-note"><strong>Access expiry</strong>
          <p>Admin accounts have no expiry.</p></div>
          : <label>Access expires (optional)<input name="expiresAt" type="datetime-local" aria-describedby="access-expiry-help" />
            <small id="access-expiry-help">Uses your device’s local time.</small></label>}
      </div>
      <div className="account-form-actions">
        <button className="primary" type="submit" disabled={pending || !accounts || !validUsername || availability?.available === false}><Plus />Add account</button>
      </div>
    </form></section>
    {selected && <DeactivateAccount key={selected} token={token} username={selected} self={false}
      onCancel={() => setSelected(undefined)} onDone={() => {
        setAccounts(current => current?.filter(account => account.username !== selected));
        setNotice(`${selected} was deactivated.`);
        setSelected(undefined);
      }} />}
    {notice && <p className="inset" role="status">{notice}</p>}
    <section className="surface table-scroll"><table className="records"><thead><tr><th>Username</th><th>Role</th><th>Expires</th><th>Account access</th></tr></thead>
      <tbody>{accounts?.map(account => <tr key={account.username}><td>{account.username}</td>
        <td data-label="Role"><span className={`pill pill-${account.role.toLowerCase()}`}>{account.role.toLowerCase()}</span></td>
        <td data-label="Expires">{account.expiresAt ? dateTime(account.expiresAt) : 'No expiry'}</td>
        <td data-label="Access">{account.username === session.account.username
          ? <WorkspaceLink className="plain" href={pages.settings}>My account</WorkspaceLink>
          : <button className="plain danger-text" type="button" onClick={() => setSelected(account.username)}
            aria-label={`Deactivate ${account.username}`}>Deactivate</button>}</td></tr>)}</tbody></table></section></>;
}

export default function App() {
  const [session, setSession] = useState<Session>();
  const [expired, setExpired] = useState('');
  const { view, id, path } = useWorkspaceRoute();
  const [signingOut, setSigningOut] = useState(false);
  const [dark, setDark] = useState(() => {
    const saved = localStorage.getItem('archivell-theme');
    return saved ? saved === 'dark' : window.matchMedia('(prefers-color-scheme: dark)').matches;
  });

  useEffect(() => {
    document.documentElement.dataset.theme = dark ? 'dark' : 'light';
  }, [dark]);

  useEffect(() => {
    function expire() {
      setExpired('Your session expired. Sign in again.');
      setSession(undefined);
    }
    window.addEventListener('dms-session-expired', expire);
    return () => window.removeEventListener('dms-session-expired', expire);
  }, []);

  if (!session) return <SignIn notice={expired} onLogin={value => {
    if (view === 'documents' && !id) navigate(pages.documents, true);
    setExpired(''); setSession(value);
  }} />;

  function endSession(message: string) {
    setSession(undefined);
    setExpired(message);
    navigate('/workspace/', true);
  }

  async function signOut(token: string) {
    setSigningOut(true);
    let message = '';
    try {
      await request('/auth/logout', token, { method: 'POST', signal: AbortSignal.timeout(4000) });
    } catch {
      message = 'Signed out on this device. The server session could not be reached.';
    } finally {
      endSession(message);
      setSigningOut(false);
    }
  }

  return <div className="workspace">
    <aside className="sidebar">
      <Brand />
      <nav aria-label="Workspace">
        <WorkspaceLink className={view === 'documents' ? 'selected' : ''} aria-current={view === 'documents' ? 'page' : undefined}
          href={pages.documents}><FolderClosed />Documents</WorkspaceLink>
        {session.account.role === 'ADMIN' && <>
          <WorkspaceLink className={view === 'approvals' ? 'selected' : ''} aria-current={view === 'approvals' ? 'page' : undefined}
            href={pages.approvals}><ClipboardCheck />Approvals</WorkspaceLink>
          <WorkspaceLink className={view === 'audit' ? 'selected' : ''} aria-current={view === 'audit' ? 'page' : undefined}
            href={pages.audit}><History />Audit log</WorkspaceLink>
          <WorkspaceLink className={view === 'accounts' ? 'selected' : ''} aria-current={view === 'accounts' ? 'page' : undefined}
            href={pages.accounts}><Users />Accounts</WorkspaceLink>
        </>}
      </nav>
      <div className="sidebar-bottom"><a href="/api-docs/" target="_blank" rel="noreferrer"><ArrowUpRight size={16} />API documentation</a>
      </div>
    </aside>
    <main className="main">
      <div className="topline"><div className="workspace-identity"><span className="avatar">{session.account.username.slice(0, 2).toUpperCase()}</span>
        <WorkspaceLink className="profile-link" href={pages.settings} aria-current={view === 'settings' ? 'page' : undefined}>
          <strong>{session.account.username}</strong><small>My account</small>
        </WorkspaceLink><span className={`pill pill-${session.account.role.toLowerCase()}`}>{session.account.role.toLowerCase()}</span>
      </div><div className="workspace-actions"><button className="icon-button" title={dark ? 'Use light theme' : 'Use dark theme'}
        aria-label={dark ? 'Use light theme' : 'Use dark theme'} onClick={() => {
          localStorage.setItem('archivell-theme', dark ? 'light' : 'dark'); setDark(!dark);
        }}>{dark ? <Sun /> : <Moon />}</button>
      <button className="secondary sign-out" disabled={signingOut} onClick={() => void signOut(session.token)}>
        <LogOut />{signingOut ? 'Signing out…' : 'Sign out'}</button></div></div>
      {view === 'documents' && <Documents session={session} documentId={id} />}
      {view === 'audit' && session.account.role === 'ADMIN' && <Audit token={session.token} />}
      {view === 'accounts' && session.account.role === 'ADMIN' && <Accounts session={session} />}
      {view === 'settings' && <AccountSettings session={session} onEndSession={endSession} />}
      {view === 'approvals' && session.account.role === 'ADMIN' && <Approvals session={session} />}
      {view !== 'documents' && view !== 'settings' && (session.account.role !== 'ADMIN' || ![pages.audit, pages.accounts, pages.approvals].some(page => page === path)) &&
        <section className="surface empty"><h1>Page unavailable</h1><p>This page may have moved or require a different role.</p>
          <WorkspaceLink className="plain" href={pages.documents}>Back to documents</WorkspaceLink></section>}
    </main>
  </div>;
}
