//! Google sign-in and the app's folder in Google Drive: what is asked of Google, what its answers mean, and which of the
//! files there belong to whom (`docs/Google-Drive.md`). Pure: the network, the random numbers and the hashing stay in Kotlin.

/// The one thing asked for: the app's own hidden folder in Drive. Nothing else in the account can be read with it.
pub const DRIVE_APP_DATA_SCOPE: &str = "https://www.googleapis.com/auth/drive.appdata";

const AUTHORIZATION_ENDPOINT: &str = "https://accounts.google.com/o/oauth2/v2/auth";

/// A token is replaced this long before Google would stop taking it.
const TOKEN_MARGIN_SECONDS: u64 = 60;

/// The page that asks the user, for a desktop app: a code back to a loopback address, bound to this attempt by a PKCE
/// challenge (S256) and by `state`.
pub fn authorization_url(
    client_id: &str,
    redirect_uri: &str,
    challenge: &str,
    state: &str,
) -> String {
    let query = [
        ("client_id", client_id),
        ("redirect_uri", redirect_uri),
        ("response_type", "code"),
        ("scope", DRIVE_APP_DATA_SCOPE),
        ("code_challenge", challenge),
        ("code_challenge_method", "S256"),
        ("state", state),
    ]
    .iter()
    .map(|(key, value)| format!("{key}={}", percent_encode(value)))
    .collect::<Vec<_>>()
    .join("&");
    format!("{AUTHORIZATION_ENDPOINT}?{query}")
}

/// What a request on the loopback address is.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Redirect {
    /// Google's answer to this attempt, with the code to exchange.
    Code(String),
    /// Google's answer to this attempt: no, with its reason.
    Refused(String),
    /// Anything else: another path, or not this attempt's `state`. It ends nothing.
    NotOurs,
}

/// Reads `target`, a request's path and query as sent (`/?code=...&state=...`). Only the root path carrying this attempt's
/// `state` is an answer, so no other request can end the sign-in or slip a code into it.
pub fn read_redirect(target: &str, state: &str) -> Redirect {
    let Some((path, query)) = target.split_once('?') else {
        return Redirect::NotOurs;
    };
    if path != "/" || state.is_empty() {
        return Redirect::NotOurs;
    }
    let value = |wanted: &str| {
        query.split('&').find_map(|pair| {
            let (key, value) = pair.split_once('=')?;
            (percent_decode(key) == wanted).then(|| percent_decode(value))
        })
    };
    if value("state").as_deref() != Some(state) {
        return Redirect::NotOurs;
    }
    if let Some(error) = value("error") {
        return Redirect::Refused(error);
    }
    match value("code") {
        Some(code) if !code.is_empty() => Redirect::Code(code),
        _ => Redirect::NotOurs,
    }
}

/// The fields of the token endpoint's reply that decide anything.
#[derive(Clone, Debug, Default)]
pub struct TokenReply {
    /// `access_token`.
    pub access_token: Option<String>,
    /// `refresh_token`.
    pub refresh_token: Option<String>,
    /// `expires_in`, in seconds.
    pub expires_in: Option<u64>,
    /// `scope`: what was granted, space separated.
    pub scope: Option<String>,
    /// `error`.
    pub error: Option<String>,
    /// `error_description`.
    pub error_description: Option<String>,
}

/// What the token endpoint's reply comes to.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum TokenOutcome {
    /// A token to use for `fresh_seconds` from now.
    Granted {
        /// The token a request carries.
        access_token: String,
        /// The token that gets the next one; sent with a sign-in, not with a refresh.
        refresh_token: Option<String>,
        /// How long to go on using the access token.
        fresh_seconds: u64,
    },
    /// Signed in, but the user left the Drive box unticked.
    ScopeNotGranted,
    /// The kept token is no longer taken: sign in again.
    SignedOut,
    /// Anything else, in Google's words.
    Failed(String),
}

/// Reads the token endpoint's reply to a sign-in or a refresh.
pub fn read_token_reply(status: u16, reply: &TokenReply) -> TokenOutcome {
    if (200..300).contains(&status) {
        let Some(access_token) = reply.access_token.clone().filter(|t| !t.is_empty()) else {
            return TokenOutcome::Failed("Google sent no token".to_string());
        };
        if let Some(scope) = &reply.scope {
            if !scope.split_whitespace().any(|s| s == DRIVE_APP_DATA_SCOPE) {
                return TokenOutcome::ScopeNotGranted;
            }
        }
        return TokenOutcome::Granted {
            access_token,
            refresh_token: reply.refresh_token.clone().filter(|t| !t.is_empty()),
            fresh_seconds: reply
                .expires_in
                .unwrap_or(0)
                .saturating_sub(TOKEN_MARGIN_SECONDS),
        };
    }
    if reply.error.as_deref() == Some("invalid_grant") {
        return TokenOutcome::SignedOut;
    }
    TokenOutcome::Failed(
        reply
            .error_description
            .clone()
            .or_else(|| reply.error.clone())
            .unwrap_or_else(|| format!("HTTP {status}")),
    )
}

/// A file in the app's folder in Drive, as Drive lists it.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct DriveFile {
    /// Drive's id.
    pub id: String,
    /// Its name.
    pub name: String,
    /// `modifiedTime`, RFC 3339 in UTC as Drive writes it, so that text order is time order.
    pub modified: String,
}

const SYNC_PREFIX: &str = "sync-";
const BACKUP_PREFIX: &str = "backup-";
const SUFFIX: &str = ".aive-memory";

/// The sync file only the device `device` writes. Drive has no "write only if unchanged", so devices do not share a file.
pub fn sync_file_name(device: &str) -> String {
    format!("{SYNC_PREFIX}{device}{SUFFIX}")
}

/// The backup file only the device `device` writes.
pub fn backup_file_name(device: &str) -> String {
    format!("{BACKUP_PREFIX}{device}{SUFFIX}")
}

fn newest_first(mut files: Vec<DriveFile>) -> Vec<DriveFile> {
    files.sort_by(|a, b| b.modified.cmp(&a.modified).then_with(|| a.id.cmp(&b.id)));
    files
}

fn named(files: &[DriveFile], prefix: &str) -> Vec<DriveFile> {
    newest_first(
        files
            .iter()
            .filter(|f| f.name.starts_with(prefix) && f.name.ends_with(SUFFIX))
            .cloned()
            .collect(),
    )
}

/// The sync files there, taken apart for one device.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct SyncFiles {
    /// The one this device writes: the newest of its name.
    pub own: Option<DriveFile>,
    /// Every other sync file, brought in but never written. A spare of this device's own name is one of them.
    pub others: Vec<DriveFile>,
}

/// Which of `files` are sync files, and which of them is `device`'s to write.
pub fn sync_files(files: &[DriveFile], device: &str) -> SyncFiles {
    let mine = sync_file_name(device);
    let mut others = named(files, SYNC_PREFIX);
    let own = others
        .iter()
        .position(|f| f.name == mine)
        .map(|at| others.remove(at));
    SyncFiles { own, others }
}

/// The backups among `files`, newest first. Restoring brings in every one, by the import's rules: only additions.
pub fn backup_files(files: &[DriveFile]) -> Vec<DriveFile> {
    named(files, BACKUP_PREFIX)
}

/// Everything but the unreserved characters of RFC 3986 is escaped.
fn percent_encode(value: &str) -> String {
    let mut out = String::with_capacity(value.len());
    for byte in value.bytes() {
        if byte.is_ascii_alphanumeric() || matches!(byte, b'-' | b'.' | b'_' | b'~') {
            out.push(byte as char);
        } else {
            out.push_str(&format!("%{byte:02X}"));
        }
    }
    out
}

/// `application/x-www-form-urlencoded`: `+` is a space; a `%` with no two hex digits after it stays as it is.
fn percent_decode(value: &str) -> String {
    let bytes = value.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut at = 0;
    while at < bytes.len() {
        match bytes[at] {
            b'+' => out.push(b' '),
            b'%' => {
                let hex = |i: usize| bytes.get(i).and_then(|b| (*b as char).to_digit(16));
                match (hex(at + 1), hex(at + 2)) {
                    (Some(high), Some(low)) => {
                        out.push((high * 16 + low) as u8);
                        at += 2;
                    }
                    _ => out.push(b'%'),
                }
            }
            byte => out.push(byte),
        }
        at += 1;
    }
    String::from_utf8_lossy(&out).into_owned()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn file(id: &str, name: &str, modified: &str) -> DriveFile {
        DriveFile {
            id: id.to_string(),
            name: name.to_string(),
            modified: modified.to_string(),
        }
    }

    #[test]
    fn the_page_asked_for_carries_pkce_state_and_the_one_scope() {
        let url = authorization_url(
            "id.apps.googleusercontent.com",
            "http://127.0.0.1:5001",
            "c-_",
            "s",
        );
        assert_eq!(
            url,
            "https://accounts.google.com/o/oauth2/v2/auth?client_id=id.apps.googleusercontent.com\
             &redirect_uri=http%3A%2F%2F127.0.0.1%3A5001&response_type=code\
             &scope=https%3A%2F%2Fwww.googleapis.com%2Fauth%2Fdrive.appdata\
             &code_challenge=c-_&code_challenge_method=S256&state=s"
        );
    }

    #[test]
    fn only_this_attempts_answer_counts() {
        assert_eq!(
            read_redirect("/?state=s&code=4%2F0ab&scope=x", "s"),
            Redirect::Code("4/0ab".to_string())
        );
        assert_eq!(
            read_redirect("/?error=access_denied&state=s", "s"),
            Redirect::Refused("access_denied".to_string())
        );
        for other in [
            "/favicon.ico",
            "/?code=abc",
            "/?code=abc&state=other",
            "/elsewhere?code=abc&state=s",
            "/?state=s&code=",
        ] {
            assert_eq!(read_redirect(other, "s"), Redirect::NotOurs, "{other}");
        }
        assert_eq!(read_redirect("/?code=abc&state=", ""), Redirect::NotOurs);
    }

    #[test]
    fn a_token_reply_is_read() {
        let granted = TokenReply {
            access_token: Some("a".to_string()),
            refresh_token: Some("r".to_string()),
            expires_in: Some(3600),
            scope: Some(format!("openid {DRIVE_APP_DATA_SCOPE}")),
            ..TokenReply::default()
        };
        assert_eq!(
            read_token_reply(200, &granted),
            TokenOutcome::Granted {
                access_token: "a".to_string(),
                refresh_token: Some("r".to_string()),
                fresh_seconds: 3540,
            }
        );
        let unticked = TokenReply {
            scope: Some("openid".to_string()),
            ..granted.clone()
        };
        assert_eq!(
            read_token_reply(200, &unticked),
            TokenOutcome::ScopeNotGranted
        );
        let gone = TokenReply {
            error: Some("invalid_grant".to_string()),
            ..TokenReply::default()
        };
        assert_eq!(read_token_reply(400, &gone), TokenOutcome::SignedOut);
        assert_eq!(
            read_token_reply(503, &TokenReply::default()),
            TokenOutcome::Failed("HTTP 503".to_string())
        );
        assert_eq!(
            read_token_reply(200, &TokenReply::default()),
            TokenOutcome::Failed("Google sent no token".to_string())
        );
    }

    #[test]
    fn each_device_writes_its_own_sync_file_and_reads_the_rest() {
        let files = [
            file("1", "sync-aa.aive-memory", "2027-01-01T10:00:00.000Z"),
            file("2", "sync-bb.aive-memory", "2027-01-01T09:00:00.000Z"),
            file("3", "sync-aa.aive-memory", "2027-01-01T11:00:00.000Z"),
            file("4", "backup-aa.aive-memory", "2027-01-01T12:00:00.000Z"),
            file("5", "notes.txt", "2027-01-01T12:00:00.000Z"),
        ];
        let found = sync_files(&files, "aa");
        assert_eq!(found.own.map(|f| f.id), Some("3".to_string()));
        let others: Vec<_> = found.others.iter().map(|f| f.id.as_str()).collect();
        assert_eq!(others, ["1", "2"]);

        let new_device = sync_files(&files, "cc");
        assert_eq!(new_device.own, None);
        assert_eq!(new_device.others.len(), 3);
    }

    #[test]
    fn backups_come_newest_first() {
        let files = [
            file("1", "backup-aa.aive-memory", "2027-01-01T10:00:00.000Z"),
            file("2", "sync-aa.aive-memory", "2027-01-01T11:00:00.000Z"),
            file("3", "backup-bb.aive-memory", "2027-01-01T11:00:00.000Z"),
        ];
        let ids: Vec<_> = backup_files(&files).into_iter().map(|f| f.id).collect();
        assert_eq!(ids, ["3", "1"]);
        assert_eq!(backup_file_name("aa"), "backup-aa.aive-memory");
    }
}
