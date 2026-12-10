"""Run the local demo integration test with Python 3.12+."""
import concurrent.futures
import json
import os
from urllib.error import HTTPError
from urllib.parse import urlencode
from urllib.request import Request, urlopen
from uuid import uuid4


BASE = os.environ.get("DMS_URL", "http://localhost:8080").rstrip("/")


def call(path, method="GET", token=None, payload=None, upload=None, expected=200):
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
    try:
        response = urlopen(Request(BASE + path, body, headers, method=method), timeout=40)
    except HTTPError as error:
        response = error
    with response:
        content = response.read()
        assert response.status == expected, (method, path, expected, response.status, content[:400])
        return json.loads(content) if "json" in response.headers.get("Content-Type", "") and content else content


def login(username, password):
    return call("/api/auth/login", "POST", payload={"username": username, "password": password})["token"]


def main():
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
    call("/api/documents", "POST", editor, fields, ("invalid.exe", first), expected=415)
    doc = call("/api/documents", "POST", editor, fields, ("initial.txt", first), expected=201)
    path = "/api/documents/" + doc["id"]
    try:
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
    finally:
        call(path, "DELETE", editor, expected=204)
        call(path, token=editor, expected=404)
        for token in (viewer, editor, admin):
            call("/api/auth/logout", "POST", token, expected=204)
            call("/api/documents", token=token, expected=401)
    print("DMS smoke test passed")


if __name__ == "__main__":
    main()
