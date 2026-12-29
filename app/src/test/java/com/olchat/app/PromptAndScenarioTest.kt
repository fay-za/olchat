package com.olchat.app

import com.olchat.app.domain.model.Milestone
import com.olchat.app.domain.model.MilestoneStatus
import com.olchat.app.domain.model.ScenarioOrder
import com.olchat.app.domain.prompt.BudgetMessage
import com.olchat.app.domain.prompt.ContextBudget
import com.olchat.app.domain.prompt.FormatRule
import com.olchat.app.domain.prompt.PromptBuilder
import com.olchat.app.domain.prompt.PromptCharacter
import com.olchat.app.domain.prompt.PromptInput
import com.olchat.app.domain.prompt.PromptPersona
import com.olchat.app.domain.prompt.PromptTemplates
import com.olchat.app.domain.prompt.TokenEstimator
import com.olchat.app.domain.provider.ChatMessage
import com.olchat.app.domain.scenario.ScenarioDirector
import com.olchat.app.domain.scenario.ScenarioStateMachine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptBuilderTest {
    private val mira = PromptCharacter("Mira", description = "A lighthouse keeper.", personality = "Warm, teasing.", scenarioText = "A stormy night.", exampleDialogue = "{{user}}: Hi\n{{char}}: *She waves.* \"Hello.\"", pronouns = "she/her")
    private val history = listOf(ChatMessage(ChatMessage.Role.ASSISTANT, "*She smiles.* \"Welcome.\""), ChatMessage(ChatMessage.Role.USER, "Nice to meet you."))

    @Test fun sectionsAppearInRequiredOrder() {
        val prompt = PromptBuilder.build(
            PromptInput(
                character = mira,
                persona = PromptPersona("Alex", "A tired traveler."),
                pinnedMemories = listOf("Mira's birthday is in May."),
                summary = "They met on the pier.",
                scenarioInstruction = "[Hidden story direction] beat",
                history = history,
                userMessage = "What happened next?",
            ),
        )
        val s = prompt.systemPrompt
        val iChar = s.indexOf("You are Mira")
        val iPersona = s.indexOf("THE USER")
        val iPinned = s.indexOf("PINNED MEMORIES")
        val iSummary = s.indexOf("SUMMARY OF EARLIER CONVERSATION")
        val iRule = s.indexOf("MESSAGE FORMAT RULE")
        val iScenario = s.indexOf("[Hidden story direction]")
        assertTrue(iChar in 0 until iPersona)
        assertTrue(iPersona < iPinned); assertTrue(iPinned < iSummary); assertTrue(iSummary < iRule); assertTrue(iRule < iScenario)
        assertTrue(s.contains("A lighthouse keeper.")); assertTrue(s.contains("Warm, teasing.")); assertTrue(s.contains("A stormy night."))
        assertTrue(s.contains("Alex")); assertTrue(s.contains("Mira's birthday is in May.")); assertTrue(s.contains("They met on the pier."))
        // messages: system first, then history, then the new user message
        assertEquals(ChatMessage.Role.SYSTEM, prompt.messages.first().role)
        assertEquals(listOf(ChatMessage.Role.ASSISTANT, ChatMessage.Role.USER, ChatMessage.Role.USER), prompt.messages.drop(1).map { it.role })
        assertEquals("What happened next?", prompt.messages.last().content)
        assertEquals(s, prompt.messages.first().content)
    }

    @Test fun optionalSectionsAreOmittedWhenEmpty() {
        val prompt = PromptBuilder.build(PromptInput(character = mira.copy(description = "", personality = "", scenarioText = "", exampleDialogue = "")))
        assertFalse(prompt.systemPrompt.contains("THE USER"))
        assertFalse(prompt.systemPrompt.contains("PINNED MEMORIES"))
        assertFalse(prompt.systemPrompt.contains("SUMMARY OF EARLIER"))
        assertFalse(prompt.systemPrompt.contains("Hidden story direction"))
        assertEquals(1, prompt.messages.size)
    }

    @Test fun formatRuleFollowsCharacterToggleAndGlobalDefault() {
        val on = PromptBuilder.systemPrompt(PromptInput(character = mira))
        assertTrue(on.contains("MESSAGE FORMAT RULE"))
        assertTrue(on.contains("Mira (she/her)"))
        assertTrue(on.contains("*Mira picks up her pen"))
        assertTrue(on.contains("\"I missed you more than I expected.\""))
        assertTrue(on.contains("Never write an action in first person"))
        assertTrue(on.contains("using \"Mira\" or pronouns instead of repeating the name"))

        // character override off wins over global on
        assertFalse(PromptBuilder.systemPrompt(PromptInput(character = mira.copy(formatRuleEnabled = false), globalFormatRuleEnabled = true)).contains("MESSAGE FORMAT RULE"))
        // character override on wins over global off
        assertTrue(PromptBuilder.systemPrompt(PromptInput(character = mira.copy(formatRuleEnabled = true), globalFormatRuleEnabled = false)).contains("MESSAGE FORMAT RULE"))
        // null follows global
        assertFalse(PromptBuilder.systemPrompt(PromptInput(character = mira, globalFormatRuleEnabled = false)).contains("MESSAGE FORMAT RULE"))
    }

    @Test fun pronounsAreIncludedOrNameIsUsedWhenMissing() {
        val he = FormatRule.text("Mira", "he/him")
        assertTrue(he.contains("Mira (he/him)")); assertTrue(he.contains("picks up his pen")); assertTrue(he.contains("*He steps closer.*"))
        val they = FormatRule.text("Mira", "they/them")
        assertTrue(they.contains("picks up their pen")); assertTrue(they.contains("*They step closer.*"))
        val none = FormatRule.text("Mira", "none")
        assertTrue(none.contains("Pronouns: none are set for Mira"))
        assertTrue(none.contains("you may also use pronouns that fit the character's description"))
        assertTrue(none.contains("*Mira picks up a pen and smiles softly.*"))
        assertTrue(none.contains("*Mira steps closer.*"))
        assertFalse(none.contains("she/her"))
        val blank = FormatRule.text("Mira", "")
        assertTrue(blank.contains("Pronouns: none are set for Mira"))
    }

    @Test fun formatRuleUsesShortNameAndAllowsPronouns() {
        val rule = FormatRule.text("Mira Nightshade", "she/her")
        assertTrue(rule.contains("*Mira picks up her pen and smiles softly.*"))
        assertTrue(rule.contains("Mira Nightshade can be called just \"Mira\" (first name)"))
        assertTrue(rule.contains("no need to repeat the full name"))
        assertFalse(rule.contains("*Mira Nightshade picks up"))
        val none = FormatRule.text("Mira Nightshade", "none")
        assertTrue(none.contains("Using \"Mira\" is always fine"))
        assertFalse(none.contains("*Mira Nightshade picks up"))
        assertEquals("Mira", FormatRule.shortName("Mira Nightshade"))
        assertEquals("Mira", FormatRule.shortName("Dr. Mira Vane"))
        assertEquals("Wren", FormatRule.shortName("Professor Wren"))
        assertEquals("Aria", FormatRule.shortName("Aria"))
        assertEquals("Aria", FormatRule.shortName("  Aria  "))
    }

    @Test fun groupChatRuleIsPerSpeaker() {
        val other = PromptCharacter("Jonas", description = "A rival smuggler.", pronouns = "he/him")
        val prompt = PromptBuilder.systemPrompt(PromptInput(character = mira, otherParticipants = listOf(other)))
        assertTrue(prompt.contains("Other participants in this group chat"))
        assertTrue(prompt.contains("Jonas: A rival smuggler."))
        assertTrue(prompt.contains("This is a group chat."))
        assertTrue(prompt.contains("Mira (she/her)"))
        // the speaking character's rule does not narrate the other participant as the speaker
        assertFalse(prompt.contains("Jonas (he/him)"))
    }

    @Test fun onlyActiveMilestoneIsEverInThePrompt() {
        val m1 = Milestone("m1", "The confession", "Mira admits she knew about the letters.", notes = "During a quiet moment.")
        val m2 = Milestone("m2", "The SECRET_TWIST arrives", "A stranger reveals the twist.", pacingMinMessages = 6)
        val m3 = Milestone("m3", "Finale", "They leave the island together.")
        val ids = listOf("m1", "m2", "m3")
        val progress = ScenarioStateMachine.onMarker(ScenarioStateMachine.initial(ids), ids, "msg-1", 0)
        val instruction = ScenarioDirector.instruction(listOf(m1, m2, m3), progress, "Mira")!!
        assertTrue(instruction.contains("The SECRET_TWIST arrives"))
        assertFalse(instruction.contains("The confession"))
        assertFalse(instruction.contains("They leave the island together"))
        assertTrue(instruction.contains("not before about 6 messages"))
        assertTrue(instruction.contains("[[milestone_done]]"))
        assertTrue(instruction.contains("never mention", ignoreCase = true))
        val prompt = PromptBuilder.systemPrompt(PromptInput(character = mira, scenarioInstruction = instruction))
        assertFalse(prompt.contains("The confession")); assertFalse(prompt.contains("Finale"))
        // no active milestone left -> no instruction
        val done = ScenarioStateMachine.manualComplete(progress, ids, "m2").let { ScenarioStateMachine.manualComplete(it, ids, "m3") }
        assertNull(ScenarioDirector.instruction(listOf(m1, m2, m3), done, "Mira"))
    }

    @Test fun templatesFollowTheFormatRule() {
        val summary = PromptTemplates.summarize("Old summary", history, listOf("Mira"))
        assertTrue(summary[0].content.contains("names, facts, relationships"))
        assertTrue(summary[1].content.contains("Old summary")); assertTrue(summary[1].content.contains("Welcome."))
        val judge = PromptTemplates.judgeMilestone("Title", "What happens", "Mira", history)
        assertTrue(judge[0].content.contains("YES or NO"))
        assertTrue(PromptTemplates.judgeSaysYes("YES\nThe beat happened.")); assertTrue(PromptTemplates.judgeSaysYes("  yes, it did"))
        assertFalse(PromptTemplates.judgeSaysYes("NO. Not yet."))
        val assist = PromptTemplates.cardAssist(PromptTemplates.AssistKind.GREETING, "A warm welcome", mira)
        assertTrue(assist[0].content.contains("MESSAGE FORMAT RULE"))
        assertTrue(assist[0].content.contains("Mira (she/her)"))
        assertTrue(assist[1].content.contains("A warm welcome"))
        assertNotNull(TokenEstimator.estimate("12345678"))
    }
}

class ContextBudgetTest {
    private fun history(n: Int, tokens: Int = 50) = (1..n).map { BudgetMessage("m$it", tokens) }

    @Test fun noSummaryWhileUnderSeventyPercent() {
        val plan = ContextBudget.plan(systemTokens = 500, historyOldestFirst = history(20), reserveTokens = 300, contextLimit = 8192)
        // 500 + 1000 + 300 = 1800 << 5734
        assertEquals(0, plan.summarizeCount); assertFalse(plan.needsSummary); assertEquals(20, plan.keepCount)
        assertEquals(1800, plan.totalTokens); assertFalse(plan.nearLimit)
    }

    @Test fun overThresholdSummarizesOldestUntilUnderTargetAndKeepsRecent() {
        // limit 4000 -> threshold 2800, target 2200; system 500 + reserve 300 = 800; history 60 x 50 = 3000 -> total 3800
        val plan = ContextBudget.plan(systemTokens = 500, historyOldestFirst = history(60), reserveTokens = 300, contextLimit = 4000)
        assertTrue(plan.needsSummary)
        assertTrue(plan.summarizeCount > 0)
        // 800 + (60-k)*50 <= 2200 -> 60-k <= 28 -> k >= 32
        assertEquals(32, plan.summarizeCount)
        assertEquals(28, plan.keepCount)
        assertTrue(plan.totalTokens <= 2200)
    }

    @Test fun alwaysKeepsTheNewestMessagesWhenSystemPromptIsHuge() {
        val plan = ContextBudget.plan(systemTokens = 3900, historyOldestFirst = history(10, 40), reserveTokens = 100, contextLimit = 4000, minRecentKeep = 4)
        assertEquals(6, plan.summarizeCount)
        assertEquals(4, plan.keepCount)
        assertTrue(plan.nearLimit) // even after summarizing, 3900 + 160 + 100 > 85% of 4000
    }

    @Test fun tinyHistoryIsNeverSummarizedBelowMinKeep() {
        val plan = ContextBudget.plan(systemTokens = 2000, historyOldestFirst = history(3, 100), reserveTokens = 200, contextLimit = 3000)
        assertEquals(0, plan.summarizeCount)
        assertEquals(3, plan.keepCount)
        assertTrue(plan.needsSummary.not())
    }

    @Test fun customFractionsAreRespected() {
        val plan = ContextBudget.plan(500, history(20, 100), 0, contextLimit = 4000, thresholdFraction = 0.5f, targetFraction = 0.3f, minRecentKeep = 2)
        // initial 2500 > 2000 -> summarize oldest until <= 1200: 500 + (20-k)*100 <= 1200 -> k >= 13
        assertEquals(13, plan.summarizeCount)
        assertEquals(1200, plan.totalTokens)
    }
}

class ScenarioStateMachineTest {
    private val ids = listOf("m1", "m2", "m3")

    @Test fun initialAndAdvanceOnMarker() {
        val s0 = ScenarioStateMachine.initial(ids)
        assertEquals(listOf(MilestoneStatus.ACTIVE, MilestoneStatus.PENDING, MilestoneStatus.PENDING), s0.map { it.status })
        assertEquals("m1", ScenarioStateMachine.active(s0)!!.milestoneId)
        val s1 = ScenarioStateMachine.onMarker(s0, ids, "msg1", 0)
        assertEquals(MilestoneStatus.COMPLETED, s1[0].status); assertEquals("msg1", s1[0].completedByMessageId); assertEquals(0, s1[0].completedByAlternateIndex)
        assertEquals(MilestoneStatus.ACTIVE, s1[1].status)
        val s2 = ScenarioStateMachine.onMarker(s1, ids, "msg2", 1)
        assertEquals(MilestoneStatus.ACTIVE, s2[2].status); assertEquals(1, s2[1].completedByAlternateIndex)
        val s3 = ScenarioStateMachine.onMarker(s2, ids, "msg3", 0)
        assertNull(ScenarioStateMachine.active(s3))
        // an extra marker when nothing is active changes nothing
        assertEquals(s3, ScenarioStateMachine.onMarker(s3, ids, "msg4", 0))
    }

    @Test fun onlyTheActiveMilestoneCompletes() {
        val s0 = ScenarioStateMachine.initial(ids)
        val s1 = ScenarioStateMachine.onMarker(s0, ids, "msg1", 0)
        // the next marker completes whichever milestone is active now (m2), never a later one directly
        val again = ScenarioStateMachine.onMarker(s1, ids, "msg1b", 0)
        assertEquals(MilestoneStatus.COMPLETED, again[1].status); assertEquals("msg1b", again[1].completedByMessageId)
        assertEquals(MilestoneStatus.ACTIVE, again[2].status); assertNull(again[2].completedByMessageId)
        assertEquals(MilestoneStatus.COMPLETED, again[0].status); assertEquals("msg1", again[0].completedByMessageId)
    }

    @Test fun rewindOrDeleteRevertsTheCompletingMilestone() {
        val s2 = ScenarioStateMachine.onMarker(ScenarioStateMachine.onMarker(ScenarioStateMachine.initial(ids), ids, "msg1", 0), ids, "msg2", 0)
        // deleting the message that completed m1 reverts m1 to active and pushes m2 back to pending
        val reverted = ScenarioStateMachine.onMessageRemoved(s2, ids, "msg1")
        assertEquals(MilestoneStatus.ACTIVE, reverted[0].status); assertNull(reverted[0].completedByMessageId)
        assertEquals(MilestoneStatus.PENDING, reverted[1].status); assertNull(reverted[1].completedByMessageId)
        assertEquals(MilestoneStatus.PENDING, reverted[2].status)
        // deleting a message that never completed anything keeps progress
        val s1 = ScenarioStateMachine.onMarker(ScenarioStateMachine.initial(ids), ids, "msg1", 0)
        assertEquals(s1, ScenarioStateMachine.onMessageRemoved(s1, ids, "unrelated"))
    }

    @Test fun swipingAwayTheCompletingAlternateRevertsAndSwipingBackRestores() {
        val s1 = ScenarioStateMachine.onMarker(ScenarioStateMachine.initial(ids), ids, "msg1", 0)
        // user swipes to alternate 1 (no marker): m1 reverts to active
        val swiped = ScenarioStateMachine.onAlternateSelected(s1, ids, "msg1", 1, emptySet())
        assertEquals(MilestoneStatus.ACTIVE, swiped[0].status)
        assertEquals(1, swiped.count { it.status == MilestoneStatus.ACTIVE })
        // swiping back to alternate 0, which carries the marker, completes m1 again and activates m2
        val back = ScenarioStateMachine.onAlternateSelected(swiped, ids, "msg1", 0, setOf("m1"))
        assertEquals(MilestoneStatus.COMPLETED, back[0].status); assertEquals(0, back[0].completedByAlternateIndex)
        assertEquals(MilestoneStatus.ACTIVE, back[1].status)
        // selecting a second alternate on msg2 after m2 completed reverts m2 but keeps m1 completed
        val s2 = ScenarioStateMachine.onMarker(back, ids, "msg2", 0)
        val swiped2 = ScenarioStateMachine.onAlternateSelected(s2, ids, "msg2", 1, emptySet())
        assertEquals(MilestoneStatus.COMPLETED, swiped2[0].status)
        assertEquals(MilestoneStatus.ACTIVE, swiped2[1].status)
        assertEquals(MilestoneStatus.PENDING, swiped2[2].status)
        // re-selecting the same alternate with the marker is harmless
        assertEquals(s2, ScenarioStateMachine.onAlternateSelected(s2, ids, "msg2", 0, setOf("m2")))
    }

    @Test fun manualCompleteSkipResetAndEditedScenarios() {
        val s0 = ScenarioStateMachine.initial(ids)
        val skipped = ScenarioStateMachine.manualSkip(s0, ids, "m1")
        assertEquals(MilestoneStatus.SKIPPED, skipped[0].status); assertEquals("m2", ScenarioStateMachine.active(skipped)!!.milestoneId)
        val completedByHand = ScenarioStateMachine.manualComplete(skipped, ids, "m2")
        assertEquals(MilestoneStatus.COMPLETED, completedByHand[1].status); assertNull(completedByHand[1].completedByMessageId)
        assertEquals("m3", ScenarioStateMachine.active(completedByHand)!!.milestoneId)
        assertEquals(listOf("m2"), completedByHand.filter { it.status == MilestoneStatus.COMPLETED }.map { it.milestoneId })
        assertEquals(MilestoneStatus.SKIPPED, completedByHand[0].status)
        val reset = ScenarioStateMachine.reset(ids)
        assertEquals(listOf(MilestoneStatus.ACTIVE, MilestoneStatus.PENDING, MilestoneStatus.PENDING), reset.map { it.status })
        // a deleted milestone disappears; new ones are added; a missing ACTIVE is restored
        val afterEdit = ScenarioStateMachine.onMilestoneDeleted(reset, listOf("m1", "m3", "m4"))
        assertEquals(listOf("m1", "m3", "m4"), afterEdit.map { it.milestoneId })
        assertEquals(MilestoneStatus.ACTIVE, afterEdit[0].status)
        assertEquals(MilestoneStatus.PENDING, afterEdit[2].status)
        val noActive = listOf(com.olchat.app.domain.model.MilestoneProgress("m1", MilestoneStatus.COMPLETED), com.olchat.app.domain.model.MilestoneProgress("m2", MilestoneStatus.PENDING))
        assertEquals(MilestoneStatus.ACTIVE, ScenarioStateMachine.normalize(noActive, listOf("m1", "m2"))[1].status)
    }
}

class GroupDirectorTest {
    private val ids = listOf("a", "b", "c")
    private val names = mapOf("a" to "Mira", "b" to "Orin", "c" to "Talia Stone")

    @Test fun singleCharacterAlwaysSpeaks() {
        assertEquals("a", com.olchat.app.domain.group.GroupDirector.nextSpeakerId(listOf("a"), null, "hello", names))
        assertEquals(null, com.olchat.app.domain.group.GroupDirector.nextSpeakerId(emptyList(), null, "hello", names))
    }

    @Test fun speakersRotateRoundRobinAfterTheLastSpeaker() {
        val d = com.olchat.app.domain.group.GroupDirector
        assertEquals("a", d.nextSpeakerId(ids, null, "hi all", names))
        assertEquals("b", d.nextSpeakerId(ids, "a", "hi all", names))
        assertEquals("c", d.nextSpeakerId(ids, "b", "hi all", names))
        assertEquals("a", d.nextSpeakerId(ids, "c", "hi all", names))
        // a removed character falls back to the first speaker
        assertEquals("a", d.nextSpeakerId(ids, "ghost", "hi", names))
        // unknown mention is ignored -> rotation
        assertEquals("b", d.nextSpeakerId(ids, "a", "@Nobody hello", names))
    }

    @Test fun atMentionPicksTheCharacterCaseInsensitively() {
        val d = com.olchat.app.domain.group.GroupDirector
        assertEquals("c", d.nextSpeakerId(ids, "a", "@talia stone what do you think?", names))
        assertEquals("b", d.nextSpeakerId(ids, "b", "Hey @ORIN!", names))
        assertEquals(listOf("a", "c"), d.mentionedIds(ids, "@Mira and @Talia Stone maybe?", names))
        assertEquals(emptyList<String>(), d.mentionedIds(ids, "no mentions here", names))
    }

    @Test fun historyPrefixesOnlyInGroupChats() {
        val d = com.olchat.app.domain.group.GroupDirector
        assertEquals("", d.speakerPrefix(emptyMap(), "a"))
        assertEquals("Mira: ", d.speakerPrefix(names, "a"))
        assertEquals("Mira: ", d.speakerPrefix(names, "deleted-character"))
    }

    @Test fun groupPromptListsOtherParticipantsAndExplainsNamePrefixes() {
        val d = com.olchat.app.domain.group.GroupDirector
        val mira = PromptCharacter("Mira", description = "Lighthouse keeper.")
        val orin = PromptCharacter("Orin", personality = "Grumpy sailor.")
        val sys = PromptBuilder.systemPrompt(PromptInput(character = mira, otherParticipants = listOf(orin)))
        assertTrue(sys.contains("Other participants in this group chat:"))
        assertTrue(sys.contains("- Orin: Grumpy sailor."))
        assertTrue(sys.contains("GROUP CHAT"))
        assertTrue(sys.contains("prefixed with the speaker's name"))
        assertTrue(sys.contains("Write ONLY Mira's next message"))
        // no group section for one-on-one chats
        val solo = PromptBuilder.systemPrompt(PromptInput(character = mira))
        assertFalse(solo.contains("GROUP CHAT"))
        assertFalse(solo.contains("Other participants"))
        // group history entries are attributed to their speaker
        assertEquals("Mira: *waves* \"Hi\"", d.speakerPrefix(names, "a") + "*waves* \"Hi\"")
    }
}
