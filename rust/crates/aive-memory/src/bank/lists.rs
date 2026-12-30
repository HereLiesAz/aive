//! Lists of numbers, packed: which memories hold a word, which came from an episode, which hold a tag, and which tags a memory holds.
//!
//! A list is kept in order, in pieces of a few hundred bytes. A piece is one row: the number of its first member, and each member's distance
//! from the one before it, most of them one byte. A row for each pair would take ten times that. A member added at the end, as nearly every one
//! is, touches the last piece alone.

use super::model::Result;
use super::rows::corrupt;
use super::text::Name;
use rusqlite::{params, Connection, OptionalExtension};

/// A piece this long takes no more members at its end.
const FULL: usize = 480;
/// A piece longer than this is cut in two. A row must stay under a quarter of a page, or SQLite gives it pages of its own.
const LONGEST: usize = 900;

/// A member, and how heavily it is held: 1 unless something said otherwise.
pub(super) type Member = (Name, f32);

/// One table of lists: whose they are is its column `of`.
#[derive(Clone, Copy, Debug)]
pub(super) struct Lists {
    table: &'static str,
    of: &'static str,
}

/// The memories that hold a word.
pub(super) const OF_TERM: Lists = Lists {
    table: "memory_term",
    of: "term",
};
/// The memories that came from an episode.
pub(super) const OF_EPISODE: Lists = Lists {
    table: "memory_node_episode",
    of: "episode_id",
};
/// The memories that hold a tag.
pub(super) const OF_TAG: Lists = Lists {
    table: "memory_tagged",
    of: "tag",
};
/// The tags a memory holds.
pub(super) const OF_NODE: Lists = Lists {
    table: "memory_node_tag",
    of: "node_id",
};

/// `members`, in order, by their distances: a number of seven bits a byte, whose lowest bit says that a weight other than 1 follows. The first is
/// told from `from`.
pub(super) fn encode(from: Name, members: &[Member]) -> Vec<u8> {
    let mut out = Vec::with_capacity(members.len() + 1);
    let mut before = from;
    for (name, weight) in members {
        let weighs = *weight != 1.0;
        let mut rest = u128::from(name.wrapping_sub(before) as u64) << 1 | u128::from(weighs);
        while rest > 0x7f {
            out.push(rest as u8 | 0x80);
            rest >>= 7;
        }
        out.push(rest as u8);
        if weighs {
            out.extend(weight.to_le_bytes());
        }
        before = *name;
    }
    out
}

/// What [`encode`] made.
pub(super) fn decode(from: Name, bytes: &[u8]) -> Result<Vec<Member>> {
    let cut = || corrupt("list", "it ends too early");
    let mut out = Vec::with_capacity(bytes.len());
    let mut before = from;
    let mut left = bytes;
    while !left.is_empty() {
        let (mut said, mut shift) = (0u128, 0);
        loop {
            let (byte, rest) = left.split_first().filter(|_| shift < 70).ok_or_else(cut)?;
            left = rest;
            said |= u128::from(byte & 0x7f) << shift;
            shift += 7;
            if byte & 0x80 == 0 {
                break;
            }
        }
        let mut weight = 1.0;
        if said & 1 == 1 {
            let (bytes, rest) = left.split_first_chunk::<4>().ok_or_else(cut)?;
            weight = f32::from_le_bytes(*bytes);
            left = rest;
        }
        before = before.wrapping_add((said >> 1) as u64 as Name);
        out.push((before, weight));
    }
    Ok(out)
}

impl Lists {
    /// The table: `first` and `members` are a piece ([`encode`]).
    pub(super) fn ddl(&self) -> String {
        let Self { table, of } = self;
        format!("CREATE TABLE {table} (\n    {of} INTEGER NOT NULL,\n    first INTEGER NOT NULL,\n    members BLOB NOT NULL,\n    PRIMARY KEY ({of}, first)\n) WITHOUT ROWID")
    }

    /// Gives `member` the weight `weight` says in the list of `of`: it is told the one it has, if it is in it.
    pub(super) fn change(
        &self,
        conn: &Connection,
        of: Name,
        member: Name,
        weight: impl FnOnce(Option<f32>) -> f32,
    ) -> Result<()> {
        let Self { table, of: owner } = self;
        let piece = |sql: &str, args: &[&dyn rusqlite::ToSql]| {
            conn.prepare_cached(sql)?
                .query_row(args, |r| {
                    Ok((r.get::<_, Name>(0)?, r.get::<_, Vec<u8>>(1)?))
                })
                .optional()
        };
        let of_these = format!("SELECT first, members FROM {table} WHERE {owner} = ?1");
        let mut found = piece(
            &format!("{of_these} AND first <= ?2 ORDER BY first DESC LIMIT 1"),
            &[&of, &member],
        )?;
        if found.is_none() {
            found = piece(&format!("{of_these} ORDER BY first LIMIT 1"), &[&of])?;
        }
        let Some((first, bytes)) = found else {
            return self.put(conn, of, &[(member, weight(None))]);
        };
        let mut members = decode(first, &bytes)?;
        match members.binary_search_by_key(&member, |m| m.0) {
            Ok(at) => {
                let new = weight(Some(members[at].1));
                if new == members[at].1 {
                    return Ok(());
                }
                members[at].1 = new;
            }
            Err(at) => {
                let new = (member, weight(None));
                if at == members.len() && bytes.len() >= FULL {
                    return self.put(conn, of, &[new]);
                }
                members.insert(at, new);
            }
        }
        if members[0].0 != first {
            conn.prepare_cached(&format!(
                "DELETE FROM {table} WHERE {owner} = ? AND first = ?"
            ))?
            .execute([of, first])?;
        }
        if members.len() > 1 && encode(members[0].0, &members).len() > LONGEST {
            let (start, end) = members.split_at(members.len() / 2);
            self.put(conn, of, start)?;
            return self.put(conn, of, end);
        }
        self.put(conn, of, &members)
    }

    /// Puts `member` in the list of `of`, once.
    pub(super) fn add(&self, conn: &Connection, of: Name, member: Name) -> Result<()> {
        self.change(conn, of, member, |held| held.unwrap_or(1.0))
    }

    fn put(&self, conn: &Connection, of: Name, piece: &[Member]) -> Result<()> {
        let Self { table, of: owner } = self;
        let first = piece[0].0;
        conn.prepare_cached(&format!(
            "INSERT OR REPLACE INTO {table}({owner}, first, members) VALUES (?, ?, ?)"
        ))?
        .execute(params![of, first, encode(first, piece)])?;
        Ok(())
    }

    /// The list of `of`, in order.
    pub(super) fn members(&self, conn: &Connection, of: Name) -> Result<Vec<Member>> {
        let Self { table, of: owner } = self;
        let mut stmt = conn.prepare_cached(&format!(
            "SELECT first, members FROM {table} WHERE {owner} = ? ORDER BY first"
        ))?;
        let mut rows = stmt.query([of])?;
        let mut out = Vec::new();
        while let Some(row) = rows.next()? {
            out.extend(decode(row.get(0)?, row.get_ref(1)?.as_blob()?)?);
        }
        Ok(out)
    }

    /// The list of `of`, in order and without weights.
    pub(super) fn names(&self, conn: &Connection, of: Name) -> Result<Vec<Name>> {
        Ok(self.members(conn, of)?.into_iter().map(|m| m.0).collect())
    }

    /// Every list in the order of whose it is: (whose, a member).
    pub(super) fn each(&self, conn: &Connection, mut say: impl FnMut(Name, Member)) -> Result<()> {
        let Self { table, of } = self;
        let mut stmt = conn.prepare(&format!(
            "SELECT {of}, first, members FROM {table} ORDER BY {of}, first"
        ))?;
        let mut rows = stmt.query([])?;
        while let Some(row) = rows.next()? {
            let of = row.get(0)?;
            for member in decode(row.get(1)?, row.get_ref(2)?.as_blob()?)? {
                say(of, member);
            }
        }
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::collections::BTreeMap;

    fn bank() -> Connection {
        let conn = Connection::open_in_memory().unwrap();
        conn.execute_batch(&OF_TAG.ddl()).unwrap();
        conn
    }

    #[test]
    fn a_list_reads_back_as_it_was_written() {
        let lists: [&[Member]; 5] = [
            &[],
            &[(7, 1.0)],
            &[(7, 1.0), (8, 0.25), (400, 1.0), (90_000, -3.5)],
            &[(Name::MIN, 1.0), (0, 2.0), (Name::MAX, 1.0)],
            &[(0, 0.0)],
        ];
        for members in lists {
            for from in [0, members.first().map_or(0, |m| m.0)] {
                assert_eq!(decode(from, &encode(from, members)).unwrap(), members);
            }
        }
        let near: Vec<Member> = (100..200).map(|n| (n, 1.0)).collect();
        assert_eq!(encode(100, &near).len(), near.len());
        assert!(decode(0, &[0x80]).is_err());
        assert!(decode(0, &[1, 0, 0]).is_err());
    }

    /// Members come in any order, some twice, into lists much longer than a piece.
    #[test]
    fn every_member_is_in_its_list_once_and_in_order() {
        let conn = bank();
        let mut told: BTreeMap<(Name, Name), f32> = BTreeMap::new();
        let mut at: u64 = 1;
        for step in 0..12_000u64 {
            at = at
                .wrapping_mul(6_364_136_223_846_793_005)
                .wrapping_add(1_442_695_040_888_963_407);
            // Half of them in order, as a bank gives them, and half anywhere.
            let member = if step % 2 == 0 {
                step * 40
            } else {
                (at >> 40) % 500_000
            } as Name;
            let of = (at >> 33) as Name % 2;
            OF_TAG
                .change(&conn, of, member, |held| held.map_or(1.0, |w| w + 0.5))
                .unwrap();
            told.entry((of, member))
                .and_modify(|w| *w += 0.5)
                .or_insert(1.0);
        }
        for of in 0..2 {
            let expected: Vec<Member> = told
                .iter()
                .filter(|(k, _)| k.0 == of)
                .map(|(k, w)| (k.1, *w))
                .collect();
            assert_eq!(OF_TAG.members(&conn, of).unwrap(), expected);
        }
        let mut all = Vec::new();
        OF_TAG
            .each(&conn, |of, (member, weight)| {
                all.push(((of, member), weight))
            })
            .unwrap();
        assert_eq!(all, told.into_iter().collect::<Vec<_>>());
        let longest: i64 = conn
            .query_row("SELECT max(length(members)) FROM memory_tagged", [], |r| {
                r.get(0)
            })
            .unwrap();
        assert!(longest as usize <= LONGEST, "{longest}");
    }

    #[test]
    fn a_member_added_again_changes_nothing() {
        let conn = bank();
        OF_TAG.change(&conn, 1, 5, |_| 3.0).unwrap();
        OF_TAG.add(&conn, 1, 5).unwrap();
        assert_eq!(OF_TAG.members(&conn, 1).unwrap(), [(5, 3.0)]);
        assert!(OF_TAG.members(&conn, 2).unwrap().is_empty());
    }
}
