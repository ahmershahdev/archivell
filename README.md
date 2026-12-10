# HITMS Document Library

Software Construction and Development course project for the Hyderabad Institute for Technology and Management Sciences. The system stores documents, controls access, and keeps a history of revisions and activity.

| Layer | Technology |
| --- | --- |
| Browser and gateway | React, TypeScript, Vite, Nginx |
| Application API | Java 21, Spring Boot 3, Spring Security, Spring Data JPA, Maven |
| File processor | Python 3.12, FastAPI |
| Data and file storage | PostgreSQL 17, Flyway |
| API reference | OpenAPI 3.0 and Swagger UI |

## Run the local demo

Open a terminal in this folder with Docker Desktop running.

```powershell
docker compose up --build -d
docker compose ps
```

Once [the API health endpoint](http://localhost:8080/api/health) returns `{"status":"ok"}`, open [the document library](http://localhost:8080). If port 8080 is busy, copy `.env.example` to `.env` and set `DMS_PORT` to an available port. You can also open [Swagger UI](http://localhost:8080/swagger-ui/index.html) and use the access token returned by `POST /api/auth/login` in the Authorize dialog.

| Username | Demo password | Permissions |
| --- | --- | --- |
| `admin` | `AdminDemo123!` | Manage all documents and access, create accounts, and review the audit trail |
| `editor` | `EditorDemo123!` | Create and manage owned documents, edit workspace documents, and edit restricted documents with permission |
| `viewer` | `ViewerDemo123!` | Search, view, and download workspace documents and restricted documents with a read grant |

1. Sign in as the editor. Upload a small text file with a title and a tag. Choose restricted access.
2. Add a second version under **Document details**. Restore version 1 to create version 3. Download both versions to compare their contents.
3. Use **Access** to grant the viewer read access. Sign out and use the viewer account to find the file by tag or by a word inside it.
4. Sign in as the admin and open **Audit trail** to review those actions.

The application starts with an empty library. The Docker volume preserves files and history across restarts. Run `docker compose down` to stop the local stack. To start with a custom admin on a fresh database, set `DMS_DEMO=false`, choose a database password and signing secret of at least 32 bytes, and set `DMS_ADMIN_PASSWORD` in `.env`.

## Tests

- JUnit 5 verifies the authorization strategies. `docker compose build api` runs these tests as part of the Maven build. With Java 21 installed, run `mvn test` from `backend`.
- To test the file processor on Windows, run `py -3.12 -m venv .venv` from `processor`, then `.venv\Scripts\python.exe -m pip install -r requirements-test.txt` and `.venv\Scripts\python.exe -m pytest -q`.
- With the demo running, execute `py -3.12 tests/smoke.py` from the project root. It verifies upload validation, search, download, concurrent revisions, restore, access grants and revocation, auditing, and logout. Set `DMS_URL` if you changed the port. The test soft-deletes its document and leaves the audit events for review.
- Run `npm ci` followed by `npm run build` from `frontend` for TypeScript checks and a production bundle.

## Design

[Architecture and modeling diagrams](docs/design.md) cover the UML class and sequence diagrams and the entity relationships.

The PostgreSQL file store keeps files, revisions, and audit events in the same transaction. A restore adds a revision, and concurrent writes obtain sequential numbers through a row lock. Uploads and downloads verify SHA-256. The audit observer writes events in the same transaction as the changes it records.

Uploads are limited to 10 MB. The system extracts text from UTF-8 TXT, MD, CSV, JSON, text-based PDF and DOCX. Search uses the current version, up to the first 50 PDF pages and 100,000 extracted characters per document. PNG, JPEG, and scanned PDFs are searchable by metadata. The demo runs on localhost. A production-scale search latency target and deployment were outside this local verification.
