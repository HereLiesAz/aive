package com.hereliesaz.geministrator

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import com.hereliesaz.geministrator.domain.RoleText
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.role_source_finder_name
import com.hereliesaz.geministrator.resources.role_source_finder_description
import com.hereliesaz.geministrator.resources.role_fact_checker_name
import com.hereliesaz.geministrator.resources.role_fact_checker_description
import com.hereliesaz.geministrator.resources.role_connected_reader_name
import com.hereliesaz.geministrator.resources.role_connected_reader_description
import com.hereliesaz.geministrator.resources.role_analyst_name
import com.hereliesaz.geministrator.resources.role_analyst_description
import com.hereliesaz.geministrator.resources.role_summariser_name
import com.hereliesaz.geministrator.resources.role_summariser_description
import com.hereliesaz.geministrator.resources.role_librarian_name
import com.hereliesaz.geministrator.resources.role_librarian_description
import com.hereliesaz.geministrator.resources.role_archivist_name
import com.hereliesaz.geministrator.resources.role_archivist_description
import com.hereliesaz.geministrator.resources.role_writer_name
import com.hereliesaz.geministrator.resources.role_writer_description
import com.hereliesaz.geministrator.resources.role_editor_name
import com.hereliesaz.geministrator.resources.role_editor_description
import com.hereliesaz.geministrator.resources.role_technical_writer_starter_name
import com.hereliesaz.geministrator.resources.role_technical_writer_starter_description
import com.hereliesaz.geministrator.resources.role_comms_drafter_name
import com.hereliesaz.geministrator.resources.role_comms_drafter_description
import com.hereliesaz.geministrator.resources.role_email_drafter_name
import com.hereliesaz.geministrator.resources.role_email_drafter_description
import com.hereliesaz.geministrator.resources.role_translator_name
import com.hereliesaz.geministrator.resources.role_translator_description
import com.hereliesaz.geministrator.resources.role_scriptwriter_name
import com.hereliesaz.geministrator.resources.role_scriptwriter_description
import com.hereliesaz.geministrator.resources.role_storyboarder_name
import com.hereliesaz.geministrator.resources.role_storyboarder_description
import com.hereliesaz.geministrator.resources.role_data_wrangler_name
import com.hereliesaz.geministrator.resources.role_data_wrangler_description
import com.hereliesaz.geministrator.resources.role_spreadsheet_builder_name
import com.hereliesaz.geministrator.resources.role_spreadsheet_builder_description
import com.hereliesaz.geministrator.resources.role_data_checker_name
import com.hereliesaz.geministrator.resources.role_data_checker_description
import com.hereliesaz.geministrator.resources.role_page_designer_name
import com.hereliesaz.geministrator.resources.role_page_designer_description
import com.hereliesaz.geministrator.resources.role_diagrammer_name
import com.hereliesaz.geministrator.resources.role_diagrammer_description
import com.hereliesaz.geministrator.resources.role_accessibility_checker_name
import com.hereliesaz.geministrator.resources.role_accessibility_checker_description
import com.hereliesaz.geministrator.resources.role_bug_reporter_name
import com.hereliesaz.geministrator.resources.role_bug_reporter_description
import com.hereliesaz.geministrator.resources.role_release_notes_writer_name
import com.hereliesaz.geministrator.resources.role_release_notes_writer_description
import com.hereliesaz.geministrator.resources.role_risk_assessor_name
import com.hereliesaz.geministrator.resources.role_risk_assessor_description
import com.hereliesaz.geministrator.resources.role_scheduler_name
import com.hereliesaz.geministrator.resources.role_scheduler_description
import com.hereliesaz.geministrator.resources.role_clarifier_name
import com.hereliesaz.geministrator.resources.role_clarifier_description
import com.hereliesaz.geministrator.resources.role_policy_drafter_name
import com.hereliesaz.geministrator.resources.role_policy_drafter_description
import com.hereliesaz.geministrator.resources.role_lesson_writer_name
import com.hereliesaz.geministrator.resources.role_lesson_writer_description
import com.hereliesaz.geministrator.resources.role_connected_editor_name
import com.hereliesaz.geministrator.resources.role_connected_editor_description
import com.hereliesaz.geministrator.resources.role_product_manager_name
import com.hereliesaz.geministrator.resources.role_product_manager_description
import com.hereliesaz.geministrator.resources.role_researcher_name
import com.hereliesaz.geministrator.resources.role_researcher_description
import com.hereliesaz.geministrator.resources.role_architect_name
import com.hereliesaz.geministrator.resources.role_architect_description
import com.hereliesaz.geministrator.resources.role_epa_representative_name
import com.hereliesaz.geministrator.resources.role_epa_representative_description
import com.hereliesaz.geministrator.resources.role_ux_designer_name
import com.hereliesaz.geministrator.resources.role_ux_designer_description
import com.hereliesaz.geministrator.resources.role_implementation_engineer_name
import com.hereliesaz.geministrator.resources.role_implementation_engineer_description
import com.hereliesaz.geministrator.resources.role_crash_test_dummy_name
import com.hereliesaz.geministrator.resources.role_crash_test_dummy_description
import com.hereliesaz.geministrator.resources.role_qa_engineer_name
import com.hereliesaz.geministrator.resources.role_qa_engineer_description
import com.hereliesaz.geministrator.resources.role_planner_name
import com.hereliesaz.geministrator.resources.role_planner_description
import com.hereliesaz.geministrator.resources.role_reviewer_name
import com.hereliesaz.geministrator.resources.role_reviewer_description
import com.hereliesaz.geministrator.resources.role_trainer_name
import com.hereliesaz.geministrator.resources.role_trainer_description
import com.hereliesaz.geministrator.resources.role_worker_name
import com.hereliesaz.geministrator.resources.role_worker_description
import com.hereliesaz.geministrator.resources.role_adversarial_reviewer_name
import com.hereliesaz.geministrator.resources.role_adversarial_reviewer_description
import com.hereliesaz.geministrator.resources.role_code_reviewer_name
import com.hereliesaz.geministrator.resources.role_code_reviewer_description
import com.hereliesaz.geministrator.resources.role_recovery_engineer_name
import com.hereliesaz.geministrator.resources.role_recovery_engineer_description
import com.hereliesaz.geministrator.resources.role_release_engineer_name
import com.hereliesaz.geministrator.resources.role_release_engineer_description
import com.hereliesaz.geministrator.resources.role_hall_monitor_name
import com.hereliesaz.geministrator.resources.role_hall_monitor_description
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The name and description of each starting-template role (domain/RoleStartingTemplates.kt) as string resources, by role id. */
internal val roleTextResources: Map<String, Pair<StringResource, StringResource>> = mapOf(
    "source-finder" to (Res.string.role_source_finder_name to Res.string.role_source_finder_description),
    "fact-checker" to (Res.string.role_fact_checker_name to Res.string.role_fact_checker_description),
    "connected-reader" to (Res.string.role_connected_reader_name to Res.string.role_connected_reader_description),
    "analyst" to (Res.string.role_analyst_name to Res.string.role_analyst_description),
    "summariser" to (Res.string.role_summariser_name to Res.string.role_summariser_description),
    "librarian" to (Res.string.role_librarian_name to Res.string.role_librarian_description),
    "archivist" to (Res.string.role_archivist_name to Res.string.role_archivist_description),
    "writer" to (Res.string.role_writer_name to Res.string.role_writer_description),
    "editor" to (Res.string.role_editor_name to Res.string.role_editor_description),
    "technical-writer-starter" to (Res.string.role_technical_writer_starter_name to Res.string.role_technical_writer_starter_description),
    "comms-drafter" to (Res.string.role_comms_drafter_name to Res.string.role_comms_drafter_description),
    "email-drafter" to (Res.string.role_email_drafter_name to Res.string.role_email_drafter_description),
    "translator" to (Res.string.role_translator_name to Res.string.role_translator_description),
    "scriptwriter" to (Res.string.role_scriptwriter_name to Res.string.role_scriptwriter_description),
    "storyboarder" to (Res.string.role_storyboarder_name to Res.string.role_storyboarder_description),
    "data-wrangler" to (Res.string.role_data_wrangler_name to Res.string.role_data_wrangler_description),
    "spreadsheet-builder" to (Res.string.role_spreadsheet_builder_name to Res.string.role_spreadsheet_builder_description),
    "data-checker" to (Res.string.role_data_checker_name to Res.string.role_data_checker_description),
    "page-designer" to (Res.string.role_page_designer_name to Res.string.role_page_designer_description),
    "diagrammer" to (Res.string.role_diagrammer_name to Res.string.role_diagrammer_description),
    "accessibility-checker" to (Res.string.role_accessibility_checker_name to Res.string.role_accessibility_checker_description),
    "bug-reporter" to (Res.string.role_bug_reporter_name to Res.string.role_bug_reporter_description),
    "release-notes-writer" to (Res.string.role_release_notes_writer_name to Res.string.role_release_notes_writer_description),
    "risk-assessor" to (Res.string.role_risk_assessor_name to Res.string.role_risk_assessor_description),
    "scheduler" to (Res.string.role_scheduler_name to Res.string.role_scheduler_description),
    "clarifier" to (Res.string.role_clarifier_name to Res.string.role_clarifier_description),
    "policy-drafter" to (Res.string.role_policy_drafter_name to Res.string.role_policy_drafter_description),
    "lesson-writer" to (Res.string.role_lesson_writer_name to Res.string.role_lesson_writer_description),
    "connected-editor" to (Res.string.role_connected_editor_name to Res.string.role_connected_editor_description),    "product-manager" to (Res.string.role_product_manager_name to Res.string.role_product_manager_description),
    "researcher" to (Res.string.role_researcher_name to Res.string.role_researcher_description),
    "architect" to (Res.string.role_architect_name to Res.string.role_architect_description),
    "epa-representative" to (Res.string.role_epa_representative_name to Res.string.role_epa_representative_description),
    "ux-designer" to (Res.string.role_ux_designer_name to Res.string.role_ux_designer_description),
    "implementation-engineer" to (Res.string.role_implementation_engineer_name to Res.string.role_implementation_engineer_description),
    "crash-test-dummy" to (Res.string.role_crash_test_dummy_name to Res.string.role_crash_test_dummy_description),
    "qa-engineer" to (Res.string.role_qa_engineer_name to Res.string.role_qa_engineer_description),
    "planner" to (Res.string.role_planner_name to Res.string.role_planner_description),
    "reviewer" to (Res.string.role_reviewer_name to Res.string.role_reviewer_description),
    "trainer" to (Res.string.role_trainer_name to Res.string.role_trainer_description),
    "worker" to (Res.string.role_worker_name to Res.string.role_worker_description),
    "adversarial-reviewer" to (Res.string.role_adversarial_reviewer_name to Res.string.role_adversarial_reviewer_description),
    "code-reviewer" to (Res.string.role_code_reviewer_name to Res.string.role_code_reviewer_description),
    "recovery-engineer" to (Res.string.role_recovery_engineer_name to Res.string.role_recovery_engineer_description),
    "release-engineer" to (Res.string.role_release_engineer_name to Res.string.role_release_engineer_description),
    "hall-monitor" to (Res.string.role_hall_monitor_name to Res.string.role_hall_monitor_description),
)

/**
 * Hands the starting roles' names and descriptions, in the person's language, to [RoleText] as the app draws, so the places that read a
 * role's name outside composition (the log, the projections) and the ones that draw it all say the same words. The stored role keeps its
 * English; [RoleText] uses these only while the stored text is still the template's own.
 */
@Composable
internal fun ProvideRoleText() {
    val names = roleTextResources.mapValues { stringResource(it.value.first) }
    val descriptions = roleTextResources.mapValues { stringResource(it.value.second) }
    SideEffect { RoleText.install(names, descriptions) }
}
