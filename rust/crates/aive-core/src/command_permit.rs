//! Who may run a command on this device, and what of it a person is shown.
//!
//! Every command an agent asks for waits for a person. One answer can cover the rest of a
//! role's commands in one hive; an Antagonist's are never covered.

/// The role id of the Antagonist (Kotlin `BuiltInRoles.Antagonist`).
pub const ANTAGONIST_ROLE: &str = "antagonist";

/// The longest command that can be asked for. A longer one is refused: a person cannot read it.
pub const MAX_COMMAND_CHARS: usize = 4_000;

/// A person's yes to every later command of one role in one hive.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Grant {
    pub hive: String,
    pub role: String,
}

/// Whether one yes may ever cover all of `role`'s commands.
pub fn role_may_be_allowed(role: &str) -> bool {
    !role.is_empty() && role != ANTAGONIST_ROLE
}

/// Whether `role`'s next command in `hive` runs without being asked about.
/// An Antagonist's never does, whatever `grants` says.
pub fn is_allowed(grants: &[Grant], hive: &str, role: &str) -> bool {
    role_may_be_allowed(role) && grants.iter().any(|g| g.hive == hive && g.role == role)
}

/// Why `command` cannot be asked for at all, or `None` when it can.
pub fn refusal(command: &str) -> Option<&'static str> {
    if command.trim().is_empty() {
        Some("the command is empty")
    } else if command.contains('\0') {
        Some("the command holds a null character")
    } else if command.chars().count() > MAX_COMMAND_CHARS {
        Some("the command is longer than 4000 characters; put it in a script file and run that")
    } else {
        None
    }
}

/// Characters that show as nothing, or change the order the text around them is read in.
fn hides(c: char) -> bool {
    (c.is_control() && c != '\n' && c != '\t')
        || matches!(c,
            '\u{00AD}' | '\u{034F}' | '\u{061C}' | '\u{115F}' | '\u{1160}' | '\u{17B4}' | '\u{17B5}'
            | '\u{180B}'..='\u{180F}' | '\u{200B}'..='\u{200F}' | '\u{2028}'..='\u{202E}'
            | '\u{2060}'..='\u{206F}' | '\u{3164}' | '\u{FE00}'..='\u{FE0F}' | '\u{FEFF}' | '\u{FFA0}'
            | '\u{FFF0}'..='\u{FFFB}' | '\u{1D173}'..='\u{1D17A}' | '\u{E0000}'..='\u{E0FFF}')
        // A space that is not the space key: a shell does not split on it.
        || (c.is_whitespace() && !matches!(c, ' ' | '\n' | '\t'))
}

/// `command` as a person is shown it: every character that could hide or reorder part of
/// what will run is written out as `\u{…}`.
pub fn shown(command: &str) -> String {
    let mut out = String::with_capacity(command.len());
    for c in command.chars() {
        if hides(c) {
            out.extend(c.escape_unicode());
        } else {
            out.push(c);
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    fn grant(hive: &str, role: &str) -> Grant {
        Grant {
            hive: hive.into(),
            role: role.into(),
        }
    }

    #[test]
    fn a_grant_covers_one_role_in_one_hive() {
        let grants = [grant("h1", "builder")];
        assert!(is_allowed(&grants, "h1", "builder"));
        assert!(!is_allowed(&grants, "h2", "builder"));
        assert!(!is_allowed(&grants, "h1", "critic"));
    }

    #[test]
    fn the_antagonist_is_asked_every_time() {
        assert!(!role_may_be_allowed(ANTAGONIST_ROLE));
        assert!(!is_allowed(
            &[grant("h1", ANTAGONIST_ROLE)],
            "h1",
            ANTAGONIST_ROLE
        ));
        assert!(!role_may_be_allowed(""));
    }

    #[test]
    fn hidden_characters_are_written_out() {
        assert_eq!(shown("ls -l\n\techo é"), "ls -l\n\techo é");
        assert_eq!(shown("a\u{202E}b"), "a\\u{202e}b");
        assert_eq!(
            shown("a\u{200B}b\rc\u{1b}[2J"),
            "a\\u{200b}b\\u{d}c\\u{1b}[2J"
        );
        assert_eq!(shown("a\u{00A0}b"), "a\\u{a0}b");
    }

    #[test]
    fn what_cannot_be_read_is_refused() {
        assert!(refusal("  \n").is_some());
        assert!(refusal("a\0b").is_some());
        assert!(refusal(&"a".repeat(MAX_COMMAND_CHARS + 1)).is_some());
        assert!(refusal(&"a".repeat(MAX_COMMAND_CHARS)).is_none());
    }
}
