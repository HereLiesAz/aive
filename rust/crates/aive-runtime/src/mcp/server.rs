//! The app as an MCP server (revision 2025-06-18, tools and resources): what Kotlin's
//! `mcpBridge` serves over stdio. [`McpServer::handle`] takes one JSON-RPC message and gives the
//! reply line, or nothing for a notification. Every tool is one control API route
//! ([`ControlClient`]), and none approves anything: approvals are decided in the app.
//!
//! `tools.json` holds the tools, resources and templates. `RustToolTableTest` in `mcpBridge` keeps
//! it equal to the Kotlin table, whose own test keeps that equal to the app's routes.

use super::control::{ControlClient, ControlReply, ControlUnreachable};
use super::jsonrpc::content_or_null;
use serde::Deserialize;
use serde_json::value::RawValue;
use serde_json::{json, Map, Value};
use std::fmt::Write;

const PROTOCOL_VERSION: &str = "2025-06-18";
const SUPPORTED_VERSIONS: [&str; 3] = [PROTOCOL_VERSION, "2025-03-26", "2024-11-05"];

#[derive(Debug, Deserialize)]
struct Table {
    tools: Vec<Tool>,
    resources: Vec<Resource>,
    templates: Vec<Resource>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct Tool {
    name: String,
    description: String,
    method: String,
    /// Under `/control/v1`; a `{x}` is filled from the argument `x`.
    path: String,
    properties: Map<String, Value>,
    required: Vec<String>,
    /// Arguments sent in the query, not in the body.
    query: Vec<String>,
    read_only: bool,
    destructive: bool,
    idempotent: bool,
}

/// A resource, or a template of them, and the route it reads.
#[derive(Debug, Deserialize)]
struct Resource {
    uri: String,
    name: String,
    route: String,
}

/// A JSON-RPC error to answer with.
struct Refusal(i32, String);

/// The control API request a tool call becomes.
#[derive(Debug, PartialEq)]
struct Request {
    path: String,
    body: Option<String>,
}

/// An MCP server for the app behind a [`ControlClient`].
#[derive(Debug)]
pub struct McpServer {
    control: ControlClient,
    version: String,
    table: Table,
}

impl McpServer {
    /// A server that gives `version` as its own.
    pub fn new(control: ControlClient, version: &str) -> Self {
        Self {
            control,
            version: version.to_owned(),
            table: serde_json::from_str(include_str!("tools.json")).expect("tools.json is valid"),
        }
    }

    /// Answers one message; `None` when it wants no answer.
    pub async fn handle(&self, message: &str) -> Option<String> {
        let Ok(Value::Object(message)) = serde_json::from_str(message) else {
            return Some(error_reply(&Value::Null, -32700, "Parse error"));
        };
        // Without a method it is a response, and we ask nothing; without an id, a notification.
        let method = message.get("method").and_then(content_or_null)?;
        let id = message.get("id")?;
        let none = Map::new();
        let params = message.get("params").and_then(Value::as_object);
        let answer = self.dispatch(&method, params.unwrap_or(&none)).await;
        Some(match answer {
            Ok(result) => json!({"jsonrpc": "2.0", "id": id, "result": result}).to_string(),
            Err(Refusal(code, text)) => error_reply(id, code, &text),
        })
    }

    async fn dispatch(&self, method: &str, params: &Map<String, Value>) -> Result<Value, Refusal> {
        Ok(match method {
            "initialize" => {
                let asked = params.get("protocolVersion").and_then(Value::as_str);
                let version = asked.filter(|v| SUPPORTED_VERSIONS.contains(v));
                json!({
                    "protocolVersion": version.unwrap_or(PROTOCOL_VERSION),
                    "capabilities": {
                        "tools": {"listChanged": false},
                        "resources": {"subscribe": false, "listChanged": false},
                    },
                    "serverInfo": {"name": "aive", "title": "The Aive", "version": self.version},
                    "instructions": "Reads and steers a running The Aive desktop app. Approvals are read-only here: they are decided in the app, never through this server.",
                })
            }
            "ping" => json!({}),
            "tools/list" => {
                json!({"tools": self.table.tools.iter().map(Tool::listed).collect::<Vec<_>>()})
            }
            "tools/call" => return self.call_tool(params).await,
            "resources/list" => json!({"resources": listed(&self.table.resources, "uri")}),
            "resources/templates/list" => {
                json!({"resourceTemplates": listed(&self.table.templates, "uriTemplate")})
            }
            "resources/read" => return self.read_resource(params).await,
            _ => return Err(Refusal(-32601, format!("Method not found: {method}"))),
        })
    }

    async fn call_tool(&self, params: &Map<String, Value>) -> Result<Value, Refusal> {
        let name = params
            .get("name")
            .and_then(content_or_null)
            .ok_or_else(|| Refusal(-32602, "name is required".into()))?;
        let tool = self.table.tools.iter().find(|tool| tool.name == name);
        let tool = tool.ok_or_else(|| Refusal(-32602, format!("Unknown tool: {name}")))?;
        let none = Map::new();
        let arguments = params.get("arguments").and_then(Value::as_object);
        let request = match tool.request(arguments.unwrap_or(&none)) {
            Ok(request) => request,
            Err(why) => return Ok(tool_error("invalid_argument", &why)),
        };
        let sent = self.control.send(&tool.method, &request.path, request.body);
        Ok(match sent.await {
            Err(ControlUnreachable(why)) => tool_error("app_unreachable", &why),
            Ok(reply) if is_success(&reply) => {
                json!({"content": [{"type": "text", "text": shown(&reply.body)}], "isError": false})
            }
            Ok(reply) => {
                let (code, message) = refusal_of(&reply);
                let code = code.unwrap_or_else(|| format!("http_{}", reply.status));
                tool_error(&code, &message)
            }
        })
    }

    async fn read_resource(&self, params: &Map<String, Value>) -> Result<Value, Refusal> {
        let uri = params
            .get("uri")
            .and_then(content_or_null)
            .ok_or_else(|| Refusal(-32602, "uri is required".into()))?;
        let fixed = self.table.resources.iter().find(|r| r.uri == uri);
        let route = fixed
            .map(|resource| resource.route.clone())
            .or_else(|| self.table.templates.iter().find_map(|t| t.route_of(&uri)))
            .ok_or_else(|| Refusal(-32002, format!("Resource not found: {uri}")))?;
        let reply = self
            .control
            .send("GET", &route, None)
            .await
            .map_err(|ControlUnreachable(why)| Refusal(-32603, why))?;
        if !is_success(&reply) {
            return Err(Refusal(-32002, refusal_of(&reply).1));
        }
        let text = shown(&reply.body);
        Ok(json!({"contents": [{"uri": uri, "mimeType": "application/json", "text": text}]}))
    }
}

impl Tool {
    fn listed(&self) -> Value {
        let mut hints = json!({"readOnlyHint": self.read_only, "openWorldHint": false});
        if !self.read_only {
            hints["destructiveHint"] = self.destructive.into();
            hints["idempotentHint"] = self.idempotent.into();
        }
        json!({
            "name": self.name,
            "description": self.description,
            "inputSchema": {
                "type": "object",
                "properties": self.properties,
                "required": self.required,
                "additionalProperties": false,
            },
            "annotations": hints,
        })
    }

    /// The request for `arguments`, or what is wrong with them.
    fn request(&self, arguments: &Map<String, Value>) -> Result<Request, String> {
        let unknown: Vec<&str> = arguments
            .keys()
            .filter(|key| !self.properties.contains_key(*key))
            .map(String::as_str)
            .collect();
        if !unknown.is_empty() {
            return Err(format!("Unknown argument(s): {}", unknown.join(", ")));
        }
        // A null provider is a choice: leave it to the app.
        let is_missing = |key: &&String| match arguments.get(*key) {
            None => true,
            Some(value) => value.is_null() && *key != "providerId",
        };
        let missing: Vec<&str> = self
            .required
            .iter()
            .filter(is_missing)
            .map(String::as_str)
            .collect();
        if !missing.is_empty() {
            return Err(format!(
                "Missing required argument(s): {}",
                missing.join(", ")
            ));
        }

        let mut path = String::new();
        let mut in_path = Vec::new();
        let mut rest = self.path.as_str();
        while let Some((before, (key, after))) = rest
            .split_once('{')
            .and_then(|(before, tail)| Some((before, tail.split_once('}')?)))
        {
            let value = arguments.get(key).and_then(content_or_null);
            let value = value.ok_or_else(|| format!("{key} is required"))?;
            let value = segment(&value).ok_or_else(|| format!("{key} is not a usable id"))?;
            path.push_str(before);
            path.push_str(&value);
            in_path.push(key);
            rest = after;
        }
        path.push_str(rest);
        let mut separator = '?';
        for key in &self.query {
            if let Some(value) = arguments.get(key).and_then(content_or_null) {
                let _ = write!(path, "{separator}{key}={}", encode(&value));
                separator = '&';
            }
        }
        if matches!(self.method.as_str(), "GET" | "DELETE") {
            return Ok(Request { path, body: None });
        }
        let mut body: Map<String, Value> = arguments
            .iter()
            .filter(|(key, _)| !in_path.contains(&key.as_str()) && !self.query.contains(key))
            .map(|(key, value)| (key.clone(), value.clone()))
            .collect();
        // The creature id in a path is `creatureId`; in a body it is `id`.
        if self.name == "aive_add_creature" {
            if let Some(id) = body.remove("creatureId") {
                body.insert("id".into(), id);
            }
        }
        Ok(Request {
            path,
            body: Some(Value::Object(body).to_string()),
        })
    }
}

impl Resource {
    /// The route `uri` reads, when it is one of this template's.
    fn route_of(&self, uri: &str) -> Option<String> {
        let (before, after) = self.uri.split_once("{id}")?;
        let id = uri.strip_prefix(before)?.strip_suffix(after)?;
        if id.contains('/') {
            return None;
        }
        Some(self.route.replace("{id}", &segment(id)?))
    }
}

fn listed(resources: &[Resource], uri: &str) -> Vec<Value> {
    resources
        .iter()
        .map(|r| json!({uri: r.uri, "name": r.name, "mimeType": "application/json"}))
        .collect()
}

/// `value` as one segment of a path. Nothing, `.` and `..` are not: a URL parser reads the dots as
/// a step to another route, escaped or not.
fn segment(value: &str) -> Option<String> {
    (!matches!(value, "" | "." | "..")).then(|| encode(value))
}

fn encode(value: &str) -> String {
    let mut out = String::with_capacity(value.len());
    for byte in value.bytes() {
        if byte.is_ascii_alphanumeric() || b"-_.~".contains(&byte) {
            out.push(char::from(byte));
        } else {
            let _ = write!(out, "%{byte:02X}");
        }
    }
    out
}

fn is_success(reply: &ControlReply) -> bool {
    (200..300).contains(&reply.status)
}

/// The answer's `result` as the app wrote it, or the whole body when it is not an envelope.
fn shown(body: &str) -> String {
    #[derive(Deserialize)]
    struct Envelope {
        #[serde(rename = "ok")]
        _ok: bool,
        result: Box<RawValue>,
    }
    serde_json::from_str::<Envelope>(body)
        .map_or_else(|_| body.to_owned(), |e| e.result.get().to_owned())
}

/// The code, when there is one, and the words of a refusal.
fn refusal_of(reply: &ControlReply) -> (Option<String>, String) {
    let body: Value = serde_json::from_str(&reply.body).unwrap_or_default();
    let field = |name: &str| body.get("error")?.get(name).and_then(content_or_null);
    let message = field("message").unwrap_or_else(|| "The app refused the request".into());
    (field("code"), message)
}

fn tool_error(code: &str, message: &str) -> Value {
    let text = json!({"error": code, "message": message}).to_string();
    json!({"content": [{"type": "text", "text": text}], "isError": true})
}

fn error_reply(id: &Value, code: i32, message: &str) -> String {
    json!({"jsonrpc": "2.0", "id": id, "error": {"code": code, "message": message}}).to_string()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn table() -> Table {
        serde_json::from_str(include_str!("tools.json")).unwrap()
    }

    fn request(tool: &str, arguments: Value) -> Result<Request, String> {
        let table = table();
        let tool = table.tools.iter().find(|t| t.name == tool).unwrap();
        tool.request(arguments.as_object().unwrap())
    }

    #[test]
    fn arguments_go_where_the_route_wants_them() {
        let got = request("aive_list_events", json!({"id": "r 1/x", "after": 42}));
        assert_eq!(got.unwrap().path, "/runs/r%201%2Fx/events?after=42");
        let got = request(
            "aive_add_creature",
            json!({"id": "h", "name": "é", "creatureId": "c"}),
        )
        .unwrap();
        assert_eq!(got.path, "/hives/h/creatures");
        let body: Value = serde_json::from_str(&got.body.unwrap()).unwrap();
        assert_eq!(body, json!({"id": "c", "name": "é"}));
        let got = request(
            "aive_set_role_provider",
            json!({"id": "r", "providerId": null}),
        );
        assert_eq!(got.unwrap().body.as_deref(), Some(r#"{"providerId":null}"#));
        let got = request("aive_delete_hive", json!({"id": "h"})).unwrap();
        assert_eq!(got.body, None);
    }

    #[test]
    fn wrong_arguments_are_named() {
        let got = request("aive_get_hive", json!({"id": "h", "approve": true}));
        assert!(got.unwrap_err().contains("approve"));
        let got = request("aive_get_hive", json!({"id": null}));
        assert!(got.unwrap_err().contains("Missing"));
        assert!(request("aive_get_hive", json!({"id": ["h"]})).is_err());
    }

    #[test]
    fn an_id_cannot_step_to_another_route() {
        for id in ["", ".", ".."] {
            let got = request("aive_remove_creature", json!({"id": "h", "creatureId": id}));
            assert!(got.is_err(), "{id:?}");
        }
        let table = table();
        let route = |uri: &str| table.templates.iter().find_map(|t| t.route_of(uri));
        assert_eq!(
            route("aive://runs/a b/events").unwrap(),
            "/runs/a%20b/events"
        );
        assert_eq!(route("aive://hives/a/b"), None);
        assert_eq!(route("aive://hives/.."), None);
        assert_eq!(route("aive://hives/"), None);
    }

    #[test]
    fn no_tool_decides_an_approval() {
        for tool in table().tools {
            for word in ["approve", "reject", "decide", "release", "allow", "deny"] {
                assert!(!tool.name.contains(word), "{}", tool.name);
            }
            assert!(!tool.path.ends_with("/approve"), "{}", tool.name);
            for key in &tool.required {
                assert!(tool.properties.contains_key(key), "{} {key}", tool.name);
            }
        }
    }

    #[test]
    fn an_answer_is_shown_as_the_app_wrote_it() {
        let body = r#"{"ok":true,"result":{"z":1.0,"a":[ 2 ]}}"#;
        assert_eq!(shown(body), r#"{"z":1.0,"a":[ 2 ]}"#);
        assert_eq!(shown("plain"), "plain");
        assert_eq!(shown(r#"{"n":1}"#), r#"{"n":1}"#);
    }
}
