//! Heredity: the workflow lineage DAG and project and repository membership (`MemoryLineage`), add-only, and the
//! bank file stem. A workflow reads its ancestors' banks by reference; nothing is copied and nothing
//! is ever written into an ancestor's bank.

use super::codec::stable_hash;
use super::index_file::{IndexFile, LINEAGE_KEY};
use super::model::{MemoryError, Result};
use serde::{Deserialize, Serialize};
use std::collections::{HashMap, HashSet, VecDeque};

/// `MemoryWorkflowRecord`.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MemoryWorkflowRecord {
    pub workflow_id: String,
    #[serde(default)]
    pub project_id: Option<String>,
    pub recorded_at_epoch_millis: i64,
}

/// `MemoryParentRecord`.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MemoryParentRecord {
    pub workflow_id: String,
    pub parent_workflow_id: String,
    pub recorded_at_epoch_millis: i64,
}

/// `MemoryProjectExpansion`.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MemoryProjectExpansion {
    pub project_id: String,
    pub incorporates_project_id: String,
    pub by: String,
    pub reason: String,
    pub recorded_at_epoch_millis: i64,
}

/// `MemoryRepositoryRecord`: a project is part of a repository.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MemoryRepositoryRecord {
    pub project_id: String,
    pub repository_id: String,
    pub recorded_at_epoch_millis: i64,
}

/// `MemoryLineageLog`: the stored form.
#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
pub struct MemoryLineageLog {
    #[serde(default)]
    pub workflows: Vec<MemoryWorkflowRecord>,
    #[serde(default)]
    pub parents: Vec<MemoryParentRecord>,
    #[serde(default)]
    pub expansions: Vec<MemoryProjectExpansion>,
    #[serde(default)]
    pub repositories: Vec<MemoryRepositoryRecord>,
}

/// What [`MemoryLineage::register_workflow`] changed.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct MemoryLineageChange {
    pub new_workflow: bool,
    pub new_parents: Vec<String>,
}

impl MemoryLineageChange {
    /// Whether anything was recorded.
    pub fn changed(&self) -> bool {
        self.new_workflow || !self.new_parents.is_empty()
    }
}

/// How many sibling workflows' banks, per level (project, repository), a habit is formed from (the newest by registration).
pub const MAX_READ_ONLY_NEIGHBOURS: usize = 12;

/// The log with the indexes that keep every append and walk proportional to what it touches.
#[derive(Debug, Default)]
struct State {
    workflows: Vec<MemoryWorkflowRecord>,
    parents: Vec<MemoryParentRecord>,
    expansions: Vec<MemoryProjectExpansion>,
    last_project: HashMap<String, Option<String>>,
    latest_project: HashMap<String, String>,
    parents_by_child: HashMap<String, Vec<String>>,
    child_count: HashMap<String, usize>,
    links: HashSet<(String, String)>,
    expansions_by_project: HashMap<String, Vec<String>>,
    repositories: Vec<MemoryRepositoryRecord>,
    repositories_by_project: HashMap<String, Vec<String>>,
    projects_by_repository: HashMap<String, Vec<String>>,
}

impl State {
    fn from_log(log: MemoryLineageLog) -> Self {
        let mut s = State::default();
        log.workflows.into_iter().for_each(|w| s.add_workflow(w));
        log.parents.into_iter().for_each(|p| s.add_parent(p));
        log.expansions.into_iter().for_each(|e| s.add_expansion(e));
        log.repositories
            .into_iter()
            .for_each(|r| s.add_repository(r));
        s
    }

    fn to_log(&self) -> MemoryLineageLog {
        MemoryLineageLog {
            workflows: self.workflows.clone(),
            parents: self.parents.clone(),
            expansions: self.expansions.clone(),
            repositories: self.repositories.clone(),
        }
    }

    fn add_workflow(&mut self, r: MemoryWorkflowRecord) {
        self.last_project
            .insert(r.workflow_id.clone(), r.project_id.clone());
        if let Some(p) = &r.project_id {
            self.latest_project.insert(r.workflow_id.clone(), p.clone());
        }
        self.workflows.push(r);
    }

    fn add_parent(&mut self, r: MemoryParentRecord) {
        self.parents_by_child
            .entry(r.workflow_id.clone())
            .or_default()
            .push(r.parent_workflow_id.clone());
        *self
            .child_count
            .entry(r.parent_workflow_id.clone())
            .or_insert(0) += 1;
        self.links
            .insert((r.workflow_id.clone(), r.parent_workflow_id.clone()));
        self.parents.push(r);
    }

    fn add_expansion(&mut self, e: MemoryProjectExpansion) {
        self.expansions_by_project
            .entry(e.project_id.clone())
            .or_default()
            .push(e.incorporates_project_id.clone());
        self.expansions.push(e);
    }

    fn add_repository(&mut self, r: MemoryRepositoryRecord) {
        self.repositories_by_project
            .entry(r.project_id.clone())
            .or_default()
            .push(r.repository_id.clone());
        self.projects_by_repository
            .entry(r.repository_id.clone())
            .or_default()
            .push(r.project_id.clone());
        self.repositories.push(r);
    }

    /// `roots` and every project they have incorporated, transitively.
    fn expanded(&self, roots: &[String]) -> HashSet<String> {
        let mut projects: HashSet<String> = roots.iter().cloned().collect();
        let mut frontier = roots.to_vec();
        while let Some(p) = frontier.pop() {
            for inc in self.expansions_by_project.get(&p).into_iter().flatten() {
                if projects.insert(inc.clone()) {
                    frontier.push(inc.clone());
                }
            }
        }
        projects
    }

    /// The workflows of `projects`, in the order registered.
    fn workflows_in(&self, projects: &HashSet<String>) -> Vec<String> {
        let mut seen = HashSet::new();
        self.workflows
            .iter()
            .map(|w| &w.workflow_id)
            .filter(|id| seen.insert(*id))
            .filter(|id| {
                self.latest_project
                    .get(*id)
                    .is_some_and(|p| projects.contains(p))
            })
            .cloned()
            .collect()
    }

    fn parents_of(&self, id: &str) -> Vec<String> {
        self.parents_by_child.get(id).cloned().unwrap_or_default()
    }

    /// Whether `candidate` is an ancestor of `workflow_id`.
    fn is_ancestor(&self, candidate: &str, workflow_id: &str) -> bool {
        if !self.child_count.contains_key(candidate) {
            return false;
        }
        let mut seen: HashSet<String> = HashSet::from([workflow_id.to_string()]);
        let mut stack = vec![workflow_id.to_string()];
        while let Some(at) = stack.pop() {
            for parent in self.parents_of(&at) {
                if parent == candidate {
                    return true;
                }
                if seen.insert(parent.clone()) {
                    stack.push(parent);
                }
            }
        }
        false
    }

    /// Every ancestor of `workflow_id` (not itself), nearest first.
    fn ancestors_of(&self, workflow_id: &str) -> Vec<String> {
        let mut seen: Vec<String> = Vec::new();
        let mut set: HashSet<String> = HashSet::new();
        let mut frontier = vec![workflow_id.to_string()];
        while !frontier.is_empty() {
            let mut next = Vec::new();
            for at in &frontier {
                for parent in self.parents_of(at) {
                    if parent != workflow_id && set.insert(parent.clone()) {
                        seen.push(parent.clone());
                        next.push(parent);
                    }
                }
            }
            frontier = next;
        }
        seen
    }
}

/// The workflow lineage DAG and project membership, add-only. Held in memory; with an [`IndexFile`] it
/// is read from and written to the file's lineage key (a log, as `MemoryLineage` stores it).
#[derive(Debug, Default)]
pub struct MemoryLineage {
    state: State,
}

impl MemoryLineage {
    /// An empty lineage held in memory only.
    pub fn new() -> Self {
        Self::default()
    }

    /// The lineage stored in `index` (empty when none is).
    pub fn load(index: &IndexFile) -> Result<Self> {
        match index.get_string(LINEAGE_KEY)? {
            None => Ok(Self::new()),
            Some(raw) => {
                let log: MemoryLineageLog = serde_json::from_str(&raw)
                    .map_err(|e| MemoryError::Corrupt(format!("lineage log: {e}")))?;
                Ok(Self {
                    state: State::from_log(log),
                })
            }
        }
    }

    /// Writes the lineage to `index`.
    pub fn save(&self, index: &mut IndexFile) -> Result<()> {
        index.put_string(
            LINEAGE_KEY,
            &serde_json::to_string(&self.state.to_log())
                .map_err(|e| MemoryError::Invalid(e.to_string()))?,
        )
    }

    /// The log, as stored.
    pub fn log(&self) -> MemoryLineageLog {
        self.state.to_log()
    }

    /// Records `workflow_id` (in `project_id`, if any) and any of `parents` not yet recorded. Parents
    /// are only ever added. A parent that would make the graph cyclic is refused.
    pub fn register_workflow(
        &mut self,
        workflow_id: &str,
        project_id: Option<&str>,
        parents: &[&str],
        at: i64,
    ) -> Result<MemoryLineageChange> {
        if workflow_id.trim().is_empty() {
            return Err(MemoryError::Invalid("A workflow needs an id".into()));
        }
        let project = project_id
            .filter(|p| !p.trim().is_empty())
            .map(str::to_string);
        let new_workflow = !self.state.last_project.contains_key(workflow_id);
        let last_none = matches!(self.state.last_project.get(workflow_id), Some(None));
        if new_workflow || (last_none && project.is_some()) {
            self.state.add_workflow(MemoryWorkflowRecord {
                workflow_id: workflow_id.to_string(),
                project_id: project,
                recorded_at_epoch_millis: at,
            });
        }
        let mut added = Vec::new();
        let mut seen = HashSet::new();
        for parent in parents
            .iter()
            .filter(|p| !p.trim().is_empty() && seen.insert(**p))
        {
            if self
                .state
                .links
                .contains(&(workflow_id.to_string(), parent.to_string()))
            {
                continue;
            }
            if *parent == workflow_id || self.state.is_ancestor(workflow_id, parent) {
                return Err(MemoryError::Invalid(format!("Workflow {workflow_id} cannot continue {parent}: that would make the lineage cyclic")));
            }
            if !self.state.last_project.contains_key(*parent) {
                self.state.add_workflow(MemoryWorkflowRecord {
                    workflow_id: parent.to_string(),
                    project_id: None,
                    recorded_at_epoch_millis: at,
                });
            }
            self.state.add_parent(MemoryParentRecord {
                workflow_id: workflow_id.to_string(),
                parent_workflow_id: parent.to_string(),
                recorded_at_epoch_millis: at,
            });
            added.push(parent.to_string());
        }
        Ok(MemoryLineageChange {
            new_workflow,
            new_parents: added,
        })
    }

    /// Appends: `project_id` now also includes every workflow of `incorporates`.
    pub fn expand_project(
        &mut self,
        project_id: &str,
        incorporates: &str,
        by: &str,
        reason: &str,
        at: i64,
    ) -> Result<MemoryProjectExpansion> {
        if project_id.trim().is_empty()
            || incorporates.trim().is_empty()
            || project_id == incorporates
        {
            return Err(MemoryError::Invalid(
                "A project expansion names two different projects".into(),
            ));
        }
        if by.trim().is_empty() || reason.trim().is_empty() {
            return Err(MemoryError::Invalid(
                "A project expansion records who and why".into(),
            ));
        }
        let e = MemoryProjectExpansion {
            project_id: project_id.into(),
            incorporates_project_id: incorporates.into(),
            by: by.into(),
            reason: reason.into(),
            recorded_at_epoch_millis: at,
        };
        self.state.add_expansion(e.clone());
        Ok(e)
    }

    /// The parents of a workflow, in the order recorded.
    pub fn parents_of(&self, workflow_id: &str) -> Vec<String> {
        self.state.parents_of(workflow_id)
    }

    /// Every ancestor of a workflow (not itself), nearest first.
    pub fn ancestors_of(&self, workflow_id: &str) -> Vec<String> {
        self.state.ancestors_of(workflow_id)
    }

    /// The workflows that continue this one directly, in the order recorded.
    pub fn children_of(&self, workflow_id: &str) -> Vec<String> {
        self.state
            .parents
            .iter()
            .filter(|p| p.parent_workflow_id == workflow_id)
            .map(|p| p.workflow_id.clone())
            .collect()
    }

    /// The project a workflow belongs to (its latest membership record), or none.
    pub fn project_of(&self, workflow_id: &str) -> Option<String> {
        self.state.latest_project.get(workflow_id).cloned()
    }

    /// Records that `project_id` is part of `repository_id`. False when that was already recorded.
    pub fn link_repository(
        &mut self,
        project_id: &str,
        repository_id: &str,
        at: i64,
    ) -> Result<bool> {
        if project_id.trim().is_empty() || repository_id.trim().is_empty() {
            return Err(MemoryError::Invalid(
                "A repository link names a project and a repository".into(),
            ));
        }
        if self
            .repositories_of(project_id)
            .iter()
            .any(|r| r == repository_id)
        {
            return Ok(false);
        }
        self.state.add_repository(MemoryRepositoryRecord {
            project_id: project_id.into(),
            repository_id: repository_id.into(),
            recorded_at_epoch_millis: at,
        });
        Ok(true)
    }

    /// The repositories a project has been linked to, in the order recorded.
    pub fn repositories_of(&self, project_id: &str) -> Vec<String> {
        self.state
            .repositories_by_project
            .get(project_id)
            .cloned()
            .unwrap_or_default()
    }

    /// Every workflow of `project_id`, including those of the projects it has incorporated (transitively).
    pub fn project_workflows(&self, project_id: &str) -> Vec<String> {
        self.state
            .workflows_in(&self.state.expanded(&[project_id.to_string()]))
    }

    /// Every workflow of every project linked to `repository_id` (with their expansions), in the order registered.
    pub fn repository_workflows(&self, repository_id: &str) -> Vec<String> {
        let roots = self
            .state
            .projects_by_repository
            .get(repository_id)
            .cloned()
            .unwrap_or_default();
        self.state.workflows_in(&self.state.expanded(&roots))
    }

    /// The other workflows of the run's project, then those of the other projects of its repository;
    /// neither holds the run, an ancestor, or the other's entries.
    fn collective_of(&self, workflow_id: &str) -> (Vec<String>, Vec<String>) {
        let Some(project) = self.project_of(workflow_id) else {
            return (Vec::new(), Vec::new());
        };
        let mut seen: HashSet<String> = self.ancestors_of(workflow_id).into_iter().collect();
        seen.insert(workflow_id.to_string());
        let mut in_project = self.project_workflows(&project);
        in_project.retain(|w| seen.insert(w.clone()));
        let siblings: Vec<String> = self
            .repositories_of(&project)
            .iter()
            .flat_map(|r| {
                self.state
                    .projects_by_repository
                    .get(r)
                    .into_iter()
                    .flatten()
            })
            .cloned()
            .collect();
        let mut in_repository = self.state.workflows_in(&self.state.expanded(&siblings));
        in_repository.retain(|w| seen.insert(w.clone()));
        (in_project, in_repository)
    }

    /// The banks above a run's lineage, all of them, in the order recall walks them: project, then repository.
    pub fn heredity_of(&self, workflow_id: &str) -> Vec<String> {
        let (mut project, repository) = self.collective_of(workflow_id);
        project.extend(repository);
        project
    }

    /// Workflows whose banks a run's habits may read, read-only: the newest [`MAX_READ_ONLY_NEIGHBOURS`]
    /// of its project and then of its repository ([`MemoryLineage::heredity_of`]).
    pub fn read_only_neighbours_of(&self, workflow_id: &str) -> Vec<String> {
        fn newest(mut all: Vec<String>) -> Vec<String> {
            all.split_off(all.len().saturating_sub(MAX_READ_ONLY_NEIGHBOURS))
        }
        let (project, repository) = self.collective_of(workflow_id);
        let mut out = newest(project);
        out.extend(newest(repository));
        out
    }

    /// The lineage path from `producer` to `reader` through parent links (shortest), or none when
    /// `producer` is neither `reader` nor one of its ancestors.
    pub fn lineage_path(&self, producer: &str, reader: &str) -> Option<Vec<String>> {
        if producer == reader {
            return Some(vec![reader.to_string()]);
        }
        let mut came_from: HashMap<String, String> = HashMap::new();
        let mut queue = VecDeque::from([reader.to_string()]);
        let mut seen: HashSet<String> = HashSet::from([reader.to_string()]);
        while let Some(current) = queue.pop_front() {
            for parent in self.state.parents_of(&current) {
                if seen.insert(parent.clone()) {
                    came_from.insert(parent.clone(), current.clone());
                    if parent == producer {
                        let mut path = vec![producer.to_string()];
                        let mut step = producer.to_string();
                        while step != reader {
                            step = came_from[&step].clone();
                            path.push(step.clone());
                        }
                        return Some(path);
                    }
                    queue.push_back(parent);
                }
            }
        }
        None
    }

    /// Whether a workflow has several parents.
    pub fn is_merge(&self, workflow_id: &str) -> bool {
        self.state.parents_of(workflow_id).len() > 1
    }
}

/// `memoryBankFileStem`: `w-` plus the id's stable hash and a readable prefix. The bank is the file `<stem>.db`.
pub fn memory_bank_file_stem(workflow_id: &str) -> Result<String> {
    if workflow_id.trim().is_empty() {
        return Err(MemoryError::Invalid(
            "A memory bank belongs to a workflow".into(),
        ));
    }
    let mut readable = String::new();
    let mut pending_dash = false;
    for c in workflow_id.to_lowercase().chars() {
        if c.is_ascii_lowercase() || c.is_ascii_digit() {
            if pending_dash && !readable.is_empty() {
                readable.push('-');
            }
            pending_dash = false;
            readable.push(c);
        } else {
            pending_dash = true;
        }
    }
    // Kotlin trims before it takes 32, not after.
    let readable: String = readable.chars().take(32).collect();
    Ok(if readable.is_empty() {
        format!("w-{}", stable_hash(workflow_id))
    } else {
        format!("w-{}-{}", stable_hash(workflow_id), readable)
    })
}
