# Contributing to Archivell

Open a topic branch for each focused change. Push to that branch and open a PR into `main`. The repository uses squash merges and blocks direct updates to `main`.

The PR size check allows up to 450 changed lines, counting additions and deletions. Generated dependency lockfiles and binary assets are excluded from the line count. Break larger work into small PRs such as UI, API behavior, migrations, and deployment. Keep dependent PRs mergeable in order.

Comments are for behavior a reader cannot infer from the code, such as transaction ordering or compatibility constraints. Delete comments that repeat the code or each other.

Describe the behavior change and list how you verified it. The [README](README.md) contains the test commands. Version numbers use semantic versioning and releases use `vX.Y.Z` tags.
