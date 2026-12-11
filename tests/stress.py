"""Exercise eight disposable accounts on the loopback Docker demo."""
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta, timezone
from statistics import quantiles
from threading import Lock
from time import perf_counter
from urllib.parse import urlencode, urlsplit
from uuid import uuid4

from smoke import BASE, call, login


def main():
    if urlsplit(BASE).hostname not in {'localhost', '127.0.0.1', '::1'}:
        raise SystemExit('Run this workload against a loopback Docker demo only.')
    admin = login('admin', 'AdminDemo123!')
    password = 'Load-' + uuid4().hex
    prefix = 'load' + uuid4().hex[:12]
    expiry = (datetime.now(timezone.utc) + timedelta(minutes=10)).isoformat()
    identities = [(f'{prefix}-{index}', 'EDITOR' if index < 6 else 'VIEWER') for index in range(8)]
    durations = {}
    documents = []
    lock = Lock()
    throttled = 0

    def record_throttle():
        nonlocal throttled
        with lock:
            throttled += 1

    def measured(label, path, *args, **kwargs):
        start = perf_counter()
        result = call(path, *args, on_throttle=record_throttle, **kwargs)
        with lock:
            durations.setdefault(label, []).append(perf_counter() - start)
        return result

    def run_account(identity):
        username, role = identity
        account = {'username': username, 'password': password, 'role': role, 'expiresAt': expiry}
        measured('account creation', '/api/accounts', 'POST', admin, account, expected=201)
        token = login(username, password)
        for iteration in range(3):
            if role == 'VIEWER':
                for _ in range(6):
                    visible = measured('search', '/api/documents?' + urlencode({'q': prefix}), token=token)
                    assert all(not doc['restricted'] for doc in visible['items'])
                continue
            label = f'{username}-{iteration}'
            original = f'{label} original publication'.encode()
            replacement = f'{label} revised publication'.encode()
            document = measured('upload', '/api/documents', 'POST', token,
                {'title': label, 'tags': label, 'restricted': 'true', 'requiresApproval': 'true'},
                ('original.txt', original), expected=201)
            path = '/api/documents/' + document['id']
            with lock:
                documents.append(path)
            try:
                measured('revision', path + '/versions', 'POST', token,
                         upload=('revision.txt', replacement), expected=201)
                pending = measured('document detail', path, token=token)['revisions'][0]
                assert pending['status'] == 'PENDING'
                measured('approve', f"{path}/versions/{pending['version']}/review", 'POST', admin,
                         {'decision': 'APPROVE', 'note': 'Verified by the load test'})
                assert measured('download', f"{path}/versions/{pending['version']}/download", token=token) == replacement
                result = measured('search', '/api/documents?' + urlencode({'tag': label}), token=token)
                assert [item['id'] for item in result['items']] == [document['id']]
                measured('restore', path + '/versions/1/restore', 'POST', token, expected=201)
            finally:
                measured('delete', path, 'DELETE', admin, expected=204)
                with lock:
                    documents.remove(path)
        measured('logout', '/api/auth/logout', 'POST', token, expected=204)

    started = perf_counter()
    try:
        with ThreadPoolExecutor(max_workers=len(identities)) as pool:
            list(pool.map(run_account, identities))
    finally:
        for path in documents:
            call(path, 'DELETE', admin, expected=(204, 404), on_throttle=record_throttle)
        call('/api/auth/logout', 'POST', admin, expected=204, on_throttle=record_throttle)

    print(f'{len(identities)} concurrent users, 3 rounds, {sum(map(len, durations.values()))} timed requests in {perf_counter() - started:.2f}s')
    print(f'{throttled} throttled attempts retried after Retry-After')
    for operation, samples in sorted(durations.items()):
        p95 = quantiles(samples, n=20, method='inclusive')[-1] if len(samples) > 1 else samples[0]
        print(f'{operation:17} {len(samples):3} requests  p95 {p95 * 1_000:.1f} ms')


if __name__ == '__main__':
    main()
