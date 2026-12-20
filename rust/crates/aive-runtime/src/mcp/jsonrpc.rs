//! JSON-RPC 2.0 framing for MCP messages. Ports `McpJsonRpc` (`McpJsonRpc.kt`),
//! keeping its quirks: an `id` is any primitive (including `null`), a request
//! is a message with both an id and a `method`, and a string id matches a
//! number id when it spells the same integer.

use serde_json::{json, Map, Value};

/// A JSON-RPC error the server returned (`McpRpcException`).
#[derive(Clone, Debug, PartialEq)]
pub struct RpcError {
    /// The JSON-RPC error code (0 when the error object was malformed).
    pub code: i32,
    /// The message text.
    pub message: String,
    /// The error's `data`, when it had any.
    pub data: Option<Value>,
}

/// A request message.
pub fn request(id: i64, method: &str, params: Option<Value>) -> Value {
    let mut m = Map::new();
    m.insert("jsonrpc".into(), json!("2.0"));
    m.insert("id".into(), json!(id));
    m.insert("method".into(), json!(method));
    if let Some(p) = params {
        m.insert("params".into(), p);
    }
    Value::Object(m)
}

/// A notification message (no id).
pub fn notification(method: &str, params: Option<Value>) -> Value {
    let mut m = Map::new();
    m.insert("jsonrpc".into(), json!("2.0"));
    m.insert("method".into(), json!(method));
    if let Some(p) = params {
        m.insert("params".into(), p);
    }
    Value::Object(m)
}

/// One message, or `None` when `text` is not a JSON object.
pub fn parse(text: &str) -> Option<Value> {
    serde_json::from_str::<Value>(text)
        .ok()
        .filter(Value::is_object)
}

/// The id of a request or response; `None` for a notification. Any primitive
/// counts, `null` included, as in Kotlin (`as? JsonPrimitive`).
pub fn id_of(message: &Value) -> Option<&Value> {
    message
        .get("id")
        .filter(|v| !v.is_object() && !v.is_array())
}

/// True when the message carries an id and a method.
pub fn is_request(message: &Value) -> bool {
    id_of(message).is_some() && message.get("method").is_some()
}

/// The text of a primitive, as Kotlin's `contentOrNull` reads it; `None` for
/// `null` and for non-primitives.
pub(super) fn content_or_null(v: &Value) -> Option<String> {
    match v {
        Value::String(s) => Some(s.clone()),
        Value::Number(n) => Some(n.to_string()),
        Value::Bool(b) => Some(b.to_string()),
        _ => None,
    }
}

/// An id read as a whole number: a number, or a string that spells one.
pub(super) fn id_as_i64(id: &Value) -> Option<i64> {
    match id {
        Value::Number(n) => n.as_i64(),
        Value::String(s) => s.parse::<i64>().ok(),
        _ => None,
    }
}

/// True when `message` is the response (result or error) to request `id`.
pub fn is_response_to(message: &Value, id: i64) -> bool {
    let Some(message_id) = id_of(message) else {
        return false;
    };
    if message.get("method").is_some() {
        return false;
    }
    if message.get("result").is_none() && message.get("error").is_none() {
        return false;
    }
    id_as_i64(message_id) == Some(id)
        || content_or_null(message_id).as_deref() == Some(&id.to_string())
}

/// The error carried by `message`, if it is an error response.
pub fn error_of(message: &Value) -> Option<RpcError> {
    let error = message.get("error")?.as_object()?;
    let code = error.get("code").and_then(|c| match c {
        Value::Number(n) => n.as_i64().and_then(|n| i32::try_from(n).ok()),
        Value::String(s) => s.parse::<i32>().ok(),
        _ => None,
    });
    let Some(code) = code else {
        return Some(RpcError {
            code: 0,
            message: "malformed JSON-RPC error".into(),
            data: None,
        });
    };
    let text = error
        .get("message")
        .and_then(content_or_null)
        .unwrap_or_else(|| format!("error {code}"));
    Some(RpcError {
        code,
        message: text,
        data: error.get("data").cloned(),
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Mirrors `McpJsonRpcTest.framesRequestsAndNotifications`.
    #[test]
    fn frames_requests_and_notifications() {
        let r = request(7, "tools/list", Some(json!({"cursor": "c1"})));
        assert_eq!(r["jsonrpc"], "2.0");
        assert_eq!(r["id"], 7);
        assert_eq!(r["method"], "tools/list");
        assert_eq!(r["params"]["cursor"], "c1");
        assert!(is_request(&r));

        let n = notification("notifications/initialized", None);
        assert!(n.get("id").is_none());
        assert!(n.get("params").is_none());
        assert!(!is_request(&n));
    }

    /// Mirrors `McpJsonRpcTest.matchesResponsesByNumericOrStringIdAndReadsErrors`, same documents.
    #[test]
    fn matches_responses_by_numeric_or_string_id_and_reads_errors() {
        let numeric = parse(r#"{"jsonrpc":"2.0","id":3,"result":{}}"#).unwrap();
        let string = parse(r#"{"jsonrpc":"2.0","id":"3","error":{"code":-32022,"message":"Unsupported protocol version","data":{"supported":["2025-11-25"]}}}"#).unwrap();
        let note =
            parse(r#"{"jsonrpc":"2.0","method":"notifications/progress","params":{}}"#).unwrap();

        assert!(is_response_to(&numeric, 3));
        assert!(is_response_to(&string, 3));
        assert!(!is_response_to(&numeric, 4));
        assert!(!is_response_to(&note, 3));
        assert!(error_of(&numeric).is_none());
        let e = error_of(&string).unwrap();
        assert_eq!(e.code, -32022);
        assert_eq!(e.message, "Unsupported protocol version");
        assert!(e.data.is_some());
        assert!(parse("not json").is_none());
        assert!(parse("[1,2]").is_none());
    }

    #[test]
    fn malformed_errors_and_quirks_follow_kotlin() {
        let bad = parse(r#"{"id":1,"error":{"message":"x"}}"#).unwrap();
        let e = error_of(&bad).unwrap();
        assert_eq!(
            (e.code, e.message.as_str()),
            (0, "malformed JSON-RPC error")
        );
        let nomsg = parse(r#"{"id":1,"error":{"code":5}}"#).unwrap();
        assert_eq!(error_of(&nomsg).unwrap().message, "error 5");
        // A null id is a primitive, so a message with a method is a request.
        let null_id = parse(r#"{"id":null,"method":"ping"}"#).unwrap();
        assert!(is_request(&null_id));
        let object_id = parse(r#"{"id":{},"method":"ping"}"#).unwrap();
        assert!(!is_request(&object_id));
    }
}
