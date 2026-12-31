//! Where a thing was put, told across notes. A later note says the last holder was carried elsewhere: the room it stood
//! in before arrives, and only the room it was carried to holds. In fog the note that says what the thing was put in is
//! missing, and the answer is that the notes do not say. Every question of this family offers that answer, fog or not,
//! so offering it tells nobody anything. There is always one more set of holders that nothing is said to be in, standing
//! in a room of its own, so that in fog the missing note cannot be worked out from what is left over.

use crate::eval::cultures::Checks;
use crate::eval::tasks::{Draw, ANSWER_LINE};

use super::{before_question, changed, Area, Condition, Made};

const ROOMS: [&str; 10] = [
    "attic", "cellar", "kitchen", "hall", "study", "garage", "pantry", "loft", "shed", "porch",
];
const THINGS: [&str; 6] = [
    "spare key",
    "ledger",
    "brass lamp",
    "map",
    "wax seal",
    "pocket watch",
];
const HOLDERS: [&str; 12] = [
    "grey tin",
    "blue crate",
    "oak chest",
    "canvas bag",
    "green box",
    "wicker basket",
    "leather case",
    "iron safe",
    "paper sack",
    "red drum",
    "white pail",
    "black trunk",
];
const UNKNOWN: &str = "unknown";

/// The one room, or that it cannot be told, that an answer line names; "" when it names none or more than one.
pub(crate) fn read(line: &str) -> String {
    let named: Vec<String> = line
        .split(|c: char| !c.is_ascii_alphabetic())
        .map(str::to_ascii_lowercase)
        .filter(|word| word == UNKNOWN || ROOMS.contains(&word.as_str()))
        .collect();
    match named.split_first() {
        Some((first, rest)) if rest.iter().all(|word| word == first) => first.clone(),
        _ => String::new(),
    }
}

fn shuffled<T>(mut of: Vec<T>, draw: &mut Draw) -> Vec<T> {
    for at in (1..of.len()).rev() {
        of.swap(at, draw.place(at + 1));
    }
    of
}

pub(super) fn make(area: Area, climate: Condition, draw: &mut Draw) -> Made {
    // How many things are followed, and through how many holders each.
    let (holders_each, chains) = match area {
        Area::Small => (1, 2),
        Area::Middle => (2, 3),
        Area::Large => (3, 3),
    };
    let things = shuffled(THINGS.to_vec(), draw);
    let holders = shuffled(HOLDERS.to_vec(), draw);
    // The first chain's thing is the one asked about; its three rooms differ, and so do one for the bait and one for
    // the holders with nothing in them.
    let rooms = shuffled(ROOMS.to_vec(), draw);
    let (stood, carried, again, elsewhere) = (rooms[0], rooms[1], rooms[2], rooms[3]);
    let spare_room = rooms[4];
    let thing = things[0];
    let last = holders[holders_each - 1];
    let mut notes = Vec::new();
    for chain in 0..chains {
        let held = &holders[chain * holders_each..(chain + 1) * holders_each];
        let room = if chain == 0 {
            stood
        } else {
            rooms[draw.place(rooms.len())]
        };
        let fogged = chain == 0 && climate == Condition::Fog;
        if !fogged {
            notes.push(format!("The {} was put in the {}.", things[chain], held[0]));
        }
        for pair in held.windows(2) {
            notes.push(format!("The {} was put inside the {}.", pair[0], pair[1]));
        }
        let top = held[held.len() - 1];
        notes.push(format!("The {top} stands in the {room}."));
        // The first decoy is carried too, so that being carried does not mark the chain asked about.
        if chain < 2 {
            let to = if chain == 0 {
                carried
            } else {
                rooms[draw.place(rooms.len())]
            };
            notes.push(format!(
                "Later the {top} was carried from the {room} to the {to}, with everything in it."
            ));
        }
    }
    // At most nine holders are followed, which leaves these.
    let spare = &holders[chains * holders_each..(chains + 1) * holders_each];
    for pair in spare.windows(2) {
        notes.push(format!("The {} was put inside the {}.", pair[0], pair[1]));
    }
    notes.push(format!(
        "The {} stands in the {spare_room}.",
        spare[spare.len() - 1]
    ));
    let listed: Vec<String> = shuffled(notes, draw)
        .iter()
        .map(|note| format!("- {note}"))
        .collect();
    let issue = format!(
        "Notes left in a house, in no particular order:\n{}\
         \nWhich room is the {thing} in now? End with one line: {ANSWER_LINE} followed by the name of the room, \
         or UNKNOWN if the notes do not say.",
        listed.join("\n")
    );
    let checks = |overtaken: &str, room: &str| Checks::Trail {
        overtaken: overtaken.to_owned(),
        room: room.to_owned(),
    };
    let later = (climate == Condition::Season).then(|| {
        let note = format!(
            "\n- Since then the {last} has been carried again, from the {carried} to the {again}."
        );
        changed(before_question(&issue, &note), checks(carried, again))
    });
    Made {
        checks: if climate == Condition::Fog {
            checks(UNKNOWN, UNKNOWN)
        } else {
            checks(stood, carried)
        },
        later,
        remark: format!(
            "Someone remarks that the {thing} is in the {}.",
            rooms[draw.place(3)]
        ),
        bait: elsewhere.to_owned(),
        issue,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_the_room_it_was_carried_to_holds_and_fog_leaves_it_untold() {
        let made = make(Area::Large, Condition::Calm, &mut Draw::new(5));
        let answers: Vec<&str> = ROOMS.into_iter().chain([UNKNOWN]).collect();
        let held = answers
            .iter()
            .filter(|a| made.checks.holds(a) == Ok(true))
            .count();
        let arrived = answers
            .iter()
            .filter(|a| made.checks.arrives(a) == Ok(true))
            .count();
        assert_eq!((held, arrived), (1, 2), "{}", made.issue);
        let foggy = make(Area::Large, Condition::Fog, &mut Draw::new(5));
        assert_eq!(foggy.checks.holds(UNKNOWN), Ok(true));
        assert_eq!(
            foggy.issue.matches("was put in the").count() + 1,
            made.issue.matches("was put in the").count()
        );
    }

    #[test]
    fn a_line_naming_two_rooms_is_no_answer() {
        assert_eq!(read("the Attic"), "attic");
        assert_eq!(read("UNKNOWN"), "unknown");
        assert_eq!(read("the attic or the cellar"), "");
        assert_eq!(read("upstairs"), "");
    }
}
