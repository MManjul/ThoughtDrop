package com.thoughtdrop.app

import com.google.gson.Gson
import com.thoughtdrop.app.data.ai.ParsedNoteResult
import com.thoughtdrop.app.data.model.NoteEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThoughtDropUnitTests {

    private val gson = Gson()

    @Test
    fun noteEntity_parsesKeyPointsAndActionItemsCleanly() {
        val note = NoteEntity(
            id = 1L,
            title = "Architecture Plan",
            category = "Strategy",
            summary = "Summary text",
            keyPointsJson = """["Point 1", "Point 2"]""",
            actionItemsJson = """["Task A", "Task B"]""",
            completedActionsJson = """["Task A"]""",
            transcript = "Full transcript"
        )

        assertEquals(listOf("Point 1", "Point 2"), note.getKeyPoints())
        assertEquals(listOf("Task A", "Task B"), note.getActionItems())
        assertEquals(setOf("Task A"), note.getCompletedActions())
    }

    @Test
    fun noteEntity_handlesMalformedJsonGracefully() {
        val note = NoteEntity(
            id = 2L,
            title = "Broken JSON",
            category = "Idea",
            summary = "Summary",
            keyPointsJson = "not-json",
            actionItemsJson = "{bad}",
            completedActionsJson = "",
            transcript = "Raw"
        )

        assertTrue(note.getKeyPoints().isEmpty())
        assertTrue(note.getActionItems().isEmpty())
        assertTrue(note.getCompletedActions().isEmpty())
    }

    @Test
    fun parsedNoteResult_deserializesCalendarEventFields() {
        val json = """
            {
              "title": "Mom's Birthday",
              "category": "Personal",
              "summary": "Celebrate Mom's birthday all day.",
              "keyPoints": ["Buy cake", "Call family"],
              "actionItems": ["Order flowers"],
              "transcript": "Save December 15 in my calendar for Mom's birthday",
              "isCalendarEvent": true,
              "eventDate": "2026-12-15",
              "eventTime": null,
              "eventType": "full_day",
              "eventTitle": "Mom's Birthday",
              "eventDescription": "All day birthday celebration",
              "recurrenceRule": "RRULE:FREQ=YEARLY",
              "recurrenceLabel": "Every Year"
            }
        """.trimIndent()

        val parsed = gson.fromJson(json, ParsedNoteResult::class.java)
        assertTrue(parsed.isCalendarEvent)
        assertEquals("2026-12-15", parsed.eventDate)
        assertNull(parsed.eventTime)
        assertEquals("full_day", parsed.eventType)
        assertEquals("Mom's Birthday", parsed.eventTitle)
        assertEquals("All day birthday celebration", parsed.eventDescription)
        assertEquals("RRULE:FREQ=YEARLY", parsed.recurrenceRule)
        assertEquals("Every Year", parsed.recurrenceLabel)
    }

    @Test
    fun parsedNoteResult_defaultsCalendarFieldsToFalseWhenOmitted() {
        val json = """
            {
              "title": "Quick Thought",
              "category": "Idea",
              "summary": "Just a quick idea.",
              "keyPoints": [],
              "actionItems": [],
              "transcript": "Just a quick idea"
            }
        """.trimIndent()

        val parsed = gson.fromJson(json, ParsedNoteResult::class.java)
        assertFalse(parsed.isCalendarEvent)
        assertNull(parsed.eventDate)
        assertNull(parsed.eventTime)
        assertNull(parsed.eventType)
    }
}
