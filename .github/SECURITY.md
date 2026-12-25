# Security Policy

## Reporting a Vulnerability

Please report security vulnerabilities privately rather than opening a public issue.

Use GitHub's private vulnerability reporting: open the
[Security tab](https://github.com/zeroturnaround/zt-zip/security) and click
**"Report a vulnerability"**. This creates a private advisory visible only to
you and the maintainers.

We aim to acknowledge reports within a few working days and will keep you
informed as we investigate and prepare a fix. When a fix is released we publish
a security advisory and credit the reporter unless you prefer to remain anonymous.

## Out of Scope

zt-zip does not limit the decompressed size, compression ratio or number of entries of an archive, so zip bombs are not treated as a vulnerability in the library. This is a deliberate choice, see [#120](https://github.com/zeroturnaround/zt-zip/issues/120). Applications that extract untrusted archives need to enforce their own limits, as described under [Security considerations](https://github.com/zeroturnaround/zt-zip#security-considerations) in the README.

## Supported Versions

Security fixes are made against the latest released version. Please make sure you
are on the most recent release before reporting an issue.
