# Security

How to report a flaw in private, and what the software cannot protect from.

**Do not open a public issue.** Use GitHub's private vulnerability reporting on the repository the flaw is in: [ghostlane](https://github.com/ghostlane-project/ghostlane/security/advisories/new), [xray-rust](https://github.com/ghostlane-project/xray-rust/security/advisories/new) or [olcrtc](https://github.com/ghostlane-project/olcrtc/security/advisories/new). If you cannot, write to <securityghostlane@proton.me>.

The software hides the shape of a tunnel. It does not make its user anonymous, it cannot protect someone from an adversary who controls their device, and a meeting service can always see that a call happened.

What to include, what to expect and the scope: [SECURITY.md](../../../../SECURITY.md).

## Check what you downloaded

Releases are built without caches, and their files carry a build provenance attestation. With the GitHub CLI:

```bash
gh attestation verify <downloaded file> --repo ghostlane-project/ghostlane
gh attestation verify oci://ghcr.io/ghostlane-project/ghostlane-cli@<digest> --repo ghostlane-project/ghostlane
```

The first is for a file from the releases page, the second for the Docker image. The releases page also has `SHA256SUMS.txt`. The apt repository's index is valid for 90 days and is signed again every week, so a copy that has stopped updating is refused.
