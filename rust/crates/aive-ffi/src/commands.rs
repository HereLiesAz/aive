//! The command bridge's rules (`aive_core::command_permit`).

use aive_core::command_permit::{self as permit, Grant};

/// A person's yes to every later command of one role in one hive.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct CommandGrant {
    pub hive: String,
    pub role: String,
}

/// Whether one yes may ever cover all of `role`'s commands.
#[uniffi::export]
pub fn command_role_may_be_allowed(role: String) -> bool {
    permit::role_may_be_allowed(&role)
}

/// Whether `role`'s next command in `hive` runs without being asked about.
#[uniffi::export]
pub fn command_is_allowed(grants: Vec<CommandGrant>, hive: String, role: String) -> bool {
    let grants: Vec<Grant> = grants
        .into_iter()
        .map(|g| Grant {
            hive: g.hive,
            role: g.role,
        })
        .collect();
    permit::is_allowed(&grants, &hive, &role)
}

/// Why `command` cannot be asked for at all, or null when it can.
#[uniffi::export]
pub fn command_refusal(command: String) -> Option<String> {
    permit::refusal(&command).map(str::to_owned)
}

/// `command` with everything that could hide or reorder part of it written out.
#[uniffi::export]
pub fn command_shown(command: String) -> String {
    permit::shown(&command)
}
