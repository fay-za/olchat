package com.olchat.app

import com.olchat.app.domain.format.BoldText
import com.olchat.app.domain.format.MessageParser
import com.olchat.app.domain.format.ScenarioMarkers
import com.olchat.app.domain.format.Segment
import com.olchat.app.domain.format.SegmentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageParserTest {
    private fun action(t: String) = Segment(SegmentType.ACTION, t)
    private fun dialogue(t: String) = Segment(SegmentType.DIALOGUE, t)

    @Test fun mainExampleGivesActionDialogueAction() {
        val raw = "*Mira smiles.* \"Hello, I'm glad you came.\" *She steps aside.*"
        assertEquals(listOf(action("Mira smiles."), dialogue("Hello, I'm glad you came."), action("She steps aside.")), MessageParser.parse(raw))
    }

    @Test fun emphasisInsideQuotesStaysDialogue() {
        assertEquals(listOf(dialogue("I *really* mean it")), MessageParser.parse("\"I *really* mean it\""))
    }

    @Test fun quotesInsideActionStayInAction() {
        assertEquals(listOf(action("she whispers \"come here\"")), MessageParser.parse("*she whispers \"come here\"*"))
    }

    @Test fun mathWithSpacesIsNotAnAction() {
        assertEquals(listOf(dialogue("5 * 3 = 15")), MessageParser.parse("5 * 3 = 15"))
    }

    @Test fun plainTextIsDialogue() {
        assertEquals(listOf(dialogue("Hello there")), MessageParser.parse("Hello there"))
    }

    @Test fun unclosedActionRunsToEnd() {
        assertEquals(listOf(action("unfinished action")), MessageParser.parse("*unfinished action"))
    }

    @Test fun streamingUnclosedQuoteIsDialogue() {
        assertEquals(listOf(dialogue("Hello there")), MessageParser.parse("\"Hello there", streaming = true))
    }

    @Test fun streamingOpenedActionRendersAsAction() {
        assertEquals(listOf(dialogue("Hi")), MessageParser.parse("Hi"))
        assertEquals(listOf(action("Mira smi")), MessageParser.parse("*Mira smi", streaming = true))
        assertEquals(listOf(action("Mira smiles.")), MessageParser.parse("*Mira smiles.", streaming = true))
    }

    @Test fun boldIsNotAnAction() {
        assertEquals(listOf(dialogue("**bold** text")), MessageParser.parse("**bold** text"))
        assertEquals(listOf(dialogue("**a** and"), action("b")), MessageParser.parse("**a** and *b*"))
        assertEquals(listOf(dialogue("**a**"), action("b")), MessageParser.parse("**a** *b*"))
    }

    @Test fun boldInsideActionStaysInAction() {
        assertEquals(listOf(action("she is **very** angry")), MessageParser.parse("*she is **very** angry*"))
    }

    @Test fun escapesAreLiteral() {
        assertEquals(listOf(dialogue("*not an action*")), MessageParser.parse("\\*not an action\\*"))
        assertEquals(listOf(dialogue("\"quoted\"")), MessageParser.parse("\\\"quoted\\\""))
        assertEquals(listOf(dialogue("a \\ b")), MessageParser.parse("a \\ b"))
    }

    @Test fun apostrophesAreOrdinaryText() {
        assertEquals(listOf(dialogue("I'm fine, it's ok. 'Hi'")), MessageParser.parse("I'm fine, it's ok. 'Hi'"))
        assertEquals(listOf(dialogue("I’m fine, it’s ok")), MessageParser.parse("I’m fine, it’s ok"))
    }

    @Test fun curlyQuotesDelimitDialogue() {
        assertEquals(listOf(dialogue("Hello there"), action("She waves.")), MessageParser.parse("“Hello there” *She waves.*"))
        assertEquals(listOf(dialogue("Unclosed curly")), MessageParser.parse("“Unclosed curly", streaming = true))
    }

    @Test fun codeBlocksIgnoreMarkers() {
        val fenced = "Try this:\n```\n*x* \"y\"\n```\ndone"
        val segs = MessageParser.parse(fenced)
        assertEquals(1, segs.size)
        assertEquals(SegmentType.DIALOGUE, segs[0].type)
        assertTrue(segs[0].text.contains("*x* \"y\""))
        val inline = MessageParser.parse("Use `*x*` here")
        assertEquals(1, inline.size)
        assertEquals("Use `*x*` here", inline[0].text)
    }

    @Test fun multilineSegments() {
        val raw = "*She paces.\nShe stops.* \"Done.\"\n*She leaves.*"
        assertEquals(listOf(action("She paces.\nShe stops."), dialogue("Done."), action("She leaves.")), MessageParser.parse(raw))
    }

    @Test fun emptySegmentsAreDropped() {
        assertEquals(listOf(dialogue("Hi"), action("waves")), MessageParser.parse("\"Hi\" *waves* \"\"  "))
        assertEquals(emptyList<Segment>(), MessageParser.parse("   "))
        assertEquals(listOf(action("a")), MessageParser.parse("   *a*   "))
    }

    @Test fun multipleSegments() {
        val raw = "Hello *waves* \"How are you?\" *smiles* bye"
        assertEquals(listOf(dialogue("Hello"), action("waves"), dialogue("How are you?"), action("smiles"), dialogue("bye")), MessageParser.parse(raw))
    }

    @Test fun onlyClosingDelimiterRules() {
        assertEquals(listOf(dialogue("* smiles*")), MessageParser.parse("* smiles*"))
        assertEquals(listOf(action("a"), dialogue("b"), action("c")), MessageParser.parse("*a* b *c*"))
        assertEquals(listOf(dialogue("5 * 3 * 2")), MessageParser.parse("5 * 3 * 2"))
    }

    @Test fun actionOnlyAndDialogueOnlyMessages() {
        assertEquals(listOf(action("Smiles.")), MessageParser.parse("*Smiles.*"))
        assertEquals(listOf(dialogue("Hi there")), MessageParser.parse("\"Hi there\""))
        assertEquals("Hi there", MessageParser.dialogueOnly("*She smiles.* \"Hi there\" *She waves.*"))
        assertEquals("She smiles. She waves.", MessageParser.actionsOnly("*She smiles.* \"Hi there\" *She waves.*"))
        assertEquals("Hi there.", MessageParser.speechText("*She smiles.* \"Hi there.\"", includeActions = false))
        assertEquals("She smiles. Hi there.", MessageParser.speechText("*She smiles.* \"Hi there.\"", includeActions = true))
    }

    @Test fun hiddenScenarioMarkersAreRemoved() {
        assertTrue(ScenarioMarkers.containsMarker("Hi there [[milestone_done]]"))
        val (clean, done) = ScenarioMarkers.extractAndStrip("Hello. *She nods.* [[MILESTONE_DONE]]  ")
        assertTrue(done)
        assertEquals("Hello. *She nods.*", clean)
        val (clean2, done2) = ScenarioMarkers.extractAndStrip("No marker here")
        assertFalse(done2)
        assertEquals("No marker here", clean2)
        assertEquals(listOf(dialogue("Hello.")), MessageParser.parse("Hello. [[milestone_done]]"))
        // only completion markers are stripped; other brackets are ordinary text
        assertEquals(listOf(dialogue("Array [1] stays")), MessageParser.parse("Array [1] stays"))
    }

    @Test fun boldSplitter() {
        assertEquals(listOf("plain " to false, "bold" to true, " tail" to false), BoldText.split("plain **bold** tail"))
        assertEquals(listOf("**unclosed" to false), BoldText.split("**unclosed"))
        assertEquals(listOf("**" to false, "x" to true), BoldText.split("****x**"))
    }
}
