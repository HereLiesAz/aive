//! The way to a running app: requests to its control API over loopback HTTP
//! (`docs/MCP.md`). What Kotlin's `HttpControlTransport` and `BridgeConfig` do. The token is read
//! from its file on every request, so a new token needs no restart, and goes only into the
//! `Authorization` header, never into a message. The address must be this computer's.

use super::desk_key::Check;
use crate::llm::client::{build_client, HttpClient};
use reqwest::header::{HeaderValue, AUTHORIZATION, CONNECTION, CONTENT_TYPE};
use reqwest::{Method, Url};
use serde_json::Value;
use std::fmt;
use std::path::{Path, PathBuf};
use std::time::Duration;

const DEFAULT_URL: &str = "http://127.0.0.1:41242";
/// `aive serve`'s own port.
const SERVE_URL: &str = "http://127.0.0.1:41246";
/// The header that carries the keeper desk's credential.
const DESK_HEADER: &str = "x-aive-desk";
/// A draft asks a provider.
const TIMEOUT: Duration = Duration::from_secs(5 * 60);

/// What the control API answered.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct ControlReply {
    /// The HTTP status.
    pub status: u16,
    /// The body as the app wrote it.
    pub body: String,
}

/// The app could not be asked; the text says what to do about it.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct ControlUnreachable(pub String);

/// What a terminal passphrase did.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Unlock {
    /// The desk and the keeper's routes are open to this client.
    Open,
    /// Not the passphrase.
    Wrong,
    /// The app has none set.
    NoneSet,
}

/// Where the token is.
enum Token {
    Given(String),
    File(PathBuf),
}

/// A client of one app's control API.
pub struct ControlClient {
    base: String,
    token: Token,
    /// Where the app keeps its check of the passphrase, for the keeper's own terminal only.
    desk: Option<PathBuf>,
    /// The desk key, once the passphrase has made it.
    key: Option<HeaderValue>,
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
        Self::find_app(env, home, false)
    }

    /// [`Self::find`] for the keeper's own terminal: it also knows where the
    /// app keeps the second credential (`AIVE_CONTROL_DESK_CHECK_FILE`, then
    /// `control.json`), which the keeper routes demand. The MCP server uses
    /// [`Self::find`] and never has it.
    pub fn find_keeper(env: impl Fn(&str) -> Option<String>, home: &Path) -> Result<Self, String> {
        Self::find_app(env, home, true)
    }

    fn find_app(
        env: impl Fn(&str) -> Option<String>,
        home: &Path,
        keeper: bool,
    ) -> Result<Self, String> {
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
        let token = match env("AIVE_CONTROL_TOKEN") {
            Some(token) => Token::Given(token),
            None => Token::File(
                env("AIVE_CONTROL_TOKEN_FILE")
                    .or_else(|| written("tokenFile"))
                    .map_or_else(|| folder.join("control-token"), PathBuf::from),
            ),
        };
        let desk = keeper.then(|| {
            env("AIVE_CONTROL_DESK_CHECK_FILE")
                .or_else(|| written("deskCheckFile"))
                .map_or_else(|| folder.join("desk-check"), PathBuf::from)
        });
        Self::at(&base, token, desk)
    }

    /// Finds `aive serve` instead of the desktop app, as `aive desk` does:
    /// `AIVE_HEADLESS_CONTROL_URL`, `AIVE_HEADLESS_TOKEN_FILE` and
    /// `AIVE_HEADLESS_DESK_CHECK_FILE`, then the `control.json` under
    /// `AIVE_HEADLESS_HOME` or `home/.aive/headless`.
    pub fn find_serve(env: impl Fn(&str) -> Option<String>, home: &Path) -> Result<Self, String> {
        let env = |name: &str| env(name).filter(|value| !value.trim().is_empty());
        let folder = env("AIVE_HEADLESS_HOME")
            .map_or_else(|| home.join(".aive").join("headless"), PathBuf::from)
            .join("control");
        let written: Value = std::fs::read_to_string(folder.join("control.json"))
            .ok()
            .and_then(|text| serde_json::from_str(&text).ok())
            .unwrap_or_default();
        let written = |field: &str| written.get(field)?.as_str().map(str::to_owned);
        let file = |name: &str, field: &str, fallback: &str| {
            env(name)
                .or_else(|| written(field))
                .map_or_else(|| folder.join(fallback), PathBuf::from)
        };
        let base = env("AIVE_HEADLESS_CONTROL_URL")
            .or_else(|| written("url"))
            .unwrap_or_else(|| SERVE_URL.into());
        let token = Token::File(file(
            "AIVE_HEADLESS_TOKEN_FILE",
            "tokenFile",
            "control-token",
        ));
        let desk = file(
            "AIVE_HEADLESS_DESK_CHECK_FILE",
            "deskCheckFile",
            "desk-check",
        );
        Self::at(&base, token, Some(desk))
    }

    fn at(base: &str, token: Token, desk: Option<PathBuf>) -> Result<Self, String> {
        if !is_this_computer(base) {
            return Err("The control API address must be on this computer (127.0.0.1)".into());
        }
        Ok(Self {
            base: base.trim_end_matches('/').to_owned(),
            token,
            desk,
            key: None,
            http: build_client().map_err(|e| e.to_string())?,
        })
    }

    /// True where this client looks for a desk and the app has a passphrase set for it.
    pub fn passphrase_set(&self) -> bool {
        self.check().is_some()
    }

    /// Makes the desk key from what the keeper typed; it is kept in memory only.
    pub fn unlock(&mut self, passphrase: &str) -> Unlock {
        let Some(check) = self.check() else {
            return Unlock::NoneSet;
        };
        let opened = check
            .key(passphrase)
            .and_then(|key| HeaderValue::from_str(&key).ok());
        match opened {
            Some(mut key) => {
                key.set_sensitive(true);
                self.key = Some(key);
                Unlock::Open
            }
            None => Unlock::Wrong,
        }
    }

    /// The desk key, once the passphrase has made it: for the keeper's own
    /// terminal to hand to an engine it started, over that engine's input.
    pub fn desk_key(&self) -> Option<&str> {
        self.key.as_ref().and_then(|key| key.to_str().ok())
    }

    /// Takes a desk key made before, for an engine started again by the same
    /// terminal.
    pub fn hold_desk_key(&mut self, key: &str) -> Result<(), String> {
        let mut key = HeaderValue::from_str(key).map_err(|e| e.to_string())?;
        key.set_sensitive(true);
        self.key = Some(key);
        Ok(())
    }

    fn check(&self) -> Option<Check> {
        let text = std::fs::read_to_string(self.desk.as_deref()?).ok()?;
        Check::parse(&text)
    }

    /// Sends one request to `path` under `/control/v1`. A refusal is a reply with its status.
    pub async fn send(
        &self,
        method: &str,
        path: &str,
        body: Option<String>,
    ) -> Result<ControlReply, ControlUnreachable> {
        self.request(method, path, body, false).await
    }

    /// [`Self::send`] with the desk's credential, for the `/desk` routes.
    pub async fn send_desk(
        &self,
        method: &str,
        path: &str,
        body: Option<String>,
    ) -> Result<ControlReply, ControlUnreachable> {
        self.request(method, path, body, true).await
    }

    async fn request(
        &self,
        method: &str,
        path: &str,
        body: Option<String>,
        desk: bool,
    ) -> Result<ControlReply, ControlUnreachable> {
        let away = |_| {
            ControlUnreachable(format!(
                "The Aive is not reachable at {}. Is it running with its control API on?",
                self.base
            ))
        };
        let method = Method::from_bytes(method.as_bytes())
            .map_err(|_| ControlUnreachable(format!("not a request method: {method}")))?;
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
        let request = match desk {
            true => request.header(DESK_HEADER, self.desk_credential()?),
            false => request,
        };
        let response = request.send().await.map_err(away)?;
        let status = response.status().as_u16();
        let body = response.text().await.map_err(away)?;
        Ok(ControlReply { status, body })
    }

    fn desk_credential(&self) -> Result<HeaderValue, ControlUnreachable> {
        self.key.clone().ok_or_else(|| {
            ControlUnreachable(
                "This needs the terminal passphrase, set in the app or with 'aive desk --set-passphrase'.".into(),
            )
        })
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
    fn serve_is_found_by_what_it_wrote_and_its_desk_unlocks() {
        let home = std::env::temp_dir().join(format!("aive-serve-find-{}", std::process::id()));
        let folder = home.join(".aive").join("headless").join("control");
        std::fs::create_dir_all(&folder).unwrap();
        std::fs::write(
            folder.join("control.json"),
            r#"{"url":"http://127.0.0.1:5005/"}"#,
        )
        .unwrap();
        let found = ControlClient::find_serve(|_| None, &home).unwrap();
        assert_eq!(found.base, "http://127.0.0.1:5005");
        assert!(!found.passphrase_set());
        let mut found = found;
        assert_eq!(found.unlock("anything"), Unlock::NoneSet);
        std::fs::write(
            folder.join("desk-check"),
            crate::mcp::desk_key::tests::VECTOR,
        )
        .unwrap();
        assert!(found.passphrase_set());
        assert_eq!(found.unlock("not it at all"), Unlock::Wrong);
        assert!(found.desk_credential().is_err());
        assert_eq!(found.unlock("the crows know my name é"), Unlock::Open);
        assert!(found.desk_credential().is_ok());
        assert!(found.desk_key().is_some_and(|key| !key.is_empty()));
        // Only the keeper's terminal looks for the key.
        assert!(!ControlClient::find(|_| None, &home)
            .unwrap()
            .passphrase_set());
        let far = |name: &str| {
            (name == "AIVE_HEADLESS_CONTROL_URL").then(|| "http://10.0.0.1:1".to_owned())
        };
        assert!(ControlClient::find_serve(far, &home).is_err());
        let _ = std::fs::remove_dir_all(home);
    }

    #[test]
    fn another_computer_is_refused_rather_than_answered_from_this_one() {
        let env = |name: &str| (name == "AIVE_REMOTE_HOST").then(|| "laptop".to_owned());
        assert!(ControlClient::find(env, Path::new("/nowhere")).is_err());
    }
}
