# Archivell

Archivell combines **archive** and **vellum**. It is a self-hosted document management system for teams that need to control access, track revisions, review changes, find files, and see who did what. It began as a Software Construction and Development project at the Hyderabad Institute for Technology and Management Sciences.

**Java 21 and Spring Boot are the core.** They run authentication, permissions, transactions, approvals, document changes, and auditing. React renders the workspace, Python inspects uploaded files, and PostgreSQL stores the records.

| Layer | Technology |
| --- | --- |
| Browser and gateway | React, TypeScript, Vite, Nginx |
| Application API | Java 21, Spring Boot 4, Spring Security, Spring Data JPA, Maven |
| File processor | Python 3.12, FastAPI, ClamAV |
| Data and file storage | PostgreSQL 17, Flyway |
| API reference | OpenAPI 3.0 and Swagger UI |

## Run the local demo

Open a terminal in this folder with Docker Desktop running.

```powershell
docker compose up --build -d
docker compose ps
```

Once [the API health endpoint](http://localhost:8080/api/health) returns `{"status":"ok"}`, open [the Archivell workspace](http://localhost:8080/workspace/). The first ClamAV startup may take several minutes for signature initialization. Uploads return a retryable error during that time. If port 8080 is busy, copy `.env.example` to `.env` and set `DMS_PORT` to an available port. The [interactive API reference](http://localhost:8080/api-docs/) uses the access token returned by `POST /api/auth/login`.

| Username | Demo password | Permissions |
| --- | --- | --- |
| `admin` | `AdminDemo123!` | Manage all documents and access, create accounts, and review the audit trail |
| `editor` | `EditorDemo123!` | Create and manage owned documents, edit workspace documents, and edit restricted documents with permission |
| `viewer` | `ViewerDemo123!` | Search, view, and download workspace documents and restricted documents with a read grant |

1. Sign in as the editor. Upload a small text file with a title and a tag. Choose restricted access.
2. Add a second version under **Document details**. Restore version 1 to create version 3. Download both versions to compare their contents.
3. Use **Access** to grant the viewer read access. Sign out and use the viewer account to find the file by tag or by a word inside it.
4. Sign in as the admin and open **Audit trail** to review those actions.

## Approval workflow

The first upload becomes the published version. New documents created in the workspace require review for later revisions by default. An admin can change this policy for an existing document when its review queue is empty.

1. As an editor, open a review-enabled document, choose **New version**, and submit a replacement file.
2. As an admin, open **Approvals** and select the document. Download the pending file if needed. Approve and publish it or request changes with a review note.
3. As the editor, review the decision in the version history. After a request for changes, upload a corrected revision.

Viewers keep access to published versions during review. Drafts and returned revisions are visible to people who can edit the document. A review-enabled restore is submitted for approval, and admins need another admin to review their own submissions.

Use **Sign out** in the workspace header. Documents, accounts, audit logs and approvals have direct workspace URLs. Public offline assets are refreshed with each deployment. Session data, audit records and document contents are fetched from the server and excluded from the offline cache.

## Account management

Choose **My account** in the workspace header to change your username or password. Enter your current password to save. Saving credentials revokes all existing sessions for that account, so sign in again with the updated details.

Use **Deactivate my account** to close your account. Admins can also deactivate another account from **Accounts** by confirming the username and entering their own current password. Deactivation removes sign-in, sessions, and individual grants. Document and audit records remain associated with the account. A deactivated username stays reserved, and the last active admin cannot be deactivated.

Usernames are trimmed, normalized to lowercase, and checked for uniqueness in PostgreSQL. A duplicate or retired username returns HTTP 409. Documents, permissions, and audit records reference the underlying account identity, so changing a username preserves ownership and access.

When creating an editor or viewer, an admin can check username availability as they type and optionally set an expiry using their device’s local time. When that instant arrives, sign-in and existing sessions stop working. The username and document history stay reserved.

The application starts with an empty library. The Docker volume preserves files and history across restarts. Run `docker compose down` to stop the local stack. Demo mode generates a signing key at startup if no key is configured. To start with a custom admin on a fresh database, set `DMS_DEMO=false`, supply a unique database password and a random signing secret of at least 32 bytes, and set `DMS_ADMIN_PASSWORD` in `.env`.

File bytes are scanned and hashed before storage. PostgreSQL applies LZ4 compression to new file objects when their contents benefit, while existing objects and downloads retain their original bytes. Nginx compresses eligible public static responses.

## Tests

- JUnit 5 verifies the authorization strategies. `docker compose build api` runs these tests as part of the Maven build. With Java 21 installed, run `mvn test` from `backend`.
- To test the file processor on Windows, run `py -3.12 -m venv .venv` from `processor`, then `.venv\Scripts\python.exe -m pip install -r requirements-test.txt` and `.venv\Scripts\python.exe -m pytest -q`.
- With the demo running, execute `py -3.12 tests/smoke.py` from the project root. It verifies upload validation, search, download, concurrent revisions, restore, access grants and revocation, auditing, and logout. Set `DMS_URL` if you changed the port. The test soft-deletes its document and leaves the audit events for review. CI sets `DMS_TEST_LAST_ADMIN=1` on a disposable database to verify the last-admin guard.
- Run `npm ci` followed by `npm run build` from `frontend` for TypeScript checks and a production bundle.
- On the Docker demo, install `tests/requirements.txt` and run `python -m playwright install chromium`, then `python tests/browser.py`. The browser suite tests responsive layouts, account availability, approvals, downloads, logout, and reconnecting. Set `DMS_BROWSER=firefox` to run it after installing Firefox as well.
- Run `python tests/stress.py` against the local Docker demo. It uses eight temporary accounts and reports endpoint p95 latency over three rounds. Let rate-limit buckets recover between full suites or restart the demo gateway between runs.
- Run `mvn -Pcoverage verify` from `backend` for a Java unit-test coverage report. For processor branch and line coverage, run `python -m coverage run --branch --source processor -m pytest -q processor` after installing the processor's test requirements, then `python -m coverage report --omit '*/test_*.py'`.

## Design

[Architecture and modeling diagrams](docs/design.md) cover the UML class and sequence diagrams and the entity relationships.

The PostgreSQL file store keeps files, revisions, and audit events in the same transaction. A restore adds a revision, and concurrent writes obtain sequential numbers through a row lock. Uploads and downloads verify SHA-256. The audit observer writes events in the same transaction as the changes it records.

Uploads are limited to 10 MB. ClamAV screens files before type-specific validation and parsing. A detection, scan error, malformed file, or scanner outage stops the upload before document or revision storage. Keep the scanner available and its signature volume up to date. The processor extracts text from UTF-8 TXT, MD, CSV, JSON, text-based PDF and DOCX. Search uses the current version, up to the first 50 PDF pages and 100,000 extracted characters per document. PNG, JPEG, and scanned PDFs are searchable by metadata.

## Public discovery

For a public HTTPS deployment, set `ARCHIVELL_SITE_URL` to its real origin before building. The value is used for the canonical URL, social preview, JSON-LD, sitemap and documentation links. The default localhost build requests no indexing. Only the public product page belongs in the sitemap. Workspace, API, and Swagger responses carry a noindex header. Use TLS and `DMS_DEMO=false` with deployment-specific credentials for an internet-facing deployment.

## Maintainer

Syed Ahmer Shah maintains Archivell. [Website](https://ahmershah.dev/) · [LinkedIn](https://www.linkedin.com/in/syedahmershah) · [support@ahmershah.dev](mailto:support@ahmershah.dev)

Report vulnerabilities using the [security policy](SECURITY.md). See the [contribution guide](CONTRIBUTING.md) and [code of conduct](CODE_OF_CONDUCT.md) for collaboration.
