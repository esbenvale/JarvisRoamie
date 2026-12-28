package com.example.jarvisroamie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class CommandsTest {
    @Test
    fun mathUsesOperatorPrecedence() {
        assertEquals(14.0, Commands.evaluateMathExpression("2 + 3 * 4")!!, 0.0001)
        assertEquals(20.0, Commands.evaluateMathExpression("(2 + 3) * 4")!!, 0.0001)
        assertEquals(2.5, Commands.evaluateMathExpression("10 / 4")!!, 0.0001)
        assertEquals(8.0, Commands.evaluateMathExpression("2^3")!!, 0.0001)
    }

    @Test
    fun mathRejectsInvalidOrExecutableInput() {
        assertNull(Commands.evaluateMathExpression("1 / 0"))
        assertNull(Commands.evaluateMathExpression("2; rm -rf /"))
        assertNull(Commands.evaluateMathExpression("System.currentTimeMillis()"))
        assertNull(Commands.evaluateMathExpression(""))
    }

    @Test
    fun relativeReminderKeepsTaskAndDelay() {
        val now = 1_700_000_000_000L
        val reminder = Commands.parseReminder("remind me to call mom in 30 minutes", now)
        assertNotNull(reminder)
        assertEquals("call mom", reminder!!.task)
        assertEquals(now + 30 * 60_000L, reminder.remindAtMillis)
    }

    @Test
    fun secondRemindersKeepTheirDuration() {
        val now = 1_700_000_000_000L
        val reminder = Commands.parseReminder("remind me to stretch in 30 seconds", now)
        assertNotNull(reminder)
        assertEquals(now + 30_000L, reminder!!.remindAtMillis)
    }

    @Test
    fun absoluteReminderMovesToNextOccurrence() {
        val calendar = Calendar.getInstance().apply {
            set(2026, Calendar.JANUARY, 1, 12, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val reminder = Commands.parseReminder("remind me to stand up at 3 pm", calendar.timeInMillis)
        assertNotNull(reminder)
        assertEquals("stand up", reminder!!.task)
        assertTrue(reminder.remindAtMillis > calendar.timeInMillis)
    }

    @Test
    fun commandExtractionHandlesNaturalLanguage() {
        assertEquals("Ada", Commands.parseName("Call me Ada"))
        assertEquals("dark themes" to "dark themes", Commands.parsePreference("I like dark themes"))
        assertEquals("Settings", Commands.parsePointTarget("point to the Settings button"))
        assertEquals("Accept", Commands.parseClickTarget("tap on the Accept button"))
        assertEquals("black holes", Commands.parseWebQuery("search the web for black holes"))
    }

    @Test
    fun incompleteCommandsAreIgnored() {
        assertNull(Commands.parseName("my name is"))
        assertNull(Commands.parseReminder("remind me", 0L))
        assertNull(Commands.parsePointTarget("point to"))
        assertNull(Commands.parseClickTarget("tap"))
    }
}
