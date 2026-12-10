# Archivell contribution rules

- Use a topic branch and a pull request for every change to `main`. Squash-merge via GitHub when the required checks pass.
- Keep each pull request to one reviewable change. Split work that crosses feature areas or exceeds the PR size check.
- Use comments for an invariant, a compatibility constraint, or a reason the code cannot express. Remove duplicate, stale, decorative, and restatement comments.
- Run the affected unit tests and the full integration test for changes to document behavior. Include verification in the PR description.
