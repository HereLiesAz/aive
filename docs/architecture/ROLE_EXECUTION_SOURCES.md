# Role execution sources

A role is the semantic identity and governance boundary. Its **execution source** is the mechanism
which performs the role's task. They are deliberately separate.

A role definition carries an execution source (`RoleDefinition.executionSource`) and its attached surfaces (`RoleDefinition.surfaces`). They come from the role catalog, a setup file or an imported project, and the keeper edits both on the Role tab of a creature's card (`RoleWorkbench.kt`): **How its work is done** and **What it can read and write**. A change is for runs that start after. The Orchestrator is always an agent, so its work has no such page.

The execution sources are:

- **Agent**: a provider, chosen as for any agent work.
- **GitHub Actions**: dispatches a named workflow with an Aive task envelope.
- **JavaScript**: runs in the device's sandbox (AndroidX JavaScriptEngine on Android, QuickJS in WebAssembly on the desktop) or through GitHub Actions.
- **Python**: runs through a GitHub Actions script runner.

A task with no explicit executor takes its role's execution source when the run is created. The run keeps `assignedRoleId`, so the mechanism does not erase the role's identity, authority, instructions or history. An explicit task executor wins.

## Aive task envelope

System-backed roles receive a JSON `AiveTaskEnvelope` containing project/repository identity,
workflow and task IDs, workflow/task objectives, the responsible role and its standing instructions,
acceptance criteria, attempt number, and dependency artifacts.

The existing `PayloadRedactionPolicy` is applied before the envelope leaves the app: excluded artifact
kinds are removed, and objective/role instructions are replaced with `[REDACTED]` when configured.

GitHub Actions defaults to the input name `aive_context`. Script runners additionally receive:

- `aive_script`: the user's source text.
- `aive_language`: `javascript` or `python`.

All three input names are fields of the role's execution source (**Change the names of the inputs**).

## Local JavaScript contract

The script body receives a frozen `aive` object. On the desktop the sandbox is synchronous, so a returned promise fails the step. It should return:

~~~javascript
return {
  status: "completed",
  message: "optional progress/result message",
  output: "optional plain-text result",
  artifacts: [
    {
      label: "Analysis",
      kind: "Research",
      textContent: "downstream-usable evidence",
      mediaType: "text/plain",
      metadata: { source: "script" }
    }
  ]
};
~~~

`status: "failed"` or `"error"` fails the task. `output` becomes a normal `CommandOutput`
artifact, and returned artifacts enter the normal workflow artifact/evidence path.

## JavaScript and Python through GitHub Actions

Use [`docs/examples/aive-script-runner.yml`](../examples/aive-script-runner.yml) as a starting workflow. It executes the supplied script
without interpolating script text into shell syntax, writes `aive-result.json`, and uploads it as the
`aive-result` artifact.

The Aive downloads that result artifact through the authenticated GitHub API, caps archive/result
size, parses the same result contract used by local JavaScript, and inserts its output/artifacts into
the task. Other Actions artifacts remain ordinary command-output artifacts.

The example workflow grants only `contents: read`. A project may intentionally widen permissions,
but role scripts receive only the permissions/secrets the selected workflow explicitly grants.

## Inference-only policies

Centralized MoA, Skeleton-of-Thought, resource-aware compound inference, and agent environment
planning require an **Agent** execution source. A scripted or Actions-backed role is never silently
turned back into an agent while a workflow is prepared.

## Attached role surfaces

Execution source and attached surfaces are independent. A role may use an AI provider, GitHub Actions,
local JavaScript, or a GitHub-backed JavaScript/Python runner while simultaneously exposing any
number of named data/logic surfaces:

- **Spreadsheet**: CSV, TSV, or XLSX from an app-owned file, inline delimited data, a document URI,
  HTTPS, or a public Google Sheet. App-owned files and writable document URIs can accept controlled
  row mutations. Public Google Sheets resolve through Google's CSV export and remain read-only.
- **SQL database**: SQLite query surfaces backed by an app-owned database or read-only document URI.
  App-owned SQLite databases can accept explicit SQL mutations.
- **Flowchart**: a native Mermaid-style `flowchart` / `graph` surface. The Aive parses the
  supported flowchart subset itself into nodes and edges; no WebView is required.

Resolved surfaces appear in the executor envelope:

~~~json
{
  "surfaces": [
    {
      "alias": "customers",
      "kind": "spreadsheet",
      "writable": true,
      "table": {
        "columns": ["id", "name"],
        "rows": [{"id": "1", "name": "Ada"}],
        "truncated": false
      }
    },
    {
      "alias": "db",
      "kind": "sql",
      "writable": true,
      "table": {
        "columns": ["id", "status"],
        "rows": [{"id": "1", "status": "open"}]
      }
    },
    {
      "alias": "process",
      "kind": "flowchart",
      "flowchart": {
        "direction": "TD",
        "nodes": [{"id": "A", "label": "Load", "shape": "rectangle"}],
        "edges": [{"from": "A", "to": "B", "style": "arrow"}]
      }
    }
  ]
}
~~~

JavaScript reads `aive.surfaces`; Python reads the same data from `aive["surfaces"]`. Provider-backed
AI roles receive the same resolved surfaces in an `Attached role surfaces` prompt-context block, and
the same data is rebuilt during persisted-session reconnect.

### Surface mutations

A successful script/Action may return `surfaceMutations` alongside ordinary output/artifacts:

~~~json
{
  "status": "completed",
  "surfaceMutations": [
    {
      "alias": "customers",
      "operation": "AppendRows",
      "rows": [{"id": "2", "name": "Grace"}]
    },
    {
      "alias": "db",
      "operation": "ExecuteSql",
      "sql": "UPDATE jobs SET status = 'done' WHERE id = 7"
    }
  ]
}
~~~

Spreadsheet operations are `AppendRows` and `ReplaceRows`. SQL accepts `ExecuteSql` only.
Mutations are rejected unless the target surface is explicitly writable. HTTPS/inline spreadsheets,
document-URI SQLite databases, and flowcharts are read-only. The host keys mutations by task run,
attempt, and mutation index so repeated GitHub reconciliation does not normally replay a completed
write.

### Spreadsheet limits

Spreadsheet snapshots are bounded by the surface's configured row limit (1–10,000 rows). CSV/TSV
sources are capped at 5 MiB and support quoted fields, embedded delimiters/newlines, escaped quotes,
CRLF, duplicate header disambiguation, and headerless tables. XLSX is parsed natively from the first
worksheet, supports shared/inline strings and numeric values, and can be written back for writable
app/document sources. XLSX archive size, entry count, per-entry expansion, and total expansion are
bounded before parsing.

### SQL boundary

SQL surfaces are SQLite, through the system runtime on Android and the JDBC driver on the desktop. Read queries stop at the surface's row limit. Only an app-owned database can be changed. A database opened from a document URI is copied to a temporary read-only file for the query and deleted afterwards. Database servers are left out on purpose: the contract carries no server credentials and no remote SQL transport.

### Flowcharts

The flowchart language is a subset of Mermaid: `flowchart` / `graph` headers with a direction, plain, rounded, circle, decision and stadium nodes, arrows, lines, dotted edges and labeled arrows. An unsupported statement is a parser warning or a validation failure; nothing is passed to a browser. The graph is read-only at run time, and a script can combine it with spreadsheet and SQL data.

## Adding a surface kind

`RoleSurface` is independent of `RoleExecutionSource`. A new surface needs a serializable definition and a `RoleSurfaceIntegration` that resolves it into an `AiveRoleSurfaceEnvelope` and may apply bounded mutations. It does not need a new executor type.
