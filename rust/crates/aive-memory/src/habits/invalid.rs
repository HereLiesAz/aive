//! Why a habit record, setting or archive is refused.

use super::trace::ProcedureParameterType;
use std::fmt;

/// Why a value cannot be made, stored or read. Its text is the sentence a person is shown.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Invalid {
    /// It breaks a rule of its own: the rule, or the part that breaks it.
    Value(&'static str),
    /// A slot of a type that is never captured.
    SlotType(ProcedureParameterType),
    /// It belongs to another workflow.
    Foreign(&'static str),
    /// It is there already.
    Duplicate(&'static str),
    /// It names something that is not there.
    Missing(&'static str),
    /// A source is not the one its digest was taken of.
    Tampered,
    /// It is not the JSON it should be: what the parser says.
    Unreadable(String),
}

impl fmt::Display for Invalid {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Value(why) | Self::Foreign(why) | Self::Duplicate(why) | Self::Missing(why) => {
                f.write_str(why)
            }
            Self::SlotType(kind) => write!(f, "Slot type {kind:?} is not captured"),
            Self::Tampered => f.write_str("Procedure source digest does not match its content"),
            Self::Unreadable(why) => f.write_str(why),
        }
    }
}

impl std::error::Error for Invalid {}

impl From<serde_json::Error> for Invalid {
    fn from(error: serde_json::Error) -> Self {
        Self::Unreadable(error.to_string())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_refusal_reads_as_its_sentence() {
        assert_eq!(Invalid::Foreign("Not yours").to_string(), "Not yours");
        assert_eq!(
            Invalid::SlotType(ProcedureParameterType::Path).to_string(),
            "Slot type Path is not captured"
        );
        assert_eq!(
            Invalid::Tampered.to_string(),
            "Procedure source digest does not match its content"
        );
    }
}
