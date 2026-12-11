# Contributing to Archivell

Open a topic branch for each focused change. Push to that branch and open a PR into `main`. The repository uses squash merges and blocks direct updates to `main`.

The PR size check allows up to 450 changed lines, counting additions and deletions. Generated dependency lockfiles and binary assets are excluded from the line count. Break larger work into small PRs such as UI, API behavior, migrations, and deployment. Keep dependent PRs mergeable in order.

Comments are for behavior a reader cannot infer from the code, such as transaction ordering or compatibility constraints. Delete comments that repeat the code or each other.

Describe the behavior change and list how you verified it. The [README](README.md) contains the test commands. Version numbers use semantic versioning and releases use `vX.Y.Z` tags.

The release workflow publishes the API, processor, and web images to GitHub Container Registry. If the registry denies publication, the workflow attaches compressed Docker images to the same GitHub Release. Import a downloaded archive with `docker load -i archivell-web-v1.0.0.tar.gz`.

## Maintainer and conduct

Syed Ahmer Shah maintains Archivell. [Website](https://ahmershah.dev/) · [LinkedIn](https://www.linkedin.com/in/syedahmershah) · [support@ahmershah.dev](mailto:support@ahmershah.dev)

Follow the [code of conduct](CODE_OF_CONDUCT.md) when collaborating. Report potential vulnerabilities privately through the [security policy](SECURITY.md).
