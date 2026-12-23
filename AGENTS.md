# Working from evidence

- Start at [docs/codebase/INDEX.md](docs/codebase/INDEX.md). Open the relevant note and verify the current source before relying on it. Deployment status can be unknown even for a registered or flag-gated feature.
- Before editing, read the affected implementation, its callers or consumers, and relevant tests. Verify referenced files, symbols, commands, and external APIs exist. For version-sensitive APIs, check the installed version and its types, implementation, or matching official documentation.
- Ground material claims in a file and symbol, an explicit requirement, or observed command output. Check a hypothesis before treating it as an explanation. Identify exactly what is unknown when evidence is missing or conflicting.
- Distinguish current behavior from intended behavior. If requirements and evidence allow multiple outcomes that would change the implementation, ask one focused question before making the dependent change. Continue independent work.
- After editing, run the smallest relevant check that exercises the changed behavior. Report the command, observed result, and anything unverified. Claim a passing test, reproduced bug, or working fix only when that specific result was observed.
