import { useState } from 'react';
import type { FormEvent } from 'react';
import { Eye, EyeOff } from 'lucide-react';
import { errorMessage, request } from './api';
import type { Session } from './api';

export function PasswordInput({ label = 'Password', name = 'password', autoComplete, placeholder,
  minLength, maxLength = 72, required = true }: {
  label?: string; name?: string; autoComplete: string; placeholder: string;
  minLength?: number; maxLength?: number; required?: boolean;
}) {
  const [visible, setVisible] = useState(false);
  return <div className="password-field">
    <label>{label}<input name={name} type={visible ? 'text' : 'password'} autoComplete={autoComplete}
      placeholder={placeholder} minLength={minLength} maxLength={maxLength} required={required} /></label>
    <button type="button" className="icon-button" aria-label={visible ? `Hide ${label.toLowerCase()}` : `Show ${label.toLowerCase()}`}
      onClick={() => setVisible(!visible)}>{visible ? <EyeOff /> : <Eye />}</button>
  </div>;
}

export function DeactivateAccount({ token, username, self, adminSelf = false, onDone, onCancel }: {
  token: string; username: string; self: boolean; adminSelf?: boolean; onDone: () => void; onCancel: () => void;
}) {
  const [error, setError] = useState('');
  const [pending, setPending] = useState(false);
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    if (String(form.get('confirmation')).trim() !== username) {
      setError(`Enter ${username} to confirm.`);
      return;
    }
    setPending(true);
    setError('');
    try {
      const path = self ? '/account/deactivate' : `/accounts/${encodeURIComponent(username)}/deactivate`;
      await request(path, token, { method: 'POST', body: JSON.stringify({ currentPassword: form.get('currentPassword') }) });
      onDone();
    } catch (cause) {
      setError(errorMessage(cause));
    } finally {
      setPending(false);
    }
  }

  return <section className="surface inset stack">
    <h2>Deactivate {self ? 'my account' : username}</h2>
    <p className="muted">This removes sign-in and access, ends active sessions, and preserves document and audit records.</p>
    {adminSelf && <p className="muted">Another active admin must remain in the workspace before you can deactivate this account.</p>}
    <form className="stack settings-form" onSubmit={submit}>
      {error && <p className="error" role="alert">{error}</p>}
      <label>Type {username} to confirm<input name="confirmation" autoComplete="off" required maxLength={80} autoFocus /></label>
      <PasswordInput label={self ? 'Current password' : 'Your admin password'} name="currentPassword"
        autoComplete="current-password" placeholder="Enter your password" />
      <div className="panel-actions">
        <button className="danger" type="submit" disabled={pending}>Deactivate account</button>
        <button className="secondary" type="button" onClick={onCancel} disabled={pending}>Cancel</button>
      </div>
    </form>
  </section>;
}

export function AccountSettings({ session, onEndSession }: { session: Session; onEndSession: (message: string) => void }) {
  const [error, setError] = useState('');
  const [pending, setPending] = useState(false);
  const [deactivate, setDeactivate] = useState(false);

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const data = new FormData(event.currentTarget);
    const newPassword = String(data.get('newPassword') || '');
    if (newPassword !== data.get('confirmPassword')) {
      setError('The new passwords do not match.');
      return;
    }
    setPending(true);
    setError('');
    try {
      await request('/account/credentials', session.token, { method: 'PATCH', body: JSON.stringify({
        currentPassword: data.get('currentPassword'), username: data.get('username'), newPassword: newPassword || undefined,
      }) });
      onEndSession('Credentials updated. Sign in again with your updated details.');
    } catch (cause) {
      setError(errorMessage(cause));
    } finally {
      setPending(false);
    }
  }

  return <>
    <header className="page-heading"><div><h1>My account</h1><p>Manage your sign-in details and account access.</p></div></header>
    <section className="surface inset">
      <h2>Sign-in details</h2>
      <form className="stack settings-form" onSubmit={submit}>
        {error && <p className="error" role="alert">{error}</p>}
        <label>Username<input name="username" defaultValue={session.account.username} autoComplete="username" minLength={3} maxLength={80} required /></label>
        <PasswordInput label="New password" name="newPassword" autoComplete="new-password" placeholder="Leave blank to keep it" minLength={10} required={false} />
        <PasswordInput label="Confirm new password" name="confirmPassword" autoComplete="new-password" placeholder="Repeat the new password" minLength={10} required={false} />
        <PasswordInput label="Current password" name="currentPassword" autoComplete="current-password" placeholder="Confirm your identity" />
        <button className="primary" type="submit" disabled={pending}>Save and sign out</button>
      </form>
    </section>
    {deactivate ? <DeactivateAccount token={session.token} self username={session.account.username} adminSelf={session.account.role === 'ADMIN'}
      onDone={() => onEndSession('Your account has been deactivated.')} onCancel={() => setDeactivate(false)} />
      : <section className="surface inset stack"><h2>Account removal</h2>
        <button className="secondary danger-text" type="button" onClick={() => setDeactivate(true)}>Deactivate my account</button>
      </section>}
  </>;
}
