//! The crossing into Google sign-in and Drive's decisions (`aive_rules::google`). Kotlin's call sites are the desktop sign-in
//! (`DesktopGoogleSignIn`) and the Drive backup and sync (`GoogleDrive.kt`). Pure.

use aive_rules::google::{self, DriveFile, Redirect, TokenOutcome, TokenReply};

/// The one scope the app asks Google for.
#[uniffi::export]
pub fn google_drive_scope() -> String {
    google::DRIVE_APP_DATA_SCOPE.to_string()
}

/// The page that asks the user to let the app in.
#[uniffi::export]
pub fn google_authorization_url(
    client_id: String,
    redirect_uri: String,
    challenge: String,
    state: String,
) -> String {
    google::authorization_url(&client_id, &redirect_uri, &challenge, &state)
}

/// What a request on the loopback address is.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum GoogleRedirect {
    /// The code to exchange.
    Code {
        /// The code.
        code: String,
    },
    /// Google said no.
    Refused {
        /// Its reason.
        error: String,
    },
    /// Not an answer to this attempt.
    NotOurs,
}

/// Reads a request's path and query against this attempt's `state`.
#[uniffi::export]
pub fn google_redirect(target: String, state: String) -> GoogleRedirect {
    match google::read_redirect(&target, &state) {
        Redirect::Code(code) => GoogleRedirect::Code { code },
        Redirect::Refused(error) => GoogleRedirect::Refused { error },
        Redirect::NotOurs => GoogleRedirect::NotOurs,
    }
}

/// What the token endpoint's reply comes to.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum GoogleTokenOutcome {
    /// A token to use.
    Granted {
        /// The token a request carries.
        access_token: String,
        /// The token that gets the next one, when one was sent.
        refresh_token: Option<String>,
        /// How long to go on using the access token.
        fresh_seconds: u64,
    },
    /// The Drive box was left unticked.
    ScopeNotGranted,
    /// Sign in again.
    SignedOut,
    /// Anything else, in Google's words.
    Failed {
        /// Why.
        message: String,
    },
}

/// Reads the token endpoint's reply (`status` and JSON `body`). A body that is not JSON has no fields.
#[uniffi::export]
pub fn google_token_reply(status: u16, body: String) -> GoogleTokenOutcome {
    let json: serde_json::Value = serde_json::from_str(&body).unwrap_or_default();
    let text = |key: &str| json.get(key).and_then(|v| v.as_str()).map(str::to_string);
    let reply = TokenReply {
        access_token: text("access_token"),
        refresh_token: text("refresh_token"),
        expires_in: json.get("expires_in").and_then(serde_json::Value::as_u64),
        scope: text("scope"),
        error: text("error"),
        error_description: text("error_description"),
    };
    match google::read_token_reply(status, &reply) {
        TokenOutcome::Granted {
            access_token,
            refresh_token,
            fresh_seconds,
        } => GoogleTokenOutcome::Granted {
            access_token,
            refresh_token,
            fresh_seconds,
        },
        TokenOutcome::ScopeNotGranted => GoogleTokenOutcome::ScopeNotGranted,
        TokenOutcome::SignedOut => GoogleTokenOutcome::SignedOut,
        TokenOutcome::Failed(message) => GoogleTokenOutcome::Failed { message },
    }
}

/// A file in the app's folder in Drive.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct GoogleDriveFile {
    /// Drive's id.
    pub id: String,
    /// Its name.
    pub name: String,
    /// `modifiedTime` as Drive writes it.
    pub modified: String,
}

/// The sync files there, taken apart for one device.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct GoogleSyncFiles {
    /// The one this device writes.
    pub own: Option<GoogleDriveFile>,
    /// The rest, read only.
    pub others: Vec<GoogleDriveFile>,
}

fn into_rules(files: Vec<GoogleDriveFile>) -> Vec<DriveFile> {
    files
        .into_iter()
        .map(|f| DriveFile {
            id: f.id,
            name: f.name,
            modified: f.modified,
        })
        .collect()
}

fn from_rules(file: DriveFile) -> GoogleDriveFile {
    GoogleDriveFile {
        id: file.id,
        name: file.name,
        modified: file.modified,
    }
}

/// The name of the sync file `device` writes.
#[uniffi::export]
pub fn google_sync_file_name(device: String) -> String {
    google::sync_file_name(&device)
}

/// The name of the backup file `device` writes.
#[uniffi::export]
pub fn google_backup_file_name(device: String) -> String {
    google::backup_file_name(&device)
}

/// Which of `files` are sync files, and which is `device`'s to write.
#[uniffi::export]
pub fn google_sync_files(files: Vec<GoogleDriveFile>, device: String) -> GoogleSyncFiles {
    let found = google::sync_files(&into_rules(files), &device);
    GoogleSyncFiles {
        own: found.own.map(from_rules),
        others: found.others.into_iter().map(from_rules).collect(),
    }
}

/// The backups among `files`, newest first.
#[uniffi::export]
pub fn google_backup_files(files: Vec<GoogleDriveFile>) -> Vec<GoogleDriveFile> {
    google::backup_files(&into_rules(files))
        .into_iter()
        .map(from_rules)
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_reply_crosses_from_json() {
        let body = r#"{"access_token":"a","expires_in":3599,"token_type":"Bearer"}"#;
        assert_eq!(
            google_token_reply(200, body.to_string()),
            GoogleTokenOutcome::Granted {
                access_token: "a".to_string(),
                refresh_token: None,
                fresh_seconds: 3539,
            }
        );
        assert_eq!(
            google_token_reply(400, r#"{"error":"invalid_grant"}"#.to_string()),
            GoogleTokenOutcome::SignedOut
        );
        assert_eq!(
            google_token_reply(502, "<html>".to_string()),
            GoogleTokenOutcome::Failed {
                message: "HTTP 502".to_string()
            }
        );
    }
}
