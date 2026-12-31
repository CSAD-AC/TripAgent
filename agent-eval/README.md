# TravelPal Agent Eval

## Validate

```powershell
cd TripAgent/agent-eval
python -m runner validate
```

Validate the regression set:

```powershell
python -m runner validate --set regression/cases
```

## Run smoke

Start `mcp-server` and `agent-core`. Set the credentials for an existing TravelPal
account in the shell running the evaluator. PowerShell 7.2 and later support
masked password entry.

```powershell
cd TripAgent/agent-eval
$env:TRAVELPAL_EVAL_USERNAME = Read-Host 'TravelPal username'
$env:TRAVELPAL_EVAL_PASSWORD = Read-Host 'TravelPal password' -MaskInput
```

The runner gets a CSRF token, signs in once, and uses the session cookie and CSRF
token for all chat requests, including case history turns. It exits before running
cases if credentials are missing or the login fails. Reports omit credentials and
authentication headers.

Run a small connectivity check before the smoke sets.

```powershell
python -m runner run --set react/smoke --limit 1
python -m runner run --set react/smoke --set graph/smoke --set multi/smoke
```

The default backend is `http://localhost:8080`. Use `--base-url` for another
backend. For long Graph runs, adjust the SSE overall deadline and socket idle
timeout independently.

```powershell
python -m runner run --set graph/smoke --timeout 300 --connect-timeout 300
```

Reports are written to `runs/时间戳/`:

- `manifest.json`: run configuration
- `runs.jsonl`: complete SSE event traces
- `scores.json`: per-case grader output
- `summary.json`: aggregate pass@1 and pass^k
- `report.md`: readable failure report

Clear the evaluation credentials from the shell after running the live cases.

```powershell
Remove-Item Env:TRAVELPAL_EVAL_USERNAME, Env:TRAVELPAL_EVAL_PASSWORD
```

## Strict fixture replay

A Graph trace exported from `/api/graph/runs/{runId}/export-eval` contains two files:

- a regression `case` JSON with `replay.strict=true`
- a sanitized `fixtureBundle` containing the start-state artifact/fact closure and recorded model/tool calls

Run one trace without starting the HTTP server:

```powershell
python -m runner replay `
  --case path/to/case.json `
  --bundle path/to/fixture-bundle.json
```

Relative case and bundle paths are resolved from the directory where you invoke
the runner. The default command uses Maven from `PATH` to prepare the test
classpath from the TripAgent repository root, then invokes
`uno.zhuchen.workflow.run.GraphReplayCli`. The default Maven step runs offline.
If dependencies are missing from the local cache, run Maven from the repository
root to resolve them and prepare the classpath.

```powershell
mvn -pl agent-core test-compile dependency:build-classpath `
  '-Dmdep.outputFile=target/replay-classpath.txt' '-Dmdep.includeScope=test'
```

Pass `--java-cmd` to use an already prepared command.

Strict replay rebuilds the production seven-node Graph with fixture model/tool callbacks.
Calls are keyed by `nodeId + invocationKey + attemptNo + callType + sequence + requestHash`.
Missing fixtures, extra calls, duplicate keys, stale Graph versions and unconsumed fixtures
all produce a non-zero exit code. The resulting normalized trace is graded with the same
`grade_case` rules as live runs, including `factWarnings`, `graph.reusedNodes` and
`graph.rerunNodes`.

## Rules

- `mustCallTools` is a two-dimensional array. Every outer item must match, and any tool in the inner alias list is accepted.
- Fast-changing facts are checked by shape, tool trajectory and temporal anchors. Do not freeze current weather, ticket availability or prices.
- On `clarification_request`, the runner disconnects immediately and never calls `/api/chat/answer`.
- Every real bug gets a regression case after it is fixed. Regression cases are append-only.
