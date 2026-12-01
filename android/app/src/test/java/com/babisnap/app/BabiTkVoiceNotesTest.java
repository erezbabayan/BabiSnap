package com.babisnap.app;

import static org.junit.Assert.*;

import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Voice items sent to BabiTk must carry the full transcript in notes.
 * The title stays as the parser produced it (titleFull / title / spoken);
 * short-title normalization is done on the BabiTk server, not in the app.
 * Date and time parsing is unchanged.
 */
public class BabiTkVoiceNotesTest {
    static String field(String json, String k) {
        int i = json.indexOf("\"" + k + "\":\"");
        if (i < 0) return null;
        StringBuilder b = new StringBuilder();
        for (int j = i + k.length() + 4; j < json.length(); j++) {
            char ch = json.charAt(j);
            if (ch == '\\') { b.append(json.charAt(++j)); continue; }
            if (ch == '"') return b.toString();
            b.append(ch);
        }
        return null;
    }

    /** Same date/time/title rules as VoiceActivity.showSaved, with notes = the full transcript. */
    static String payload(RoutingTest.Out o, String spoken) {
        JSONObject p = o.parsed;
        boolean noDate = p.optBoolean("dateDefaulted", true) && p.optBoolean("timeDefaulted", true);
        String date = noDate ? null : String.format(java.util.Locale.US, "%04d-%02d-%02d", p.optInt("y"), p.optInt("m"), p.optInt("d"));
        String time = p.optBoolean("timeDefaulted", true) || p.optBoolean("allDay", false) ? null
                : String.format(java.util.Locale.US, "%02d:%02d", p.optInt("hour"), p.optInt("minute"));
        return BabiTkJson.build(o.title, date, time, spoken, p.optString("location", ""), o.kind.api(), "bsnap-1", null);
    }

    @Test public void showSavedPassesSpokenTranscriptAsNotes() throws Exception {
        String src = new String(Files.readAllBytes(Path.of("src/main/java/com/babisnap/app/VoiceActivity.java")), StandardCharsets.UTF_8);
        assertTrue(src.contains("BabiTkJson.build(title, date, time, spoken, p.optString(\"location\", \"\"), c.kind.api(), pendingId, spokenTags)"));
        assertFalse(src.contains("BabiTkJson.build(title, date, time, \"\", p.optString(\"location\", \"\"), c.kind.api(), pendingId, spokenTags)"));
    }

    @Test public void callDaniTomorrowAtTen_notesFullTitleUnchangedDueKept() throws Exception {
        // Before: title stayed the parser title, notes were empty.
        // After: title still "להתקשר לדני"; notes = the full spoken sentence; due date/time unchanged.
        String spoken = "להתקשר לדני מחר בעשר";
        RoutingTest.Out o = RoutingTest.run(RoutingTest.parser(), spoken);
        assertEquals(Classifier.Kind.TASK, o.kind);
        assertEquals("להתקשר לדני", o.title);
        String j = payload(o, spoken);
        assertEquals("להתקשר לדני", field(j, "title"));
        assertEquals(spoken, field(j, "notes"));
        assertEquals("2026-10-23", field(j, "due_date"));
        assertEquals("10:00", field(j, "due_time"));
        assertEquals("task", field(j, "type"));
    }

    @Test public void shortPhraseStaysAsTitleAndIsAlsoTheNotes() throws Exception {
        // Before: title "לקנות חלב", notes empty.
        // After: title still "לקנות חלב"; notes = the full (short) transcript; no due date/time.
        String spoken = "לקנות חלב";
        RoutingTest.Out o = RoutingTest.run(RoutingTest.parser(), spoken);
        assertEquals(Classifier.Kind.TASK, o.kind);
        assertEquals("לקנות חלב", o.title);
        String j = payload(o, spoken);
        assertEquals("לקנות חלב", field(j, "title"));
        assertEquals(spoken, field(j, "notes"));
        assertNull(field(j, "due_date"));
        assertNull(field(j, "due_time"));
        assertFalse(j.contains("due_date"));
        assertFalse(j.contains("due_time"));
    }

    @Test public void longSentenceKeepsParserTitleAndPutsFullTranscriptInNotes() throws Exception {
        // Before: title was the long sentence (or nearly all of it), notes empty.
        // After: title is left as the parser produced it; the BabiTk server shortens it.
        //        notes = the full transcript; no due date/time when the parser defaulted both.
        String spoken = "צריך לזכור לקנות מתנה ליום הולדת של אמא ולתאם הסעה מהעבודה אחרי הישיבה";
        RoutingTest.Out o = RoutingTest.run(RoutingTest.parser(), spoken);
        assertEquals(Classifier.Kind.TASK, o.kind);
        assertEquals(spoken, o.title); // today's title: the parser leaves a dateless sentence as-is
        String j = payload(o, spoken);
        assertEquals(spoken, field(j, "title"));
        assertEquals(spoken, field(j, "notes"));
        assertNull(field(j, "due_date"));
        assertNull(field(j, "due_time"));
        assertTrue(field(j, "notes").length() > 40);
        assertTrue(field(j, "title").length() > 40);
    }

    @Test public void longTranscriptIsClippedToServerNotesLimitAndDueStays() {
        String title = "להתקשר לדני";
        String spoken = BabiTkJsonTest.rep("א", 5000);
        String j = BabiTkJson.build(title, "2026-10-23", "10:00", spoken, "", "task", "bsnap-1");
        assertEquals(title, field(j, "title"));
        assertEquals(BabiTkJson.NOTES_MAX, field(j, "notes").length());
        assertEquals("2026-10-23", field(j, "due_date"));
        assertEquals("10:00", field(j, "due_time"));
    }

    @Test public void noteKindAlsoGetsFullTranscriptInNotes() throws Exception {
        String spoken = "הערה לבדוק מחירים";
        RoutingTest.Out o = RoutingTest.run(RoutingTest.parser(), spoken);
        assertEquals(Classifier.Kind.NOTE, o.kind);
        assertEquals("לבדוק מחירים", o.title);
        String j = payload(o, spoken);
        assertEquals("לבדוק מחירים", field(j, "title"));
        assertEquals(spoken, field(j, "notes"));
        assertEquals("note", field(j, "type"));
    }
}
