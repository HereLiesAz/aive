//! The way to a running app: requests to its control API over loopback HTTP
//! (`docs/MCP.md`). What Kotlin's `HttpControlTransport` and `BridgeConfig` do. The token is read
//! from its file on every request, so a new token needs no restart, and goes only into the
//! `Authorization` header, never into a message. The address must be this computer's.

use crate::llm::client::{build_client, HttpClient};
use reqwest::header::{HeaderValue, AUTHORIZATION, CONNECTION, CONTENT_TYPE};
use reqwest::{Method, Url};
use serde_json::Value;
use std::fmt;
use std::path::{Path, PathBuf};
use std::time::Duration;

const DEFAULT_URL: &str = "http://127.0.0.1:41242";
/// A draft asks a provider.
const TIMEOUT: Duration = Duration::from_secs(5 * 60);

/// What the control API answered.
#[derive(Clone, Debug, PartialEq, Eq)]
pub(super) struct ControlReply {
    pub(super) status: u16,
    pub(super) body: String,
}

/// The app could not be asked; the text says what to do about it.
#[derive(Clone, Debug, PartialEq, Eq)]
pub(super) struct ControlUnreachable(pub(super) String);

/// Where the token is.
enum Token {
    Given(String),
    File(PathBuf),
}

/// A client of one app's control API.
pub struct ControlClient {
    base: String,
    token: Token,
    http: HttpClient,
}

impl fmt::Debug for ControlClient {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("ControlClient")
            .field("base", &self.base)
            .finish_non_exhaustive()
    }
}

impl ControlClient {
    /// Finds the app: `AIVE_CONTROL_URL`, `AIVE_CONTROL_TOKEN_FILE` and `AIVE_CONTROL_TOKEN` first,
    /// then the `control.json` the app writes under `home`, then the usual address and file.
    /// Refuses an address that is not on this computer.
    pub fn find(env: impl Fn(&str) -> Option<String>, home: &Path) -> Result<Self, String> {
        let env = |name: &str| env(name).filter(|value| !value.trim().is_empty());
        if env("AIVE_REMOTE_HOST").is_some() {
            return Err("AIVE_REMOTE_HOST is set, and this program reaches only The Aive on this computer. Use the aive-mcp bridge to join from another one.".into());
        }
        let folder = home.join(".aive").join("control");
        let written: Value = std::fs::read_to_string(folder.join("control.json"))
            .ok()
            .and_then(|text| serde_json::from_str(&text).ok())
            .unwrap_or_default();
        let written = |field: &str| written.get(field)?.as_str().map(str::to_owned);
        let base = env("AIVE_CONTROL_URL")
            .or_else(|| written("url"))
            .unwrap_or_else(|| DEFAULT_URL.into());
        if !is_this_computer(&base) {
            return Err("The control API address must be on this computer (127.0.0.1)".into());
        }
        let token = match env("AIVE_CONTROL_TOKEN") {
            Some(token) => Token::Given(token),
            None => Token::File(
                env("AIVE_CONTROL_TOKEN_FILE")
                    .or_else(|| written("tokenFile"))
                    .map_or_else(|| folder.join("control-token"), PathBuf::from),
            ),
        };
        Ok(Self {
            base: base.trim_end_matches('/').to_owned(),
            token,
            http: build_client().map_err(|e| e.to_string())?,
        })
    }

    /// Sends one request to `path` under `/control/v1`. A refusal is a reply with its status.
    pub(super) async fn send(
        &self,
        method: &str,
        path: &str,
        body: Option<String>,
    ) -> Result<ControlReply, ControlUnreachable> {
        let away = |_| {
            ControlUnreachable(format!(
                "The Aive is not reachable at {}. Is it running with its control API on?",
                self.base
            ))
        };
        let method = Method::from_bytes(method.as_bytes()).expect("a method from the tool table");
        let url = format!("{}/control/v1{path}", self.base);
        let request = self
            .http
            .request(method, url)
            .timeout(TIMEOUT)
            .header(AUTHORIZATION, self.authorization()?)
            .header(CONTENT_TYPE, "application/json")
            // Between requests nothing here watches a kept connection, and the app may close it.
            .header(CONNECTION, "close")
            .body(body.unwrap_or_default());
        let response = request.send().await.map_err(away)?;
        let status = response.status().as_u16();
        let body = response.text().await.map_err(away)?;
        Ok(ControlReply { status, body })
    }

    fn authorization(&self) -> Result<HeaderValue, ControlUnreachable> {
        let token = match &self.token {
            Token::Given(token) => token.clone(),
            Token::File(file) => std::fs::read_to_string(file).unwrap_or_default(),
        };
        let token = token.trim();
        if token.is_empty() {
            return Err(ControlUnreachable(
                "No control token found. Start The Aive with its control API on, or set AIVE_CONTROL_TOKEN_FILE.".into(),
            ));
        }
        let mut value = HeaderValue::from_str(&format!("Bearer {token}")).map_err(|_| {
            ControlUnreachable("The control token file does not hold a usable token.".into())
        })?;
        value.set_sensitive(true);
        Ok(value)
    }
}

/// True for a plain `http` address on this computer.
fn is_this_computer(address: &str) -> bool {
    Url::parse(address).is_ok_and(|url| {
        url.scheme() == "http"
            && url.username().is_empty()
            && matches!(url.host_str(), Some("127.0.0.1" | "localhost" | "[::1]"))
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_this_computer_is_an_address() {
        for good in [
            DEFAULT_URL,
            "http://localhost:1/",
            "http://[::1]:41242",
            "HTTP://127.0.0.1",
        ] {
            assert!(is_this_computer(good), "{good}");
        }
        for bad in [
            "http://192.168.1.4:41242",
            "https://127.0.0.1",
            "http://127.0.0.1.example.com",
            "http://127.0.0.1@example.com",
            "http://user@127.0.0.1",
            "127.0.0.1:41242",
            "",
        ] {
            assert!(!is_this_computer(bad), "{bad}");
        }
    }

    #[test]
    fn another_computer_is_refused_rather_than_answered_from_this_one() {
        let env = |name: &str| (name == "AIVE_REMOTE_HOST").then(|| "laptop".to_owned());
        assert!(ControlClient::find(env, Path::new("/nowhere")).is_err());
    }
}
