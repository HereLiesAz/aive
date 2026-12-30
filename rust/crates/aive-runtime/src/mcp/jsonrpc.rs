//! JSON-RPC 2.0 framing for MCP messages. Ports `McpJsonRpc` (`McpJsonRpc.kt`),
//! keeping its quirks: an `id` is any primitive (including `null`), a request
//! is a message with both an id and a `method`, and a string id matches a
//! number id when it spells the same integer.

use serde::de::{Deserialize, Deserializer, IgnoredAny, MapAccess, Visitor};
use serde_json::value::RawValue;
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

/// What routing one line needs to know, read without building the message: the
/// line itself goes on to whoever parses it. So a big answer is not held twice,
/// and nothing in its payload (depth, odd escapes) can make it unreadable here.
#[derive(Debug, Default)]
pub(super) struct Envelope {
    id: Option<Box<RawValue>>,
    method: Option<Box<RawValue>>,
    /// True when it has a `result` or an `error`.
    answers: bool,
}

impl Envelope {
    /// The envelope of `text`, or `None` when it is not a JSON object.
    pub(super) fn read(text: &str) -> Option<Self> {
        serde_json::from_str(text).ok()
    }

    /// The id as it was written, when it is a primitive (see [`id_of`]).
    pub(super) fn raw_id(&self) -> Option<&RawValue> {
        self.id
            .as_deref()
            .filter(|id| !id.get().starts_with(['{', '[']))
    }

    /// The id as a whole number, when it is or spells one.
    pub(super) fn numeric_id(&self) -> Option<i64> {
        id_as_i64(&serde_json::from_str(self.raw_id()?.get()).ok()?)
    }

    /// As [`is_request`].
    pub(super) fn is_request(&self) -> bool {
        self.raw_id().is_some() && self.method.is_some()
    }

    /// As [`is_response_to`].
    pub(super) fn is_response_to(&self, id: i64) -> bool {
        self.answers && self.method.is_none() && self.numeric_id() == Some(id)
    }

    /// True when the method is `name`.
    pub(super) fn is_method(&self, name: &str) -> bool {
        self.method
            .as_deref()
            .and_then(|m| serde_json::from_str::<String>(m.get()).ok())
            .is_some_and(|m| m == name)
    }
}

impl<'de> Deserialize<'de> for Envelope {
    fn deserialize<D: Deserializer<'de>>(deserializer: D) -> Result<Self, D::Error> {
        struct Fields;
        impl<'de> Visitor<'de> for Fields {
            type Value = Envelope;
            fn expecting(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
                f.write_str("a JSON object")
            }
            fn visit_map<A: MapAccess<'de>>(self, mut map: A) -> Result<Envelope, A::Error> {
                let mut envelope = Envelope::default();
                while let Some(key) = map.next_key::<String>()? {
                    match key.as_str() {
                        "id" => envelope.id = Some(map.next_value()?),
                        "method" => envelope.method = Some(map.next_value()?),
                        other => {
                            envelope.answers |= matches!(other, "result" | "error");
                            map.next_value::<IgnoredAny>()?;
                        }
                    }
                }
                Ok(envelope)
            }
        }
        deserializer.deserialize_map(Fields)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn an_envelope_reads_what_the_whole_message_would_say() {
        for text in [
            r#"{"jsonrpc":"2.0","id":3,"result":{}}"#,
            r#"{"id":"3","error":{"code":1}}"#,
            r#"{"id":null,"method":"ping"}"#,
            r#"{"id":{},"method":"ping"}"#,
            r#"{"id":"a-b","method":"x"}"#,
            r#"{"method":"notifications/progress","params":{"id":9}}"#,
            r#"{"id":1,"id":2}"#,
        ] {
            let (e, v) = (Envelope::read(text).unwrap(), parse(text).unwrap());
            assert_eq!(e.is_request(), is_request(&v), "{text}");
            assert_eq!(e.raw_id().is_some(), id_of(&v).is_some(), "{text}");
            assert_eq!(e.numeric_id(), id_of(&v).and_then(id_as_i64), "{text}");
            assert_eq!(e.is_response_to(3), is_response_to(&v, 3), "{text}");
        }
        assert!(Envelope::read(r#"{"id":1,"method":"ping"}"#)
            .unwrap()
            .is_method("ping"));
        assert!(!Envelope::read(r#"{"id":1,"method":"pin"}"#)
            .unwrap()
            .is_method("ping"));
        for text in ["not json", "[1,2]", "3", "", r#"{"id":1"#] {
            assert!(Envelope::read(text).is_none(), "{text}");
        }
    }

    #[test]
    fn a_payload_rust_could_not_hold_does_not_hide_the_id() {
        let deep = format!(
            r#"{{"id":4,"result":{}{}}}"#,
            "[".repeat(5_000),
            "]".repeat(5_000)
        );
        assert_eq!(Envelope::read(&deep).unwrap().numeric_id(), Some(4));
        let half = r#"{"id":5,"result":"\ud83d"}"#;
        assert_eq!(Envelope::read(half).unwrap().numeric_id(), Some(5));
    }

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
