<p align="center">
  <img src="frontend/public/archivell.svg" alt="Archivell logo" width="80" height="80">
</p>

<h1 align="center">Archivell</h1>

<p align="center">Self-hosted document management with revision history, approvals, and an audit trail.</p>

<p align="center">
  <a href="https://ahmershah.dev/projects/archivell">Project page</a> ·
  <a href="https://ahmershah.dev/projects/archivell/walkthrough.mp4">Video walkthrough</a> ·
  <a href="https://ahmershah.dev/blogs/archivell-case-study-document-management-with-approvals">Case study</a> ·
  <a href="https://ahmershah.dev/blogs/a-draft-is-not-hidden-if-search-can-find-it">Article</a>
</p>

<p align="center">
  <a href="#quick-start">Quick start</a> ·
  <a href="#screenshots">Screenshots</a> ·
  <a href="#architecture">Architecture</a> ·
  <a href="https://github.com/ahmershahdev/archivell/wiki">Wiki</a> ·
  <a href="https://github.com/ahmershahdev/archivell/releases">Releases</a>
</p>

Archivell combines **archive** and **vellum**. Teams can find documents, control access, publish approved revisions, and trace changes from one workspace. It started as a Software Construction and Development project at the Hyderabad Institute for Technology and Management Sciences.

## Quick start

Install Docker with the Compose plugin, clone this repository, and run the stack.

```sh
git clone https://github.com/ahmershahdev/archivell.git
cd archivell
docker compose up --build -d --wait --wait-timeout 600
```

Open the [product page](http://localhost:8080/), [workspace](http://localhost:8080/workspace/), or [interactive API reference](http://localhost:8080/api-docs/). For API calls, obtain a bearer token from `POST /api/auth/login`. ClamAV can take several minutes to initialize on the first boot. Uploads are rejected while screening is unavailable. If port 8080 is busy, copy `.env.example` to `.env` and set `DMS_PORT`.

| Demo user | Local demo password | Try this |
| --- | --- | --- |
| `admin` | `AdminDemo123!` | Review a pending revision, manage accounts, and inspect the audit log. |
| `editor` | `EditorDemo123!` | Upload a document, add a revision, and share a restricted file. |
| `viewer` | `ViewerDemo123!` | Find and download a published revision you can access. |

1. Sign in as the editor and upload a text file. Its first revision is published immediately.
2. Open the document and submit a new version. The workspace enables review for later revisions by default.
3. Sign in as the admin and open **Approvals**. Approve and publish the revision or request changes with a note.
4. Sign in as the viewer and find the document by title, tag, or a word inside the published file. Restricted documents require an explicit grant.

### Container downloads

Use the [latest release](https://github.com/ahmershahdev/archivell/releases/latest) for the matching source archive, launch instructions, and Docker downloads.

| Image | Package |
| --- | --- |
| Application API | [archivell-api](https://github.com/ahmershahdev/archivell/pkgs/container/archivell-api) |
| File processor | [archivell-processor](https://github.com/ahmershahdev/archivell/pkgs/container/archivell-processor) |
| Web and gateway | [archivell-web](https://github.com/ahmershahdev/archivell/pkgs/container/archivell-web) |

## Walkthrough and write-ups

<p align="center">
  <a href="https://ahmershah.dev/projects/archivell/walkthrough.mp4"><img src="https://ahmershah.dev/projects/archivell/walkthrough.webp" alt="Archivell walkthrough: a submitted revision waits for review while the first version stays published" width="720"></a><br>
  <a href="https://ahmershah.dev/projects/archivell/walkthrough.mp4">Watch the 1:38 walkthrough</a>
</p>

| Read more | What it covers |
| --- | --- |
| [Project page](https://ahmershah.dev/projects/archivell) | Screenshots, engineering notes, and the narrated video. |
| [Case study](https://ahmershah.dev/blogs/archivell-case-study-document-management-with-approvals) | How uploads, approvals, restores, and the audit log work, and what comes next. |
| [A draft isn't hidden if search can find it](https://ahmershah.dev/blogs/a-draft-is-not-hidden-if-search-can-find-it) | Keeping unapproved text out of PostgreSQL search, and the limits of the review step. |

## Screenshots

<table>
  <tr>
    <td width="50%" align="center" valign="top">
      <a href="docs/screenshots/home.png"><img src="docs/screenshots/home.png" alt="Archivell public home on desktop" width="420"></a><br>
      <strong>Product home</strong>
    </td>
    <td width="50%" align="center" valign="top">
      <a href="docs/screenshots/workspace.png"><img src="docs/screenshots/workspace.png" alt="Desktop document library with sample files" width="420"></a><br>
      <strong>Document library</strong>
    </td>
  </tr>
  <tr>
    <td width="50%" align="center" valign="top">
      <a href="docs/screenshots/approvals.png"><img src="docs/screenshots/approvals.png" alt="Administrator approval queue with a document awaiting review" width="420"></a><br>
      <strong>Approval queue</strong>
    </td>
    <td width="50%" align="center" valign="top">
      <a href="docs/screenshots/mobile.png"><img src="docs/screenshots/mobile.png" alt="Document library on a 390-pixel-wide phone screen" width="132"></a><br>
      <strong>Mobile workspace</strong>
    </td>
  </tr>
</table>

## Architecture

| Layer | Technology |
| --- | --- |
| Core application | Java 21, Spring Boot 4, Spring Security, Spring Data JPA, Maven |
| Browser interface | React, TypeScript, Vite |
| Gateway | Nginx |
| File inspection | Python 3.12, FastAPI, ClamAV |
| Data and migrations | PostgreSQL 17, Flyway |
| API and verification | OpenAPI, Swagger UI, JUnit, JaCoCo, pytest, Playwright, GitHub Actions |

```mermaid
flowchart LR
    Browser["Browser / React"] --> Gateway["Nginx"]
    Gateway --> API["Java / Spring Boot"]
    API --> DB[("PostgreSQL")]
    API --> Processor["Python / FastAPI"]
    Processor --> Scanner["ClamAV"]
```

### Data model

```mermaid
erDiagram
    ACCOUNTS ||--o{ LOGIN_SESSIONS : opens
    ACCOUNTS ||--o{ DOCUMENTS : owns
    ACCOUNTS ||--o{ DOCUMENT_ACCESS : receives
    ACCOUNTS ||--o{ REVISIONS : authors
    ACCOUNTS o|--o{ REVISIONS : reviews
    ACCOUNTS ||--o{ AUDIT_EVENTS : performs
    DOCUMENTS ||--o{ DOCUMENT_ACCESS : grants
    DOCUMENTS ||--|{ REVISIONS : contains
    DOCUMENTS o|--o{ AUDIT_EVENTS : references
    FILE_OBJECTS ||--o{ REVISIONS : supplies
```

Restoring a document adds a revision and preserves history. A database lock serializes writes to the same document. Review decisions and the related audit events are committed with the state change. The [design reference](docs/design.md) includes class, sequence, and data-storage details.

## Operations and security

- The Docker volume preserves the document library. `docker compose down` stops the stack and retains the volume.
- Uploads are capped at 10 MB and pass through malware screening and format validation. SHA-256 verifies the file at ingestion and download. PostgreSQL uses LZ4 when the file benefits from compression.
- Users change their credentials from **My account** by entering their current password. Credential changes revoke sessions. Admins can check username availability and optionally set an expiry for editors and viewers. Deactivation preserves document and audit history, and the workspace must retain one active admin.
- For an internet-facing installation, disable demo mode, configure unique secrets with `.env.example`, and put the service behind HTTPS. Set `ARCHIVELL_SITE_URL` before building for canonical URLs, sitemap, social metadata, and site-specific documentation links. The localhost build requests no indexing.

## Verification

| Scope | Run from the repository root |
| --- | --- |
| Java unit tests and coverage | `mvn -f backend/pom.xml -Pcoverage verify` |
| Python processor tests and coverage | Run `python -m pip install -r processor/requirements-test.txt coverage`, then `python -m coverage run --branch --source processor -m pytest -q processor` and `python -m coverage report --omit '*/test_*.py'`. |
| TypeScript and production bundle | `npm --prefix frontend ci` and `npm --prefix frontend run build` |
| Browser end to end | Install `tests/requirements.txt` with `--only-binary=:all: --require-hashes`, then run `python -m playwright install chromium` and `python tests/browser.py`. |
| Docker smoke and concurrent users | Run `python tests/smoke.py` and `python tests/stress.py` against a disposable demo stack. Set `DMS_URL` for a nondefault port. |

| Component | Line coverage | Branch coverage | Suite |
| --- | ---: | ---: | --- |
| Java API | 100% (507 of 507) | 88.9% (216 of 243) | Unit and integration tests combined |
| Python processor | 100% | 100% | Unit tests |

Measured on 11 December 2026. Line coverage counts instrumented source lines exercised by tests. Branch coverage measures alternative outcomes of decisions. A 100% report describes a particular suite, metric, and scope. Assertions, realistic fixtures, and end-to-end tests establish whether covered behavior works.

## Maintainer and license

Syed Ahmer Shah maintains Archivell. [Website](https://ahmershah.dev/) · [LinkedIn](https://www.linkedin.com/in/syedahmershah) · [Email](mailto:support@ahmershah.dev)

Archivell is available under the [MIT License](LICENSE). See the [contribution guide](CONTRIBUTING.md), [code of conduct](CODE_OF_CONDUCT.md), and [security policy](SECURITY.md).
