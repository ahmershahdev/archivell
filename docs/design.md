# Document Library design

## UML class diagram

```mermaid
classDiagram
    class DocumentController {
        +create(jwt, title, tags, restricted, file)
        +version(jwt, id, file)
        +restore(jwt, id, version)
        +download(jwt, id, version)
    }
    class DocumentService {
        +search(person, filters)
        +newRevision(person, id, file)
        +restore(person, id, version)
        +changeGrant(person, id, username, permission)
    }
    class DocumentRepository {
        +findByIdAndDeletedFalse(id)
        +findLockedByIdAndDeletedFalse(id)
    }
    class Document {
        id
        title
        owner
        restricted
        currentVersion
    }
    class FileProcessor {
        +inspect(upload)
        +sha256(bytes)
    }
    class AccessControl {
        +permissions(document, actor)
    }
    class RolePolicy {
        <<interface>>
        +evaluate(owner, restricted, granted, writeGrant)
    }
    class RevisionFactory {
        +upload(version, file, actor, time)
        +restore(version, source, actor, time)
    }
    class AuditTrail {
        +record(action, actor, id, detail)
        +persist(event)
    }
    DocumentController --> DocumentService
    DocumentController --> FileProcessor
    DocumentService --> DocumentRepository
    DocumentRepository --> Document
    DocumentService --> AccessControl
    AccessControl --> RolePolicy
    DocumentService --> RevisionFactory
    DocumentService --> AuditTrail
```

## UML sequence diagram

```mermaid
sequenceDiagram
    actor Editor
    participant UI as React dashboard
    participant GW as Nginx gateway
    participant API as Spring Boot API
    participant P as FastAPI processor
    participant DB as PostgreSQL
    Editor->>UI: Upload new revision
    UI->>GW: POST file with bearer JWT
    GW->>API: Forward API request
    API->>DB: Validate session and edit permission
    API->>P: Inspect file
    P-->>API: SHA-256, format and text
    API->>API: Verify hash against original bytes
    API->>DB: Lock document and recheck permission
    API->>DB: Store bytes, append revision, update index and record audit event
    API->>DB: Commit transaction
    API-->>GW: 201 and version number
    GW-->>UI: Return upload result
    UI-->>Editor: Show updated version history
```

## Entity relationship diagram

```mermaid
erDiagram
    ACCOUNTS ||--o{ LOGIN_SESSIONS : authenticates
    ACCOUNTS ||--o{ DOCUMENTS : owns
    ACCOUNTS ||--o{ DOCUMENT_ACCESS : receives
    ACCOUNTS ||--o{ REVISIONS : authored
    ACCOUNTS ||--o{ AUDIT_EVENTS : performs
    DOCUMENTS ||--o{ DOCUMENT_ACCESS : grants
    DOCUMENTS ||--|{ REVISIONS : contains
    DOCUMENTS o|--o{ AUDIT_EVENTS : references
    FILE_OBJECTS ||--o{ REVISIONS : supplies
    DOCUMENTS {
        uuid id PK
        string owner FK
        int current_version
        bool restricted
        bool deleted
        tsvector search_vector
    }
    REVISIONS {
        uuid id PK
        uuid document_id FK
        int version_number
        string sha256 FK
        string author FK
        int restored_from
    }
    FILE_OBJECTS {
        string sha256 PK
        bytea content
    }
```

## Design patterns

| Pattern | Implementation |
| --- | --- |
| Factory | `RevisionFactory` constructs immutable revision records for uploaded and restored files. |
| Observer | Spring events deliver audit actions to the database listener inside the current transaction. |
| Singleton | Spring manages a singleton pooled data source and supplies transaction-scoped connections from it. |
| Strategy | `AccessControl` selects an Admin, Editor, or Viewer policy. |
