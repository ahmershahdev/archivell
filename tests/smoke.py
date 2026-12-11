"""Run the local demo integration test with Python 3.12+."""
import concurrent.futures
import json
import os
from datetime import datetime, timedelta, timezone
from time import sleep
from urllib.error import HTTPError
from urllib.parse import urlencode
from urllib.request import Request, urlopen
from uuid import uuid4


BASE = os.environ.get("DMS_URL", "http://localhost:8080").rstrip("/")


def call(path, method="GET", token=None, payload=None, upload=None, expected=200, on_throttle=None):
    headers = {}
    body = None
    if token:
        headers["Authorization"] = "Bearer " + token
    if upload:
        boundary = uuid4().hex
        filename, data = upload
        fields = [
            f'--{boundary}\r\nContent-Disposition: form-data; name="{key}"\r\n\r\n{value}\r\n'.encode()
            for key, value in (payload or {}).items()
        ]
        fields.append(
            f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="{filename}"\r\n'
            'Content-Type: application/octet-stream\r\n\r\n'.encode() + data + b"\r\n"
        )
        body = b"".join(fields) + f"--{boundary}--\r\n".encode()
        headers["Content-Type"] = f"multipart/form-data; boundary={boundary}"
    elif payload is not None:
        body = json.dumps(payload).encode()
        headers["Content-Type"] = "application/json"
    for attempt in range(4):
        try:
            response = urlopen(Request(BASE + path, body, headers, method=method), timeout=40)
            break
        except HTTPError as error:
            response = error
            retry_after = error.headers.get('Retry-After', '')
            if not (on_throttle and attempt < 3 and error.code == 429 and retry_after.isdecimal()):
                break
            error.close()
            on_throttle()
            sleep(int(retry_after))
    with response:
        content = response.read()
        allowed = expected if isinstance(expected, tuple) else (expected,)
        assert response.status in allowed, (method, path, expected, response.status, content[:400])
        return json.loads(content) if "json" in response.headers.get("Content-Type", "") and content else content


def login(username, password):
    return call("/api/auth/login", "POST", payload={"username": username, "password": password})["token"]


def verify_rate_limit(path, method, usual_status):
    for _ in range(22):
        response = call(path, method, payload={}, expected=(usual_status, 429))
        if isinstance(response, bytes) and b"429" in response:
            return
    raise AssertionError(f"Gateway did not rate-limit {path}")


def verify_browser_security():
    with urlopen(BASE + "/", timeout=10) as response:
        assert "'sha256-" in response.headers["Content-Security-Policy"]
        assert "frame-ancestors 'none'" in response.headers["Content-Security-Policy"]
    cross_site = Request(BASE + "/api/auth/login", b"{}", {
        "Content-Type": "application/json", "Sec-Fetch-Site": "cross-site",
    })
    try:
        with urlopen(cross_site, timeout=10) as response:
            raise AssertionError(f"Cross-site write returned {response.status}")
    except HTTPError as error:
        assert error.code == 403


def verify_accounts(admin, viewer):
    username = "account" + uuid4().hex
    password = "Disposable123!"
    form = {"username": username, "password": password, "role": "EDITOR"}
    availability = "/api/accounts/availability?" + urlencode({"username": username.upper()})
    assert call(availability, token=admin) == {"available": True}
    call(availability, token=viewer, expected=403)

    def create(status):
        return call("/api/accounts", "POST", admin, form, expected=status)

    with concurrent.futures.ThreadPoolExecutor(max_workers=2) as workers:
        results = [future.result() for future in [workers.submit(create, (201, 409)) for _ in range(2)]]
        assert sum(result.get("username") == username for result in results) == 1
        assert sum(result.get("status") == 409 for result in results) == 1
    assert call(availability, token=admin) == {"available": False}
    call("/api/accounts", "POST", admin, {**form, "username": username.upper()}, expected=409)
    token = login(username, password)
    second_token = login(username, password)
    fields = {"title": "Account ownership test"}
    item = call("/api/documents", "POST", token, fields, ("record.txt", b"Stable ownership"), expected=201)
    path = "/api/documents/" + item["id"]
    renamed = username + "x"
    active_name = username
    try:
        call(f"/api/accounts/{username}/deactivate", "POST", viewer, {"currentPassword": "ViewerDemo123!"}, expected=403)
        call("/api/account/credentials", "PATCH", token, {"currentPassword": "incorrect", "username": renamed}, expected=403)
        call("/api/account/credentials", "PATCH", token, {"currentPassword": password, "username": "ADMIN"}, expected=409)
        call("/api/account/credentials", "PATCH", token, {
            "currentPassword": password, "username": renamed, "newPassword": "Replacement123!",
        }, expected=204)
        active_name = renamed
        call(path, token=token, expected=401)
        call(path, token=second_token, expected=401)
        call("/api/auth/login", "POST", payload={"username": username, "password": password}, expected=401)
        call("/api/accounts", "POST", admin, form, expected=409)
        assert call(availability, token=admin) == {"available": False}
        call("/api/auth/login", "POST", payload={"username": renamed, "password": password}, expected=401)
        replacement = login(renamed, "Replacement123!")
        detail = call(path, token=replacement)
        assert detail["document"]["owner"] == renamed and detail["document"]["permissions"]["manage"]
        assert detail["revisions"][0]["author"] == renamed
        call("/api/account/deactivate", "POST", replacement, {"currentPassword": "Replacement123!"}, expected=204)
        active_name = None
        call(path, token=replacement, expected=401)
        call("/api/accounts", "POST", admin, {**form, "username": renamed}, expected=409)
    finally:
        call(path, "DELETE", admin, expected=204)
        if active_name:
            call(f"/api/accounts/{active_name}/deactivate", "POST", admin, {"currentPassword": "AdminDemo123!"}, expected=204)


def verify_last_admin(admin):
    blocked = call("/api/account/deactivate", "POST", admin, {"currentPassword": "AdminDemo123!"}, expected=409)
    assert "Create another admin account" in blocked["detail"]
    backup = "backupadmin" + uuid4().hex[:10]
    password = "Disposable123!"
    call("/api/accounts", "POST", admin, {"username": backup, "password": password, "role": "ADMIN"}, expected=201)
    backup_token = login(backup, password)
    call("/api/account/deactivate", "POST", backup_token, {"currentPassword": password}, expected=204)
    call("/api/documents", token=backup_token, expected=401)
    assert any(account["username"] == "admin" for account in call("/api/accounts", token=admin))


def verify_expiry(admin):
    username = "temporary" + uuid4().hex
    credentials = {"username": username, "password": "Temporary123!"}
    expires = datetime.now(timezone.utc) + timedelta(seconds=30)
    form = {**credentials, "role": "VIEWER", "expiresAt": expires.isoformat()}
    call("/api/accounts", "POST", admin, {**form, "role": "ADMIN"}, expected=400)
    call("/api/accounts", "POST", admin, form, expected=201)
    token = login(**credentials)
    call("/api/documents", token=token)
    sleep(max(0.0, (expires - datetime.now(timezone.utc)).total_seconds()) + 0.2)
    call("/api/documents", token=token, expected=401)
    call("/api/auth/login", "POST", payload=credentials, expected=401)
    assert call("/api/accounts/availability?username=" + username, token=admin) == {"available": False}


def verify_approvals(admin, editor, viewer):
    label = "review" + uuid4().hex
    fields = {"title": "Approval test", "tags": label, "requiresApproval": "true"}
    document = call("/api/documents", "POST", editor, fields, ("original.txt", b"First release"), expected=201)
    path = "/api/documents/" + document["id"]
    try:
        submission = label.encode()
        assert call(path + "/versions", "POST", editor, upload=("draft.txt", submission), expected=201)["currentVersion"] == 1
        assert call(path, token=editor)["revisions"][0]["status"] == "PENDING"
        assert [r["version"] for r in call(path, token=viewer)["revisions"]] == [1]
        call(path + "/versions/2/download", token=viewer, expected=404)
        search = "/api/documents?" + urlencode({"q": label + " unpublishedword"})
        assert not call(search, token=viewer)["items"]
        call(path + "/versions", "POST", editor, upload=("second-draft.txt", b"No concurrent draft"), expected=409)
        call("/api/documents/review-queue", token=editor, expected=403)
        pending = call("/api/documents/review-queue", token=admin)
        assert any(row["documentId"] == document["id"] and row["version"] == 2 for row in pending)
        call(path + "/versions/2/restore", "POST", editor, expected=404)
        call(path, "PATCH", admin, {"title": document["title"], "tags": label, "restricted": False,
                                     "requiresApproval": False}, expected=409)
        review = path + "/versions/2/review"
        call(review, "POST", viewer, {"decision": "APPROVE"}, expected=403)
        call(review, "POST", admin, {"decision": "REQUEST_CHANGES"}, expected=400)
        call(review, "POST", admin, {"decision": "REQUEST_CHANGES", "note": "Add the project scope"})
        changed = call(path, token=editor)["revisions"][0]
        assert changed["status"] == "CHANGES_REQUESTED" and changed["reviewNote"] == "Add the project scope"
        call(review, "POST", admin, {"decision": "APPROVE"}, expected=409)

        clean = label.encode() + b" unpublishedword"
        call(path + "/versions", "POST", editor, upload=("revised.txt", clean), expected=201)
        assert not call(search, token=viewer)["items"]
        assert call(path + "/versions/3/review", "POST", admin, {"decision": "APPROVE"})["currentVersion"] == 3
        assert [r["version"] for r in call(path, token=viewer)["revisions"]] == [3, 1]
        assert call(path + "/versions/3/download", token=viewer) == clean
        assert call(search, token=viewer)["items"][0]["id"] == document["id"]
        call(path + "/versions/1/restore", "POST", admin, expected=201)
        call(path + "/versions/4/review", "POST", admin, {"decision": "APPROVE"}, expected=403)
        actions = {event["action"] for event in call("/api/audit", token=admin) if event["documentId"] == document["id"]}
        assert {"SUBMIT_VERSION", "REQUEST_CHANGES", "APPROVE_VERSION"} <= actions
    finally:
        call(path, "DELETE", editor, expected=204)


def verify_metadata(admin, editor, viewer, document, tag):
    path = "/api/documents/" + document["id"]
    today = datetime.now(timezone.utc).date()
    query = urlencode({"tag": tag, "from": str(today - timedelta(days=1)), "to": str(today + timedelta(days=1))})
    assert call("/api/documents?" + query, token=editor)["items"][0]["id"] == document["id"]
    call("/api/documents?from=2026-02-03&to=2026-02-01", token=editor, expected=400)
    call("/api/documents?page=-1", token=editor, expected=400)
    call("/api/documents?page=10001", token=editor, expected=400)
    call("/api/accounts", token=viewer, expected=403)
    profiles = {entry["username"] for entry in call("/api/accounts", token=admin)}
    assert {"admin", "editor", "viewer"} <= profiles
    published = {"title": "Updated integration title", "tags": tag, "restricted": True}
    assert call(path, "PATCH", editor, published)["title"] == published["title"]
    call(path, "PATCH", editor, {**published, "requiresApproval": True}, expected=403)
    assert call(path, "PATCH", admin, {**published, "requiresApproval": True})["requiresApproval"]
    assert not call(path, "PATCH", admin, {**published, "requiresApproval": False})["requiresApproval"]
    call(path + "/access/viewer", "PUT", editor, {"canEdit": True}, expected=400)
    call(path + "/access/editor", "PUT", editor, {"canEdit": False}, expected=400)


def main():
    verify_browser_security()
    assert call("/api/health")["status"] == "ok"
    assert call("/v3/api-docs")["openapi"].startswith("3.0")
    call("/api/documents", expected=401)
    admin = login("admin", "AdminDemo123!")
    editor = login("editor", "EditorDemo123!")
    viewer = login("viewer", "ViewerDemo123!")
    label = "integration" + uuid4().hex
    first = f"Initial indexed file. {label}".encode()
    fields = {"title": "Integration test", "tags": label, "restricted": "true"}
    call("/api/documents", "POST", viewer, fields, ("viewer.txt", first), expected=403)
    call("/api/documents", "POST", editor, {**fields, "title": " "}, ("initial.txt", first), expected=400)
    call("/api/documents", "POST", editor, fields, ("invalid.exe", first), expected=415)
    doc = call("/api/documents", "POST", editor, fields, ("initial.txt", first), expected=201)
    path = "/api/documents/" + doc["id"]
    try:
        verify_metadata(admin, editor, viewer, doc, label)
        assert call(path, token=editor)["document"]["currentVersion"] == 1
        call(path, token=viewer, expected=404)
        search = "/api/documents?" + urlencode({"q": label, "tag": label, "author": "editor", "format": "txt"})
        assert not call(search, token=viewer)["items"]
        assert call(search, token=editor)["items"][0]["id"] == doc["id"]
        call(path + "/access/viewer", "PUT", editor, {"canEdit": False}, expected=204)
        assert call(search, token=viewer)["items"][0]["id"] == doc["id"]
        assert call(path + "/versions/1/download", token=viewer) == first
        call(path + "/versions", "POST", viewer, upload=("denied.txt", b"test"), expected=403)
        call(path, "DELETE", viewer, expected=403)

        def upload_version(number):
            return call(path + "/versions", "POST", editor,
                        upload=(f"rev{number}.txt", f"Revision {number}".encode()), expected=201)["currentVersion"]

        with concurrent.futures.ThreadPoolExecutor(max_workers=2) as executor:
            assert sorted(executor.map(upload_version, [2, 3])) == [2, 3]
        assert [version["version"] for version in call(path, token=editor)["revisions"]] == [3, 2, 1]
        assert call(path + "/versions/1/restore", "POST", editor, expected=201)["currentVersion"] == 4
        assert call(path + "/versions/4/download", token=viewer) == first
        assert call(search, token=viewer)["items"][0]["currentVersion"] == 4
        call(path + "/access/viewer", "DELETE", editor, expected=204)
        call(path, token=viewer, expected=404)
        call("/api/audit", token=viewer, expected=403)
        events = call("/api/audit", token=admin)
        actions = {event["action"] for event in events if event["documentId"] == doc["id"]}
        assert {"UPLOAD", "ADD_VERSION", "RESTORE", "GRANT_ACCESS", "REVOKE_ACCESS", "DOWNLOAD"} <= actions
        verify_approvals(admin, editor, viewer)
        verify_accounts(admin, viewer)
        verify_expiry(admin)
        if os.environ.get("DMS_TEST_LAST_ADMIN") == "1":
            verify_last_admin(admin)
    finally:
        call(path, "DELETE", editor, expected=204)
        call(path, token=editor, expected=404)
        for token in (viewer, editor, admin):
            call("/api/auth/logout", "POST", token, expected=204)
            call("/api/documents", token=token, expected=401)
    if os.environ.get("DMS_VERIFY_RATE_LIMITS") == "1":
        verify_rate_limit("/api/auth/login", "POST", 400)
        verify_rate_limit("/api/account/credentials", "PATCH", 401)
    print("DMS smoke test passed")


if __name__ == "__main__":
    main()
