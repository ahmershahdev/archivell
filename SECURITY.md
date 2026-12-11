# Archivell security policy

## Private reporting

Send suspected security issues to the maintainer, **Syed Ahmer Shah**. Include the affected version, observed impact, and enough detail to understand the issue in a development environment you control. Remove passwords, tokens, and private documents from the report. [support@ahmershah.dev](mailto:support@ahmershah.dev)

Keep sensitive reports private while the maintainer investigates. General support and maintenance information is available through the maintainer. [Website](https://ahmershah.dev/) · [LinkedIn](https://www.linkedin.com/in/syedahmershah)

## Account and document safeguards

- Server-side access checks apply to documents, revisions, reviews, downloads, audit events, and account management.
- Personal settings use the account in the authenticated session. Deactivating another account requires an admin role and the admin’s current password.
- Passwords use bcrypt. Credential changes and removals revoke active sessions. Database uniqueness and transactions govern requests that try to claim the same username or deactivate administrators concurrently.
- The Nginx gateway limits sign-in and account writes per client IP and returns HTTP 429 when a limit is reached. If deploying behind another proxy, configure trusted client-IP forwarding for your own network before relying on those limits.
- ClamAV and format validation screen supported files before storage. SHA-256 is used to verify file integrity.

For an internet-facing deployment, serve the gateway over HTTPS, keep the internal services private, set `DMS_DEMO=false`, choose deployment-specific credentials and signing keys, and maintain the scanner signatures. The repository’s local demo uses sample users for development.
