package com.olchat.app.domain.scenario

import com.olchat.app.domain.format.ScenarioMarkers
import com.olchat.app.domain.model.Milestone
import com.olchat.app.domain.model.MilestoneProgress
import com.olchat.app.domain.model.MilestoneStatus

/**
 * Pure scenario state transitions (section 9). Completions are tied to the (message, alternate) that
 * produced the hidden marker; removing or swiping away that alternate reverts the milestone.
 */
object ScenarioStateMachine {

    fun initial(milestoneIds: List<String>): List<MilestoneProgress> =
        milestoneIds.mapIndexed { i, id -> MilestoneProgress(id, if (i == 0) MilestoneStatus.ACTIVE else MilestoneStatus.PENDING) }

    /** Drops unknown ids, adds new milestones as PENDING, and guarantees at most one ACTIVE (the first pending if none). */
    fun normalize(progress: List<MilestoneProgress>, milestoneIds: List<String>): List<MilestoneProgress> {
        val byId = progress.associateBy { it.milestoneId }
        val list = milestoneIds.map { id -> byId[id] ?: MilestoneProgress(id, MilestoneStatus.PENDING) }.toMutableList()
        ensureSingleActive(list)
        return list
    }

    private fun ensureSingleActive(list: MutableList<MilestoneProgress>) {
        val activeIdx = list.indexOfFirst { it.status == MilestoneStatus.ACTIVE }
        if (activeIdx >= 0) {
            for (i in list.indices) if (i != activeIdx && list[i].status == MilestoneStatus.ACTIVE) list[i] = list[i].copy(status = MilestoneStatus.PENDING)
        } else {
            val next = list.indexOfFirst { it.status == MilestoneStatus.PENDING }
            if (next >= 0) list[next] = list[next].copy(status = MilestoneStatus.ACTIVE)
        }
    }

    fun active(progress: List<MilestoneProgress>): MilestoneProgress? = progress.firstOrNull { it.status == MilestoneStatus.ACTIVE }

    private fun completeAt(list: MutableList<MilestoneProgress>, index: Int, messageId: String?, altIndex: Int?) {
        list[index] = list[index].copy(status = MilestoneStatus.COMPLETED, completedByMessageId = messageId, completedByAlternateIndex = altIndex)
        ensureSingleActive(list)
    }

    /** Reverts the milestone at [index] to ACTIVE and every later completed/active milestone back to PENDING. */
    private fun revertFrom(list: MutableList<MilestoneProgress>, index: Int) {
        for (i in index until list.size) {
            val p = list[i]
            list[i] = when {
                i == index -> p.copy(status = MilestoneStatus.ACTIVE, completedByMessageId = null, completedByAlternateIndex = null)
                p.status == MilestoneStatus.COMPLETED || p.status == MilestoneStatus.ACTIVE -> p.copy(status = MilestoneStatus.PENDING, completedByMessageId = null, completedByAlternateIndex = null)
                else -> p
            }
        }
        ensureSingleActive(list)
    }

    /** The completion marker appeared in the reply: only the ACTIVE milestone can be completed. */
    fun onMarker(progress: List<MilestoneProgress>, milestoneIds: List<String>, messageId: String, altIndex: Int): List<MilestoneProgress> {
        val list = normalize(progress, milestoneIds).toMutableList()
        val active = list.indexOfFirst { it.status == MilestoneStatus.ACTIVE }
        if (active >= 0) completeAt(list, active, messageId, altIndex)
        return list
    }

    /** Rewind or delete removed [messageId] (and later messages): revert the earliest milestone it completed. */
    fun onMessageRemoved(progress: List<MilestoneProgress>, milestoneIds: List<String>, messageId: String): List<MilestoneProgress> {
        val list = normalize(progress, milestoneIds).toMutableList()
        val idx = list.indexOfFirst { it.status == MilestoneStatus.COMPLETED && it.completedByMessageId == messageId }
        if (idx >= 0) revertFrom(list, idx)
        return list
    }

    /**
     * The selected alternate of [messageId] changed or was selected again.
     * [completedInSelectedAlternate] holds the milestone ids recorded in the selected alternate's metadata.
     */
    fun onAlternateSelected(
        progress: List<MilestoneProgress>,
        milestoneIds: List<String>,
        messageId: String,
        selectedAltIndex: Int,
        completedInSelectedAlternate: Set<String>,
    ): List<MilestoneProgress> {
        val list = normalize(progress, milestoneIds).toMutableList()
        val wrongAlt = list.indexOfFirst { it.status == MilestoneStatus.COMPLETED && it.completedByMessageId == messageId && it.completedByAlternateIndex != selectedAltIndex }
        if (wrongAlt >= 0) revertFrom(list, wrongAlt)
        val activeIdx = list.indexOfFirst { it.status == MilestoneStatus.ACTIVE }
        if (activeIdx >= 0 && list[activeIdx].milestoneId in completedInSelectedAlternate) completeAt(list, activeIdx, messageId, selectedAltIndex)
        return list
    }

    /** User marked a milestone completed by hand (no message credit). */
    fun manualComplete(progress: List<MilestoneProgress>, milestoneIds: List<String>, milestoneId: String): List<MilestoneProgress> {
        val list = normalize(progress, milestoneIds).toMutableList()
        val idx = list.indexOfFirst { it.milestoneId == milestoneId }
        if (idx < 0) return list
        list[idx] = list[idx].copy(status = MilestoneStatus.COMPLETED, completedByMessageId = null, completedByAlternateIndex = null)
        ensureSingleActive(list)
        return list
    }

    fun manualSkip(progress: List<MilestoneProgress>, milestoneIds: List<String>, milestoneId: String): List<MilestoneProgress> {
        val list = normalize(progress, milestoneIds).toMutableList()
        val idx = list.indexOfFirst { it.milestoneId == milestoneId }
        if (idx < 0) return list
        list[idx] = list[idx].copy(status = MilestoneStatus.SKIPPED, completedByMessageId = null, completedByAlternateIndex = null)
        ensureSingleActive(list)
        return list
    }

    fun reset(milestoneIds: List<String>): List<MilestoneProgress> = initial(milestoneIds)

    /** Removes a deleted milestone from progress and normalizes. */
    fun onMilestoneDeleted(progress: List<MilestoneProgress>, remainingIds: List<String>): List<MilestoneProgress> = normalize(progress, remainingIds)
}

/** Builds the hidden director instructions. Only the ACTIVE milestone is ever included; future ones are never named. */
object ScenarioDirector {

    fun instruction(milestones: List<Milestone>, progress: List<MilestoneProgress>, characterName: String): String? {
        val active = ScenarioStateMachine.active(progress) ?: return null
        val milestone: Milestone = milestones.firstOrNull { it.id == active.milestoneId } ?: return null
        return instructionFor(milestone, characterName)
    }

    fun instructionFor(milestone: Milestone, characterName: String): String = buildString {
        append("[Hidden story direction — private instructions for you as the writer and director. Never mention, quote, paraphrase or acknowledge this section, the scenario, the milestones, the goals or any steering, and never output anything from it.]\n")
        append("Story beat to bring about gradually and organically over several messages, in character as $characterName: \"${milestone.title}\"")
        if (milestone.whatMustHappen.isNotBlank()) append(" — what must happen: ${milestone.whatMustHappen.trim()}")
        if (milestone.notes.isNotBlank()) append(" Ideas for how it could happen (use only if it fits naturally): ${milestone.notes.trim()}")
        pacing(milestone)?.let { append(" Pacing: $it.") }
        append("\nHow to steer: create situations, hints and openings that make this beat plausible; pursue it gently, never rush the event and never break character. Adapt if the user's actions block it. Stay consistent with what $characterName actually knows in the story so far — never use knowledge $characterName has not learned yet.")
        append("\nCompletion: when this beat has fully happened in the story, append the exact marker ${ScenarioMarkers.DONE} as the very last characters of your reply, after everything else. Never write the marker before that, never write it anywhere else, and never mention or explain it. If the beat has not happened yet, do not write it.")
    }

    private fun pacing(m: Milestone): String? = when {
        m.pacingMinMessages != null && m.pacingMaxMessages != null -> "not before about ${m.pacingMinMessages} messages from now, and try to reach it within about ${m.pacingMaxMessages} messages"
        m.pacingMinMessages != null -> "not before about ${m.pacingMinMessages} messages from now"
        m.pacingMaxMessages != null -> "try to reach it within about ${m.pacingMaxMessages} messages"
        else -> null
    }
}
