package com.olchat.app.domain.model

import kotlinx.serialization.Serializable

@Serializable
data class Milestone(
    val id: String,
    val title: String = "",
    val whatMustHappen: String = "",
    val notes: String = "",
    /** Optional pacing hint: "not before about N messages". */
    val pacingMinMessages: Int? = null,
    /** Optional pacing hint: "within about N messages". */
    val pacingMaxMessages: Int? = null,
)

@Serializable
enum class ScenarioOrder { STRICT, FLEXIBLE }

@Serializable
enum class MilestoneStatus { PENDING, ACTIVE, COMPLETED, SKIPPED }

@Serializable
data class MilestoneProgress(
    val milestoneId: String,
    val status: MilestoneStatus = MilestoneStatus.PENDING,
    val completedByMessageId: String? = null,
    val completedByAlternateIndex: Int? = null,
)

/** Per-alternate metadata stored on a character message. */
@Serializable
data class AlternateMeta(
    val completedMilestoneIds: List<String> = emptyList(),
    val partial: Boolean = false,
)
