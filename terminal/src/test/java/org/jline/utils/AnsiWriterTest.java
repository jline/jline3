/*
 * Copyright (c) the original author(s).
 *
 * This software is distributable under the BSD license. See the terms of the
 * BSD license in the documentation provided with this software.
 *
 * https://opensource.org/licenses/BSD-3-Clause
 */
package org.jline.utils;

import java.io.IOException;
import java.io.StringWriter;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AnsiWriterTest {

    private static String filter(String input) throws IOException {
        StringWriter sw = new StringWriter();
        AnsiWriter writer = new AnsiWriter(sw);
        writer.write(input);
        writer.flush();
        return sw.toString();
    }

    @Test
    void filtersSequencesThatFitTheBuffer() throws IOException {
        assertEquals("ab", filter("a\u001b[31mb"));
        assertEquals("ab", filter("a\u001b]0;title\u0007b"));
        assertEquals("ab", filter("a\u001b]0;title\u001b\\b"));
    }

    @Test
    void dropsOversizedOperatingSystemCommand() throws IOException {
        String title = "x".repeat(200);
        assertEquals("after", filter("\u001b]0;" + title + "\u0007after"));
        assertEquals("after", filter("\u001b]0;" + title + "\u001b\\after"));
    }

    @Test
    void dropsOversizedControlSequence() throws IOException {
        assertEquals("after", filter("\u001b[2;" + "0;".repeat(60) + "0Jafter"));
    }

    @Test
    void keepsParsingAfterAnOversizedSequence() throws IOException {
        assertEquals("ab", filter("a\u001b]0;" + "x".repeat(200) + "\u0007\u001b[31mb"));
    }
}
