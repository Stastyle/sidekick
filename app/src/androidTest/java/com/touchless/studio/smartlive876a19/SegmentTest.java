package com.touchless.studio.smartlive876a19;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;

/** When a part of the meeting is ready for analysis, and reading fact checks that come wrapped in an object. */
public class SegmentTest {
    private static final String LONG = "This sentence is long enough to count as real speech in the meeting, well over the minimum.";

    @Test
    public void segmentsAreCutByTimePauseSizeAndAtTheEnd() {
        Segmenter s = new Segmenter(60);
        assertNull(s.poll(1000, false));
        s.add(1000, 4000, "Too short");
        assertNull("too little text", s.poll(200000, false));
        s.add(5000, 12000, LONG);
        assertNull("not a minute yet", s.poll(15000, false));
        Meeting.Seg first = s.poll(61500, false);
        assertNotNull("a minute after its first words", first);
        assertEquals(0, first.index);
        assertEquals(1000, first.startMs);
        assertEquals(12000, first.endMs);
        assertEquals("Too short " + LONG, first.raw);
        assertTrue(s.isEmpty());

        s.add(70000, 78000, LONG);
        s.add(96000, 100000, "More.");
        assertNull("half the time but still talking", s.poll(101000, false));
        assertNull("paused only 5 seconds", s.poll(105000, false));
        Meeting.Seg second = s.poll(108500, false);
        assertNotNull("half the time and a pause of 8 seconds", second);
        assertEquals(1, second.index);
        assertEquals(70000, second.startMs);

        StringBuilder big = new StringBuilder();
        while (big.length() < Segmenter.MAX_CHARS) big.append(LONG).append(' ');
        s.add(110000, 111000, big.toString());
        assertNotNull("a lot of text does not wait", s.poll(111500, false));

        s.add(120000, 121000, "Bye");
        assertNull(s.poll(121500, false));
        Meeting.Seg last = s.poll(121500, true);
        assertNotNull("the end takes what is left", last);
        assertEquals("Bye", last.raw);
        assertEquals(3, last.index);
        assertNull(s.poll(999999, true));
    }

    @Test
    public void factChecksWrappedInAnObjectAreRead() throws Exception {
        JSONArray array = new JSONArray()
                .put(new JSONObject().put("claim", "A").put("verdict", "refuted").put("correction", "It is B."))
                .put(new JSONObject().put("verdict", "supported"));
        ArrayList<Meeting.Check> checks = new ArrayList<>();
        Gemini.parseChecks(new JSONObject().put("results", array).toString(), Arrays.asList("A", "B said"), checks);
        assertEquals(2, checks.size());
        assertEquals("incorrect", checks.get(0).verdict);
        assertEquals("B said", checks.get(1).claim);
        assertEquals("correct", checks.get(1).verdict);

        ArrayList<Meeting.Check> single = new ArrayList<>();
        Gemini.parseChecks("The answer: " + new JSONObject().put("claim", "A").put("verdict", "correct"), Arrays.asList("A"), single);
        assertEquals(1, single.size());
    }
}
