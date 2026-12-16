# security

breaknet is a local development tool. the management server binds to loopback and is not an authenticated multi-user service. do not expose it through a public tunnel or reverse proxy. only run experiments against services you own or have permission to test.

request event metadata excludes headers, bodies and query strings, but paths may still contain sensitive values. use test data and inspect logs before sharing them.

report security issues privately through the repository's security advisory interface if available. avoid posting credentials, exploit details or sensitive logs in public issues.
