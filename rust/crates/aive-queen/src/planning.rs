//! Planning: whether a call may be made and on which Source, what only the keeper may decide, what is missing for her to
//! plan and review, the ideas kept for the next run, and the small rules of a dispute's calls.

use crate::{read, unknown, write};

mod gate;
pub(crate) mod keeper;
pub(crate) mod missing;
mod record;
mod wiring;

pub(crate) use keeper::{keeper_situation, needs_keeper};

pub(crate) fn call(op: &str, json: &str) -> Result<String, String> {
    match op {
        "limits" => write(&gate::LIMITS),
        "rounds" => write(&gate::rounds(read(json)?)),
        "mayCall" => write(&gate::planning_may_call(&read(json)?)),
        "deliberationMayCall" => write(&gate::deliberation_may_call(&read(json)?)),
        "queenMayCall" => write(&gate::queen_may_call(&read(json)?)),
        "sourceOrder" => write(&gate::source_order(read(json)?)),
        "reviewerOrder" => write(&gate::reviewer_order(read(json)?)),
        "priceRead" => write(&gate::price_read(&read::<Vec<_>>(json)?)),
        "creatureWaiting" => write(&gate::creature_waiting(&read(json)?)),
        "needsKeeper" => write(&keeper::needs_keeper(&read(json)?)),
        "keeperSituation" => write(&keeper::keeper_situation(&read::<String>(json)?)?),
        "missingForPlanning" => write(&missing::for_planning(&read(json)?)),
        "missingNotes" => write(&missing::notes(&read(json)?)),
        "missingWhenQueenAway" => write(&missing::when_queen_away(&read::<Vec<_>>(json)?)),
        "missingForSkippedReviewer" => write(&record::missing_for_skipped_reviewer(&read(json)?)),
        "suggestionRows" => write(&record::suggestion_rows(&read(json)?)),
        "orchestratorPin" => write(&wiring::orchestrator_pin(read(json)?)),
        "voicePrompt" => write(&wiring::voice_prompt(&read(json)?)),
        "hourlyCapAllows" => write(&wiring::hourly_cap_allows(&read(json)?)),
        "pacingBudget" => write(&wiring::pacing_budget(&read(json)?)),
        _ => Err(unknown(op)),
    }
}
