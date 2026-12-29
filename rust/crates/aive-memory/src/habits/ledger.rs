//! The replay ledger: which text habits have formed and what the keeper decided about them, in SQLite. Every fact is a
//! row of its own, so an edit writes the rows it changes and nothing is ever rewritten whole or dropped.
//!
//! In memory is only what a decision reads ([`ReplayLedgerState`]). The accepted runs, the task runs already read and
//! the earlier versions of a template stay on disk and are looked up by key.
//!
//! **It fails closed.** A ledger that cannot be read does not open, and its file is left as it is: a caller with no
//! ledger replays nothing. An edit that cannot be written is an error and changes nothing, on disk or in memory.

use super::replay::{
    generalizer, HabitFormationSettings, ReplayGeneralization, ReplayHabit, ReplayLedgerState,
    ReplayPermissions, ReplaySourceRun, ReplayStatus, ReplayVersionCause, ReplayVersionRecord,
};
use rusqlite::{params, Connection, OptionalExtension};
use serde::{de::DeserializeOwned, Serialize};

const SCHEMA: &str = "
CREATE TABLE IF NOT EXISTS replay_source (
  task_run_id TEXT NOT NULL,
  attempt INTEGER NOT NULL,
  class_id TEXT NOT NULL,
  at INTEGER NOT NULL,
  body TEXT NOT NULL,
  PRIMARY KEY (task_run_id, attempt)
);
CREATE INDEX IF NOT EXISTS replay_source_class ON replay_source(class_id, at);
CREATE TABLE IF NOT EXISTS replay_seen (key TEXT NOT NULL PRIMARY KEY) WITHOUT ROWID;
CREATE TABLE IF NOT EXISTS replay_habit (id TEXT NOT NULL PRIMARY KEY, body TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS replay_version (
  habit_id TEXT NOT NULL,
  version INTEGER NOT NULL,
  body TEXT NOT NULL,
  PRIMARY KEY (habit_id, version)
);
CREATE TABLE IF NOT EXISTS replay_continued_use (operation TEXT NOT NULL PRIMARY KEY);
CREATE TABLE IF NOT EXISTS replay_bound (operation TEXT NOT NULL PRIMARY KEY, body TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS replay_count (name TEXT NOT NULL PRIMARY KEY, value INTEGER NOT NULL);
";

/// Why the ledger could not be opened, read or written.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct LedgerError(pub String);

impl std::fmt::Display for LedgerError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(f, "The replay ledger is unavailable: {}", self.0)
    }
}

impl std::error::Error for LedgerError {}

impl From<rusqlite::Error> for LedgerError {
    fn from(e: rusqlite::Error) -> Self {
        Self(e.to_string())
    }
}

impl From<serde_json::Error> for LedgerError {
    fn from(e: serde_json::Error) -> Self {
        Self(e.to_string())
    }
}

type Done<T = ()> = Result<T, LedgerError>;

/// Keeps the replay state.
#[derive(Debug)]
pub struct HabitReplayLedger {
    conn: Connection,
    state: ReplayLedgerState,
    formation: HabitFormationSettings,
}

fn rows<T>(
    conn: &Connection,
    sql: &str,
    read: impl Fn(&rusqlite::Row<'_>) -> rusqlite::Result<T>,
) -> Done<Vec<T>> {
    let mut stmt = conn.prepare(sql)?;
    let found = stmt.query_map([], |r| read(r))?;
    Ok(found.collect::<Result<_, _>>()?)
}

fn decode<T: DeserializeOwned>(body: &str) -> Done<T> {
    Ok(serde_json::from_str(body)?)
}

fn encode<T: Serialize>(value: &T) -> Done<String> {
    Ok(serde_json::to_string(value)?)
}

fn load(conn: &Connection) -> Done<ReplayLedgerState> {
    let mut state = ReplayLedgerState::default();
    let text = |r: &rusqlite::Row<'_>| r.get::<_, String>(0);
    for body in rows(conn, "SELECT body FROM replay_habit ORDER BY rowid", text)? {
        state.habits.push(decode(&body)?);
    }
    state.continued_use_operations = rows(
        conn,
        "SELECT operation FROM replay_continued_use ORDER BY rowid",
        text,
    )?;
    for (operation, body) in rows(conn, "SELECT operation, body FROM replay_bound", |r| {
        Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?))
    })? {
        state.operation_bounds.insert(operation, decode(&body)?);
    }
    state.operation_matcher_misses = conn
        .query_row(
            "SELECT value FROM replay_count WHERE name = 'operation_matcher_misses'",
            [],
            |r| r.get(0),
        )
        .optional()?
        .unwrap_or(0);
    Ok(state)
}

impl HabitReplayLedger {
    /// Opens the ledger in `conn`, creating it when the database is empty. One that cannot be read is an error, never an
    /// empty ledger: the keeper's revokes and bounds are in it.
    pub fn open(conn: Connection, formation: HabitFormationSettings) -> Done<Self> {
        conn.execute_batch(SCHEMA)?;
        let state = load(&conn)?;
        Ok(Self {
            conn,
            state,
            formation,
        })
    }

    /// A ledger of its own that nothing persists: for previews and tests.
    pub fn open_in_memory(formation: HabitFormationSettings) -> Done<Self> {
        Self::open(Connection::open_in_memory()?, formation)
    }

    pub fn state(&self) -> &ReplayLedgerState {
        &self.state
    }

    pub fn formation_settings(&self) -> HabitFormationSettings {
        self.formation
    }

    /// The keeper's setting for how a text habit forms, from now on.
    pub fn set_formation(&mut self, formation: HabitFormationSettings) {
        self.formation = formation;
    }

    /// Runs `edit` as one write: all of it is kept, or on an error none of it.
    pub fn atomically<T>(&mut self, edit: impl FnOnce(&mut Self) -> Done<T>) -> Done<T> {
        let before = self.state.clone();
        self.conn.execute_batch("SAVEPOINT ledger")?;
        let done = edit(self).and_then(|value| {
            self.conn.execute_batch("RELEASE ledger")?;
            Ok(value)
        });
        if done.is_err() {
            self.state = before;
            // The edit's own error is the one to report.
            let _ = self
                .conn
                .execute_batch("ROLLBACK TO ledger; RELEASE ledger");
        }
        done
    }

    pub fn has_seen(&self, key: &str) -> Done<bool> {
        Ok(self
            .conn
            .prepare_cached("SELECT 1 FROM replay_seen WHERE key = ?")?
            .exists([key])?)
    }

    /// Nothing is dropped: everything read stays in the ledger, so it is read once however often the app restarts.
    pub fn mark_seen(&mut self, key: &str) -> Done {
        self.conn
            .execute("INSERT OR IGNORE INTO replay_seen (key) VALUES (?)", [key])?;
        Ok(())
    }

    /// The accepted runs of a class, newest first, at most `limit`.
    fn newest_sources(&self, class_id: &str, limit: usize) -> Done<Vec<ReplaySourceRun>> {
        let mut stmt = self.conn.prepare_cached(
            "SELECT body FROM replay_source WHERE class_id = ? ORDER BY rowid DESC LIMIT ?",
        )?;
        let found = stmt.query_map(
            params![class_id, i64::try_from(limit).unwrap_or(i64::MAX)],
            |r| r.get::<_, String>(0),
        )?;
        found.map(|body| decode(&body?)).collect()
    }

    /// How many accepted runs the ledger holds.
    pub fn source_count(&self) -> Done<usize> {
        let n: i64 = self
            .conn
            .query_row("SELECT COUNT(*) FROM replay_source", [], |r| r.get(0))?;
        Ok(usize::try_from(n).unwrap_or(0))
    }

    /// The earlier versions of the habit `id`, oldest first, each kept whole.
    pub fn versions(&self, id: &str) -> Done<Vec<ReplayVersionRecord>> {
        let mut stmt = self.conn.prepare_cached(
            "SELECT body FROM replay_version WHERE habit_id = ? ORDER BY version",
        )?;
        let found = stmt.query_map([id], |r| r.get::<_, String>(0))?;
        found.map(|body| decode(&body?)).collect()
    }

    fn save_habit(&self, habit: &ReplayHabit) -> Done {
        self.conn.execute(
            "INSERT INTO replay_habit (id, body) VALUES (?1, ?2) ON CONFLICT(id) DO UPDATE SET body = ?2",
            params![habit.id(), encode(habit)?],
        )?;
        Ok(())
    }

    /// Replaces the template of `habit` by `template` as a new version; the one it had goes to the versions.
    fn replace_template(
        &self,
        habit: &mut ReplayHabit,
        template: super::replay::ReplayTemplate,
        at_epoch_millis: i64,
        cause: ReplayVersionCause,
    ) -> Done {
        let kept = ReplayVersionRecord {
            version: habit.version,
            template: std::mem::replace(&mut habit.template, template),
            replaced_at_epoch_millis: at_epoch_millis,
            cause,
        };
        self.conn.execute(
            "INSERT INTO replay_version (habit_id, version, body) VALUES (?, ?, ?)",
            params![habit.id(), kept.version, encode(&kept)?],
        )?;
        habit.version += 1;
        Ok(())
    }

    /// Adds an accepted run and regenerates its class. Every source run is kept; the keeper's setting only
    /// chooses how many of the newest runs of a class the template is built from. Never revives a revoked habit.
    /// False when the run was already there.
    pub fn record_source(&mut self, run: ReplaySourceRun) -> Done<bool> {
        self.atomically(|l| {
            let class_id = run.class_id();
            let added = l.conn.execute(
                "INSERT OR IGNORE INTO replay_source (task_run_id, attempt, class_id, at, body) VALUES (?, ?, ?, ?, ?)",
                params![run.task_run_id, run.attempt, class_id, run.at_epoch_millis, encode(&run)?],
            )?;
            if added == 0 {
                return Ok(false);
            }
            let settings = l.formation;
            let mut window = l.newest_sources(&class_id, settings.runs_per_class)?;
            window.reverse();
            let made =
                generalizer::generalize(&window, settings.min_runs, settings.min_skeleton_share);
            let position = l.state.habits.iter().position(|h| h.id() == class_id);
            let Some(position) = position else {
                if let ReplayGeneralization::Made(template) = made {
                    let habit = ReplayHabit::new(template);
                    l.save_habit(&habit)?;
                    l.state.habits.push(habit);
                }
                return Ok(true);
            };
            let mut habit = l.state.habits[position].clone();
            if habit
                .last_decline_at_epoch_millis
                .is_some_and(|declined| run.at_epoch_millis > declined)
            {
                habit.accepted_since_decline += 1;
            }
            if let ReplayGeneralization::Made(template) = made {
                if habit.status != ReplayStatus::Revoked && habit.template.digest != template.digest
                {
                    l.replace_template(
                        &mut habit,
                        template,
                        run.at_epoch_millis,
                        ReplayVersionCause::Regenerated,
                    )?;
                }
            }
            l.save_habit(&habit)?;
            l.state.habits[position] = habit;
            Ok(true)
        })
    }

    /// Changes the habit `id`, its row and nothing else. False when there is none.
    fn edit(
        &mut self,
        id: &str,
        change: impl FnOnce(&Self, &mut ReplayHabit) -> Done,
    ) -> Done<bool> {
        self.atomically(|l| {
            let Some(position) = l.state.habits.iter().position(|h| h.id() == id) else {
                return Ok(false);
            };
            let mut habit = l.state.habits[position].clone();
            change(l, &mut habit)?;
            l.save_habit(&habit)?;
            l.state.habits[position] = habit;
            Ok(true)
        })
    }

    /// The keeper switches a text habit off. It stays, with its versions; only `reinstate` turns it back on.
    pub fn revoke(&mut self, id: &str) -> Done<bool> {
        self.edit(id, |_, h| {
            h.status = ReplayStatus::Revoked;
            h.reason = Some("the keeper switched it off".into());
            Ok(())
        })
    }

    /// The keeper switches a text habit back on. Its declines stay counted.
    pub fn reinstate(&mut self, id: &str) -> Done<bool> {
        self.edit(id, |_, h| {
            h.status = ReplayStatus::Active;
            h.reason = None;
            Ok(())
        })
    }

    /// Restores an earlier version's template as a NEW version: the current one joins the earlier versions and the
    /// version number only grows. Returns false if `to_version` is not an earlier version.
    pub fn rollback(&mut self, id: &str, to_version: u32, at_epoch_millis: i64) -> Done<bool> {
        let Some(target) = self
            .versions(id)?
            .into_iter()
            .find(|r| r.version == to_version)
        else {
            return Ok(false);
        };
        self.edit(id, |l, h| {
            l.replace_template(
                h,
                target.template,
                at_epoch_millis,
                ReplayVersionCause::RolledBack,
            )
        })
    }

    /// A replayed result was turned back or failed a check. This restarts the count: the habit replays again
    /// only after the formation minimum of accepted source runs has been read after `at_epoch_millis`. It
    /// never disqualifies for good, and nothing is erased.
    pub fn decline(&mut self, id: &str, reason: &str, at_epoch_millis: i64) -> Done<bool> {
        self.edit(id, |l, h| {
            let at = at_epoch_millis.max(h.last_decline_at_epoch_millis.unwrap_or(i64::MIN));
            h.last_decline_at_epoch_millis = Some(at);
            h.declines += 1;
            h.reason = Some(reason.into());
            h.accepted_since_decline = l.conn.query_row(
                "SELECT COUNT(*) FROM replay_source WHERE class_id = ? AND at > ?",
                params![id, at],
                |r| r.get(0),
            )?;
            Ok(())
        })
    }

    /// Applies bounds that may only narrow the existing ones. Returns false (and changes nothing) if they would widen.
    pub fn bound(&mut self, id: &str, bounds: ReplayPermissions) -> Done<bool> {
        let widens = self
            .state
            .habits
            .iter()
            .find(|h| h.id() == id)
            .and_then(|h| h.permissions.as_ref())
            .is_some_and(|p| p.narrowed_by(&bounds) != bounds);
        if widens {
            return Ok(false);
        }
        self.edit(id, |_, h| {
            h.permissions = Some(bounds);
            Ok(())
        })
    }

    pub fn record_replay(&mut self, id: &str, tokens_avoided: i64) -> Done<bool> {
        self.edit(id, |_, h| {
            h.replays += 1;
            h.tokens_avoided += tokens_avoided.max(0);
            Ok(())
        })
    }

    pub fn record_miss(&mut self, reference: &str) -> Done {
        let known = self
            .state
            .habits
            .iter()
            .find(|h| h.reference() == reference)
            .map(|h| h.id().to_string());
        if let Some(id) = known {
            self.edit(&id, |_, h| {
                h.matcher_misses += 1;
                Ok(())
            })?;
            return Ok(());
        }
        self.conn.execute(
            "INSERT INTO replay_count (name, value) VALUES ('operation_matcher_misses', 1) ON CONFLICT(name) DO UPDATE SET value = value + 1",
            [],
        )?;
        self.state.operation_matcher_misses += 1;
        Ok(())
    }

    /// The keeper approves `operation`'s continued use (the first time it reruns a procedure that needed approval).
    pub fn approve_continued_use(&mut self, operation: &str) -> Done {
        self.conn.execute(
            "INSERT OR IGNORE INTO replay_continued_use (operation) VALUES (?)",
            [operation],
        )?;
        if !self.state.continued_use_approved(operation) {
            self.state.continued_use_operations.push(operation.into());
        }
        Ok(())
    }

    /// Back to asking each time. The habit, its uses and its other state stay.
    pub fn revoke_continued_use(&mut self, operation: &str) -> Done {
        self.conn.execute(
            "DELETE FROM replay_continued_use WHERE operation = ?",
            [operation],
        )?;
        self.state
            .continued_use_operations
            .retain(|o| o != operation);
        Ok(())
    }

    /// Narrow-only bounds on an executor habit's operation. False (nothing changed) if they would widen.
    pub fn bound_operation(&mut self, operation: &str, bounds: ReplayPermissions) -> Done<bool> {
        let current = self.state.operation_bounds.get(operation);
        if current.is_some_and(|c| c.narrowed_by(&bounds) != bounds) {
            return Ok(false);
        }
        self.conn.execute(
            "INSERT INTO replay_bound (operation, body) VALUES (?1, ?2) ON CONFLICT(operation) DO UPDATE SET body = ?2",
            params![operation, encode(&bounds)?],
        )?;
        self.state.operation_bounds.insert(operation.into(), bounds);
        Ok(true)
    }
}

#[cfg(test)]
mod tests;
